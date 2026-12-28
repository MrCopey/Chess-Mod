package com.yourname.chess.mc.match;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.FlightZone;
import com.yourname.chess.mc.board.Board;
import com.yourname.chess.mc.board.BoardManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Everything about taking players up to their sky board and bringing them back (server side only, no client mod).
 *
 * <p>A human on a team of a match that is ACTIVE or FINISHED (the board is still up, so the Rematch and Leave buttons
 * can be used) is "in the sky":
 * <ul>
 *   <li><b>Going up</b> ({@link #begin} when the match starts, and {@link #tick} for anyone who joins or respawns
 *       later): where they stood and their whole inventory (hotbar, main, armour, off hand) are written to
 *       {@code <world>/chess/stash/<uuid>.json} <i>first</i>; only if that worked is the inventory cleared and the
 *       player moved above the board. Survival and adventure players may fly (creative and spectator players already
 *       can and keep their abilities).</li>
 *   <li><b>Leash</b>: flying more than {@link FlightZone#SIDE} blocks past the board's edge or more than
 *       {@link FlightZone#BELOW} blocks under its floor sends a message and brings them back above the board.
 *       There is no upper limit but the build height.</li>
 *   <li><b>Coming back</b> (the match is gone or over for them: they left, were removed, the board was cleaned up):
 *       flight is switched off, they are moved to exactly where they were, the temporary inventory is cleared and the
 *       stored one is put back, then the file is deleted. A player who was offline at that moment is returned when
 *       they next join. If a stash file exists already when someone goes up (the server stopped while they were up),
 *       it is kept, never overwritten, because it holds the real inventory.</li>
 * </ul>
 * One check every 5 ticks does all of it, so respawns, dimension changes and game mode changes (which make vanilla
 * reset abilities) are repaired within a quarter of a second. UNCOMPILED: needs the Fabric jars.
 */
final class MatchFlight {
    /** What is remembered about a player who is up at a board. */
    private record Entry(boolean granted, Board board) { }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final MinecraftServer server;
    private final Path stashDir;
    private final Map<UUID, Entry> tracked = new HashMap<>();
    /** Players whose inventory could not be stored: left alone (and not nagged) until they leave the match. */
    private final Set<UUID> refused = new HashSet<>();

    MatchFlight(MinecraftServer server, Path stashDir) {
        this.server = server;
        this.stashDir = stashDir;
        try {
            Files.createDirectories(stashDir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create " + stashDir, e);
        }
    }

    // ---------------------------------------------------------------- entry points

    /** A match has just started (or restarted as a rematch): take every online human up to the board. */
    void begin(MatchRoom room) {
        for (UUID id : room.humans()) {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p != null) goUp(p, room.board, true);
        }
    }

    /** A player has just joined the server: if their stored inventory belongs to a match that is over, give it back. */
    void onJoin(ServerPlayer p, Collection<MatchRoom> rooms) {
        if (!Files.exists(stashFile(p.getUUID()))) return;
        for (MatchRoom room : rooms) {
            if (inSky(room) && room.humans().contains(p.getUUID())) return; // still playing: tick() handles them
        }
        comeBack(p, null);
    }

    /** Every 5 ticks: go up, stay inside the zone, come back. */
    void tick(Collection<MatchRoom> rooms) {
        Set<UUID> wanted = new HashSet<>();
        for (MatchRoom room : rooms) {
            if (!inSky(room)) continue;
            for (UUID id : room.humans()) {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p == null) continue;
                wanted.add(id);
                Entry e = tracked.get(id);
                if (e == null) {
                    // Joined the match late, rejoined, or the server restarted while they were up.
                    if (Files.exists(stashFile(id))) track(p, room.board); // already stored: just flight again
                    else if (!refused.contains(id) && !goUp(p, room.board, true)) refused.add(id);
                    continue;
                }
                if (e.board() != room.board) track(p, room.board);
                if (e.granted() && !p.getAbilities().mayfly) setFlight(p, true); // vanilla reset it
                keepInside(p, room.board);
            }
        }
        refused.retainAll(wanted);
        Iterator<Map.Entry<UUID, Entry>> it = tracked.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Entry> me = it.next();
            if (wanted.contains(me.getKey())) continue;
            ServerPlayer p = server.getPlayerList().getPlayer(me.getKey());
            if (p == null) continue; // offline: brought back when they join
            comeBack(p, me.getValue());
            it.remove();
        }
    }

    /** True while this player is up at a board with their inventory stored (so temporary items may be put in it). */
    boolean isUp(UUID id) {
        return tracked.containsKey(id);
    }

    private static boolean inSky(MatchRoom room) {
        ChessMatch.Phase phase = room.match.phase();
        return phase == ChessMatch.Phase.ACTIVE || phase == ChessMatch.Phase.FINISHED;
    }

    // ---------------------------------------------------------------- going up

    private boolean goUp(ServerPlayer p, Board board, boolean teleport) {
        ServerLevel level = BoardManager.levelOf(server, board);
        if (level == null) return false;
        if (!Files.exists(stashFile(p.getUUID()))) {
            try {
                writeStash(p);
            } catch (IOException | RuntimeException e) {
                System.err.println("[chess] could not store the inventory of " + p.getName().getString()
                        + ", so they stay where they are: " + e);
                tell(p, "Could not store your inventory safely, so you were not moved to the board.");
                return false;
            }
            p.getInventory().clearContent(); // only after the copy is safely on disk
        }
        track(p, board);
        if (teleport) toBoard(p, board, level);
        return true;
    }

    private void track(ServerPlayer p, Board board) {
        boolean needs = !p.isCreative() && !p.isSpectator();
        tracked.put(p.getUUID(), new Entry(needs, board));
        if (needs) setFlight(p, true);
    }

    private void toBoard(ServerPlayer p, Board board, ServerLevel level) {
        double x = board.min.getX() + board.size() / 2.0;
        double z = board.min.getZ() + board.size() / 2.0;
        double y = board.max().getY() + 2;
        moveTo(p, level, x, y, z, p.getYRot(), 45f);
        p.resetFallDistance();
    }

    private void keepInside(ServerPlayer p, Board board) {
        ServerLevel level = BoardManager.levelOf(server, board);
        if (level == null) return;
        boolean here = p.level() == level;
        if (here && FlightZone.inside(board.min.getX(), board.min.getZ(), board.size(), board.min.getY(),
                p.getX(), p.getY(), p.getZ())) return;
        tell(p, "You flew too far from the board, so you were brought back.");
        toBoard(p, board, level);
    }

    // ---------------------------------------------------------------- coming back

    private void comeBack(ServerPlayer p, Entry e) {
        if (e != null && e.granted() && !p.isCreative() && !p.isSpectator()) setFlight(p, false);
        Path file = stashFile(p.getUUID());
        if (!Files.exists(file)) {
            p.resetFallDistance();
            return;
        }
        try {
            JsonObject root;
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                root = GSON.fromJson(r, JsonObject.class);
            }
            // Read everything first; change nothing until it all parsed.
            RegistryOps<JsonElement> ops = server.registryAccess().createSerializationContext(JsonOps.INSTANCE);
            Map<Integer, ItemStack> items = new HashMap<>();
            for (JsonElement el : root.getAsJsonArray("slots")) {
                JsonObject o = el.getAsJsonObject();
                items.put(o.get("slot").getAsInt(), ItemStack.CODEC.parse(ops, o.get("item")).getOrThrow());
            }
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                    Identifier.parse(root.get("dimension").getAsString())));
            if (level == null) level = server.overworld();
            moveTo(p, level, root.get("x").getAsDouble(), root.get("y").getAsDouble(), root.get("z").getAsDouble(),
                    root.get("yaw").getAsFloat(), root.get("pitch").getAsFloat());
            Inventory inv = p.getInventory();
            inv.clearContent(); // the temporary one (chess buttons and so on)
            for (Map.Entry<Integer, ItemStack> it : items.entrySet()) inv.setItem(it.getKey(), it.getValue());
            p.resetFallDistance();
            Files.deleteIfExists(file);
            tell(p, "You were brought back and your inventory is back.");
        } catch (IOException | RuntimeException ex) {
            // The file stays on disk, nothing is lost: an admin can read it, and the next join tries again.
            System.err.println("[chess] could not restore the inventory of " + p.getName().getString()
                    + " from " + file + ": " + ex);
            tell(p, "Your inventory could not be restored automatically. It is saved safely; ask an admin.");
        }
    }

    // ---------------------------------------------------------------- stash file

    private Path stashFile(UUID id) {
        return stashDir.resolve(id + ".json");
    }

    /** Writes where the player stands and every inventory slot; throws if anything fails (nothing is cleared then). */
    private void writeStash(ServerPlayer p) throws IOException {
        RegistryOps<JsonElement> ops = server.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        JsonObject root = new JsonObject();
        root.addProperty("dimension", p.level().dimension().identifier().toString());
        root.addProperty("x", p.getX());
        root.addProperty("y", p.getY());
        root.addProperty("z", p.getZ());
        root.addProperty("yaw", p.getYRot());
        root.addProperty("pitch", p.getXRot());
        root.addProperty("name", p.getName().getString());
        JsonArray slots = new JsonArray();
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("slot", i);
            o.add("item", ItemStack.CODEC.encodeStart(ops, st).getOrThrow());
            slots.add(o);
        }
        root.add("slots", slots);
        Path tmp = stashDir.resolve(p.getUUID() + ".json.tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            GSON.toJson(root, w);
        }
        Files.move(tmp, stashFile(p.getUUID()), StandardCopyOption.REPLACE_EXISTING);
    }

    // ---------------------------------------------------------------- small helpers

    private static void tell(ServerPlayer p, String text) {
        p.sendSystemMessage(Component.literal(text).withStyle(ChatFormatting.GRAY));
    }

    private static void setFlight(ServerPlayer p, boolean fly) {
        p.getAbilities().mayfly = fly;
        if (!fly) p.getAbilities().flying = false;
        p.onUpdateAbilities();
    }

    private static void moveTo(ServerPlayer p, ServerLevel level, double x, double y, double z, float yaw, float pitch) {
        if (p.level() == level) {
            p.connection.teleport(x, y, z, yaw, pitch);
        } else {
            p.teleportTo(level, x, y, z, Set.of(), yaw, pitch, true);
        }
    }
}
