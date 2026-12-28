package com.yourname.chess.mc.template;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yourname.chess.match.SetIds;
import com.yourname.chess.mc.PieceId;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Map;
import java.util.Optional;

/**
 * Piece templates, grouped into Chess Sets. A set is a folder called {@code chess_1}, {@code chess_2}, ... holding
 * the 12 pieces ({@code white_pawn.nbt} ... {@code black_king.nbt}) and a {@code set_info.json} with the set's
 * name, description and menu icon. Lookup order for each piece of a set:
 * <ol>
 *   <li>the world's own saved template (what you edit in-game): {@code <world>/chess/templates/<set>/<name>.nbt},
 *       except for the original set {@code chess_1}, whose world files keep the old place
 *       {@code <world>/chess/templates/<name>.nbt} so nothing already saved is moved or changed;</li>
 *   <li>the template bundled in the mod JAR: {@code data/chess/structures/pieces/<set>/<name>.nbt}.</li>
 * </ol>
 * Templates are vanilla {@link StructureTemplate}s stored in vanilla structure NBT, so block states,
 * rotations, orientations and block-entity data are preserved by Minecraft itself. Templates are never
 * modified after loading; placing one only reads from it.
 */
public final class TemplateStore {
    public static final int MAX_EDGE = 64;
    public static final long MAX_VOLUME = 200_000;
    public static final String BUNDLED_ROOT = "data/chess/structures/pieces";
    public static final String BUNDLED_PATH = "/" + BUNDLED_ROOT + "/";
    public static final String INFO_FILE = "set_info.json";

    public enum Source { WORLD, BUNDLED }

    public record Loaded(StructureTemplate template, Source source) {}

    private record Key(String set, PieceId piece) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path dir;
    private final Path prefsFile;
    private final Map<Key, Loaded> cache = new HashMap<>();
    private final Map<String, String> preferred = new HashMap<>();

