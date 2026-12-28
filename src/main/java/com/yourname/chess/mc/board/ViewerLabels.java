package com.yourname.chess.mc.board;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The A-H / 1-8 labels, as text displays that only the player they are sent to can see.
 *
 * <p>Nothing is ever added to the world: the text displays are built once, kept in memory, and sent to a
 * single player as raw packets (the same idea as the fake highlight blocks in {@code Play}). So the opponent
 * never sees your labels, the world has no extra entities to save or clean up, and a restart loses nothing.
 * The labels lie flat on the board's border, upright when read from the player's own side.
 */
public final class ViewerLabels {
    private ViewerLabels() {}

    /** Colour of the letters (a warm off-white that reads on the dark oak border). */
    private static final String COLOUR = "#F3E2B3";
    /** Text displays are drawn about 0.2 blocks tall at scale 1 (8 px x 0.025). */
    private static final double BLOCKS_PER_SCALE = 0.2;
    /** Just above the floor surface so the text never z-fights with it. */
    private static final double HEIGHT_ABOVE_FLOOR = 1.02;

    /** What was built for one board and one side: the entity ids, and the packets that show them. */
    private record Built(Board board, int[] ids, List<Packet<?>> packets) {}

    /** key = board id * 2 + (black ? 1 : 0) */
    private static final Map<Integer, Built> CACHE = new HashMap<>();

    /** Shows (or re-sends) this player's labels for the board. Call again every few seconds to be safe. */
    public static void show(ServerPlayer player, ServerLevel level, Board board, boolean black) {
        Built built = build(level, board, black);
        for (Packet<?> p : built.packets()) player.connection.send(p);
    }

    /** Removes this player's labels for the board. */
    public static void hide(ServerPlayer player, Board board, boolean black) {
        Built built = CACHE.get(board.id * 2 + (black ? 1 : 0));
        if (built == null || built.board() != board || built.ids().length == 0) return;
        player.connection.send(new ClientboundRemoveEntitiesPacket(built.ids()));
    }

    /** Forgets what was built for a board that no longer exists. */
    public static void drop(Board board) {
        CACHE.remove(board.id * 2);
        CACHE.remove(board.id * 2 + 1);
    }

    /** Forgets everything built (server stop). */
    public static void forget() {
        CACHE.clear();
    }

    private static Built build(ServerLevel level, Board board, boolean black) {
        int key = board.id * 2 + (black ? 1 : 0);
        Built cached = CACHE.get(key);
        if (cached != null && cached.board() == board) return cached;

        int m = board.size();
        double scale = Labels.LETTER_HEIGHT / BLOCKS_PER_SCALE;
        float yaw = Labels.yaw(board.quarter(), black);
        List<Packet<?>> packets = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();

        for (Labels.Spot spot : Labels.spots(board.squareSize, board.border, black)) {
            double[] w = Labels.rotate(board.quarter(), m, spot.x(), spot.z());
            double x = board.min.getX() + w[0];
            double y = board.min.getY() + HEIGHT_ABOVE_FLOOR;
            double z = board.min.getZ() + w[1];

            Entity e = EntityType.TEXT_DISPLAY.create(level, EntitySpawnReason.COMMAND);
            if (e == null) continue;
            e.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(),
                    displayTag(spot.text(), x, y, z, yaw, scale)));

            packets.add(new ClientboundAddEntityPacket(e.getId(), e.getUUID(), x, y, z,
                    -90f, yaw, EntityType.TEXT_DISPLAY, 0, Vec3.ZERO, yaw));
            var data = e.getEntityData().getNonDefaultValues();
            if (data != null) packets.add(new ClientboundSetEntityDataPacket(e.getId(), data));
            ids.add(e.getId());
        }

        int[] idArray = ids.stream().mapToInt(Integer::intValue).toArray();
        Built built = new Built(board, idArray, packets);
        CACHE.put(key, built);
        return built;
    }

    /** The text display's saved data: flat (pitch -90 = facing up), no background, fixed (no billboarding). */
    private static CompoundTag displayTag(String text, double x, double y, double z, float yaw, double scale) {
        CompoundTag tag = new CompoundTag();
        tag.put("Pos", doubles(x, y, z));
        tag.put("Motion", doubles(0, 0, 0));
        tag.put("Rotation", floats(yaw, -90f));

        CompoundTag txt = new CompoundTag();
        txt.putString("text", text);
        txt.putString("color", COLOUR);
        txt.putBoolean("bold", true);
        tag.put("text", txt);

        tag.putString("billboard", "fixed");
        tag.putString("alignment", "center");
        tag.putInt("background", 0);            // fully transparent
        tag.putBoolean("default_background", false);
        tag.putBoolean("shadow", true);
        tag.putFloat("view_range", 2.0f);

        CompoundTag t = new CompoundTag();
        t.put("left_rotation", floats(0, 0, 0, 1));
        t.put("right_rotation", floats(0, 0, 0, 1));
        t.put("translation", floats(0, 0, 0));
        t.put("scale", floats((float) scale, (float) scale, (float) scale));
        tag.put("transformation", t);
        return tag;
    }

    private static ListTag doubles(double... v) {
        ListTag l = new ListTag();
        for (double d : v) l.add(DoubleTag.valueOf(d));
        return l;
    }

    private static ListTag floats(float... v) {
        ListTag l = new ListTag();
        for (float f : v) l.add(FloatTag.valueOf(f));
        return l;
    }
}