    public TemplateStore(Path worldRoot) {
        this.dir = worldRoot.resolve("chess").resolve("templates");
        this.prefsFile = worldRoot.resolve("chess").resolve("set_prefs.json");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create " + dir, e);
        }
        loadPrefs();
    }

    public Path directory() {
        return dir;
    }

    /** Folder of a set inside the world's template directory (holds set_info.json, and the pieces of sets other than chess_1). */
    private Path setDir(String set) {
        return dir.resolve(set);
    }

    private Path fileFor(String set, PieceId id) {
        Path base = SetIds.DEFAULT.equals(set) ? dir : setDir(set);
        return base.resolve(id.fileName() + ".nbt");
    }

    // ---------------------------------------------------------------- capture and save

    /** Copies every block (state, orientation, block-entity data) in the box into a new template. */
    public StructureTemplate capture(ServerLevel level, BlockPos min, Vec3i size) {
        StructureTemplate template = new StructureTemplate();
        // withEntities=false: pieces are blocks only. Structure voids are skipped by vanilla convention.
        template.fillFromWorld(level, min, size, false, List.of(Blocks.STRUCTURE_VOID));
        return template;
    }

    public void save(String set, PieceId id, StructureTemplate template) throws IOException {
        CompoundTag tag = template.save(new CompoundTag());
        Path target = fileFor(set, id);
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(id.fileName() + ".nbt.tmp");
        NbtIo.writeCompressed(tag, tmp);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        cache.put(new Key(set, id), new Loaded(template, Source.WORLD));
    }

    public boolean delete(String set, PieceId id) throws IOException {
        cache.remove(new Key(set, id));
        return Files.deleteIfExists(fileFor(set, id));
    }

    // ---------------------------------------------------------------- export and verification

    /** Expected floor size of every piece (blocks per side). Heights are free. */
    public static final int FOOTPRINT = 7;

    /** The saved world file for a piece, if one exists. Export copies these bytes unchanged. */
    public Optional<Path> worldFile(String set, PieceId id) {
        Path file = fileFor(set, id);
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    /** Reads the piece bundled in the mod JAR only, ignoring any world copy. Empty if not bundled. */
    public Optional<StructureTemplate> bundled(String set, PieceId id) {
        return readBundled(set, id).map(Loaded::template);
    }

    // ---------------------------------------------------------------- loading

    public Optional<Loaded> get(String set, PieceId id) {
        Key key = new Key(set, id);
        Loaded cached = cache.get(key);
        if (cached != null) return Optional.of(cached);
        Optional<Loaded> loaded = readWorld(set, id);
        if (loaded.isEmpty()) loaded = readBundled(set, id);
        loaded.ifPresent(l -> cache.put(key, l));
        return loaded;
    }

    private Optional<Loaded> readWorld(String set, PieceId id) {
        Path file = fileFor(set, id);
        if (!Files.isRegularFile(file)) return Optional.empty();
        try {
            return Optional.of(new Loaded(fromTag(NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap())), Source.WORLD));
        } catch (IOException e) {
            throw new IllegalStateException("Corrupt template " + file + ": " + e.getMessage(), e);
        }
    }

    private Optional<Loaded> readBundled(String set, PieceId id) {
        // The original set also accepts the old flat location, in case an older export is still in the project.
        String[] paths = SetIds.DEFAULT.equals(set)
                ? new String[] {BUNDLED_PATH + set + "/" + id.fileName() + ".nbt", BUNDLED_PATH + id.fileName() + ".nbt"}
                : new String[] {BUNDLED_PATH + set + "/" + id.fileName() + ".nbt"};
        for (String path : paths) {
            try (InputStream in = TemplateStore.class.getResourceAsStream(path)) {
                if (in == null) continue;
                return Optional.of(new Loaded(fromTag(NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap())), Source.BUNDLED));
            } catch (IOException e) {
                throw new IllegalStateException("Corrupt bundled template " + set + "/" + id.fileName() + ": " + e.getMessage(), e);
            }
        }
        return Optional.empty();
    }

    private static StructureTemplate fromTag(CompoundTag tag) {
        StructureTemplate template = new StructureTemplate();
        template.load(BuiltInRegistries.BLOCK, tag);
        return template;
    }

    /** Drops the cache so templates are re-read from disk and the JAR. */
    public void reload() {
        cache.clear();
    }

    /** Status of all 12 pieces of a set after a reload, for {@code /chess piece list}. */
    public Map<PieceId, Optional<Loaded>> status(String set) {
        Map<PieceId, Optional<Loaded>> out = new LinkedHashMap<>();
        for (PieceId id : PieceId.all()) {
            try {
                out.put(id, get(set, id));
            } catch (IllegalStateException e) {
                out.put(id, Optional.empty());
            }
        }
        return out;
    }

    /** Tallest piece of one set (0 if it has none). Boards must reserve at least this much airspace. */
    public int maxHeight(String set) {
        int h = 0;
        for (PieceId id : PieceId.all()) {
            try {
                Optional<Loaded> l = get(set, id);
                if (l.isPresent()) h = Math.max(h, l.get().template().getSize().getY());
            } catch (IllegalStateException e) {
                // corrupt piece: the renderer reports it and uses a placeholder
            }
        }
        return h;
    }

    /** Tallest piece of any set, so a lobby can switch to any set without outgrowing its board. */
    public int maxHeightOfAllSets() {
        int h = 0;
        for (SetInfo info : sets()) h = Math.max(h, maxHeight(info.id()));
        return h;
    }

    // ---------------------------------------------------------------- the sets themselves

    /** Ids of the sets shipped inside the mod JAR (folders chess_N under data/chess/structures/pieces). */
    private List<String> bundledIds() {
        List<String> out = new ArrayList<>();
        try {
            Optional<Path> root = FabricLoader.getInstance().getModContainer("chess")
                    .flatMap(c -> c.findPath(BUNDLED_ROOT));
            if (root.isPresent() && Files.isDirectory(root.get())) {
                try (var stream = Files.list(root.get())) {
                    stream.filter(Files::isDirectory)
                            .map(p -> p.getFileName().toString().replace("/", ""))
                            .filter(SetIds::valid)
                            .forEach(out::add);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[chess] could not list the bundled sets: " + e);
        }
        if (!out.contains(SetIds.DEFAULT)) out.add(SetIds.DEFAULT);
        return out;
    }

    /** Ids of sets that only exist in this world (made with /chess set create, not exported yet). */
    private List<String> worldIds() {
        List<String> out = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            stream.filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .filter(SetIds::valid)
                    .forEach(out::add);
        } catch (IOException e) {
            System.err.println("[chess] could not list world sets: " + e);
        }
        return out;
    }

    /** Every set, bundled and world, in chess_1, chess_2, ... order. */
    public List<SetInfo> sets() {
        java.util.TreeSet<String> ids = new java.util.TreeSet<>(SetIds.ORDER);
        ids.addAll(bundledIds());
        ids.addAll(worldIds());
        List<SetInfo> out = new ArrayList<>();
        for (String id : ids) out.add(info(id));
        return out;
    }

    public boolean exists(String set) {
        return SetIds.valid(set) && (bundledIds().contains(set) || worldIds().contains(set));
    }

    /** Name, description and icon of a set. A set without a readable set_info.json is shown under its id. */
    public SetInfo info(String set) {
        boolean bundled = bundledIds().contains(set);
        JsonObject obj = null;
        Path world = setDir(set).resolve(INFO_FILE);
        try {
            if (Files.isRegularFile(world)) {
                obj = JsonParser.parseString(Files.readString(world)).getAsJsonObject();
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[chess] unreadable " + world + ": " + e);
        }
        if (obj == null) {
            try (InputStream in = TemplateStore.class.getResourceAsStream(BUNDLED_PATH + set + "/" + INFO_FILE)) {
                if (in != null) {
                    obj = JsonParser.parseString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                }
            } catch (IOException | RuntimeException e) {
                System.err.println("[chess] unreadable bundled " + set + "/" + INFO_FILE + ": " + e);
            }
        }
        String name = text(obj, "name", set);
        String description = text(obj, "description", "");
        String icon = text(obj, "icon", SetInfo.DEFAULT_ICON);
        return new SetInfo(set, name, description, icon, bundled);
    }

    private static String text(JsonObject obj, String key, String fallback) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) return fallback;
        String v = obj.get(key).getAsString().trim();
        return v.isEmpty() ? fallback : v;
    }

    /** Writes (or replaces) the world copy of a set's set_info.json. Piece files are never touched. */
    public void writeInfo(SetInfo info) throws IOException {
        Files.createDirectories(setDir(info.id()));
        JsonObject obj = new JsonObject();
        obj.addProperty("name", info.name());
        obj.addProperty("description", info.description());
        obj.addProperty("icon", info.icon());
        Files.writeString(setDir(info.id()).resolve(INFO_FILE), GSON.toJson(obj));
    }

    /** Makes a new, empty set with the next free number (chess_2, chess_3, ...). */
    public SetInfo createSet(String name, String description, String icon) throws IOException {
        List<String> all = new ArrayList<>();
        for (SetInfo s : sets()) all.add(s.id());
        String id = SetIds.next(all);
        SetInfo info = new SetInfo(id, name, description, icon, false);
        writeInfo(info);
        return info;
    }

    /** The set_info.json of a world set as a file (for export). Empty if the world has no copy. */
    public Optional<Path> worldInfoFile(String set) {
        Path file = setDir(set).resolve(INFO_FILE);
        return Files.isRegularFile(file) ? Optional.of(file) : Optional.empty();
    }

    // ---------------------------------------------------------------- each player's chosen set

    /** The set a player's new lobbies use; the original set until they pick another. */
    public String preferred(UUID player) {
        String id = preferred.get(player.toString());
        return id != null && exists(id) ? id : SetIds.DEFAULT;
    }

    public void setPreferred(UUID player, String set) {
        preferred.put(player.toString(), set);
        try {
            Files.writeString(prefsFile, GSON.toJson(preferred));
        } catch (IOException e) {
            System.err.println("[chess] could not save set choices: " + e);
        }
    }

    @SuppressWarnings("unchecked")
    private void loadPrefs() {
        try {
            if (Files.isRegularFile(prefsFile)) {
                Map<String, String> m = GSON.fromJson(Files.readString(prefsFile), Map.class);
                if (m != null) preferred.putAll(m);
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[chess] could not read set choices: " + e);
        }
    }
}
