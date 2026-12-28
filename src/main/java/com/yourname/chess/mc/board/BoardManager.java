package com.yourname.chess.mc.board;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yourname.chess.engine.Game;
import com.yourname.chess.mc.template.TemplateStore;
import com.yourname.chess.mc.PieceId;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Registry of boards for one world. Each board is saved as {@code <world>/chess/boards/<id>.json} plus a
 * snapshot of the blocks it replaced ({@code <id>.snapshot.nbt}) so removing the board restores the area.
 * Chess pieces/boards never touch anything outside their own reserved volume.
 */
public final class BoardManager {

    public static final class BoardException extends Exception {
        public BoardException(String message) {
            super(message);
        }
    }

    /** JSON shape on disk. */
    private static final class Data {
        int id;
        String dimension;
        int x, y, z;
        String rotation;
        int squareSize;
        int height;
        String startFen;
        /** Game mode id; missing = standard (older saves). */
        String mode;
        List<String> moves = new ArrayList<>();
        String owner;
        int border;
        /** Chess Set id; missing in files from older versions, which means the original set. */
        String set;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int FLAGS = 2;
    public static final int DEFAULT_SQUARE_SIZE = 9;
    /** Border (with A-H / 1-8 labels) around new boards. Boards saved by older versions keep border 0. */
    public static final int BORDER = Labels.MIN_BORDER;

    private final Path dir;
    private final Map<Integer, Board> boards = new TreeMap<>();
    private int nextId = 1;

    public BoardManager(Path worldRoot) {
        this.dir = worldRoot.resolve("chess").resolve("boards");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create " + dir, e);
        }
        load();
    }

    // ---------------------------------------------------------------- lookup

    public Collection<Board> all() {
        return boards.values();
    }

    public Optional<Board> get(int id) {
        return Optional.ofNullable(boards.get(id));
    }

    /** The board whose reserved volume contains this position, if any. */
    public Board boardAt(String dimension, BlockPos pos) {
        for (Board b : boards.values()) {
            if (b.contains(dimension, pos)) return b;
        }
        return null;
    }

    /**
     * True when this block position is inside any board's reserved volume. Runs on every block write in the
     * world, so it tests the cheap box first and only builds the dimension name when a box matches.
     */
    public boolean isProtected(ServerLevel level, BlockPos pos) {
        if (boards.isEmpty()) return false;
        String dim = null;
        for (Board b : boards.values()) {
            if (!b.inBox(pos)) continue;
            if (dim == null) dim = level.dimension().identifier().toString();
            if (b.dimension.equals(dim)) return true;
        }
        return false;
    }

    public static ServerLevel levelOf(MinecraftServer server, Board board) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(board.dimension)));
    }

    // ---------------------------------------------------------------- persistence

    private Path jsonFile(int id) {
        return dir.resolve(id + ".json");
    }

    private Path snapshotFile(int id) {
        return dir.resolve(id + ".snapshot.nbt");
    }

    private void load() {
        try (var stream = Files.list(dir)) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                String name = p.getFileName().toString();
                if (!name.endsWith(".json")) continue;
                try {
                    Data d = GSON.fromJson(Files.readString(p), Data.class);
                    Game game;
                    try {
                        game = Game.replay(d.startFen, com.yourname.chess.engine.GameMode.fromId(d.mode), d.moves);
                    } catch (RuntimeException e) {
                        System.err.println("[chess] board " + d.id + ": could not replay saved moves, starting fresh: " + e);
                        game = new Game();
                    }
                    Board b = new Board(d.id, d.dimension, new BlockPos(d.x, d.y, d.z), Rotation.valueOf(d.rotation),
                            d.squareSize, d.height, d.border, d.owner == null ? null : java.util.UUID.fromString(d.owner), game);
                    if (d.set != null && com.yourname.chess.match.SetIds.valid(d.set)) b.setSet(d.set);
                    boards.put(b.id, b);
                    nextId = Math.max(nextId, b.id + 1);
                } catch (IOException | RuntimeException e) {
                    System.err.println("[chess] could not load board file " + name + ": " + e);
                }
            }
        } catch (IOException e) {
            System.err.println("[chess] could not list boards: " + e);
        }
    }

    public void save(Board b) {
        Data d = new Data();
        d.id = b.id;
        d.dimension = b.dimension;
        d.x = b.min.getX();
        d.y = b.min.getY();
        d.z = b.min.getZ();
        d.rotation = b.rotation.name();
        d.squareSize = b.squareSize;
        d.height = b.height;
        d.startFen = b.game().startFen();
        d.mode = b.game().mode().id();
        d.moves = b.game().historyUci();
        d.owner = b.owner == null ? null : b.owner.toString();
        d.border = b.border;
        d.set = b.set();
        try {
            Path tmp = dir.resolve(b.id + ".json.tmp");
            Files.writeString(tmp, GSON.toJson(d));
            try {
                Files.move(tmp, jsonFile(b.id), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, jsonFile(b.id), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.err.println("[chess] could not save board " + b.id + ": " + e);
        }
    }

    // ---------------------------------------------------------------- create

    public static Rotation rotationFor(Direction facing) {
        return switch (facing) {
            case EAST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    /**
     * Creates a board that extends away from the player: the player stands just outside white's edge,
     * looking at black's side. Nothing in the world is changed unless every check passes, and the blocks
     * that get replaced are snapshotted first so {@link #remove} can restore them.
     */
    public Board create(ServerLevel level, BlockPos feet, Direction facing, int squareSize, TemplateStore store,
                        java.util.UUID owner)
            throws BoardException {
        return create(level, feet, facing, squareSize, store, owner, com.yourname.chess.match.SetIds.DEFAULT);
    }

    /** Same, built with the given Chess Set. */
    public Board create(ServerLevel level, BlockPos feet, Direction facing, int squareSize, TemplateStore store,
                        java.util.UUID owner, String setId)
            throws BoardException {
        int n = Geometry.footprint(squareSize, BORDER);

        // 1. How tall do pieces get? The board reserves that much airspace.
        // Tall enough for the tallest piece of ANY set, so a lobby can change set later without outgrowing the board.
        int height = Math.max(PieceRenderer.MAX_PLACEHOLDER_HEIGHT, store.maxHeightOfAllSets());

        // 2. Where does it go?
        int x0;
        int z0;
        switch (facing) {
            case SOUTH -> {
                x0 = feet.getX() - n / 2;
                z0 = feet.getZ() + 1;
            }
            case EAST -> {
                x0 = feet.getX() + 1;
                z0 = feet.getZ() - n / 2;
            }
            case WEST -> {
                x0 = feet.getX() - n;
                z0 = feet.getZ() - n / 2;
            }
            default -> {
                x0 = feet.getX() - n / 2;
                z0 = feet.getZ() - n;
            }
        }
        return createAt(level, new BlockPos(x0, feet.getY() - 1, z0), rotationFor(facing), squareSize, height, store,
                owner, setId);
    }

    /** Blocks between the top of the reserved airspace of a sky board and the world's build limit. */
    public static final int SKY_GAP = 7;
    /** Sky boards are placed at most this many blocks from the world border's centre. */
    public static final int SKY_RANGE = 30000;

    /**
     * Builds a board high in the sky at a random place in the given level (used for matches made from the menus).
     * The top of the board's airspace (where the tallest piece ends) is {@link #SKY_GAP} blocks under the build limit.
     * The place is random on every call, so nobody learns where a base is from the coordinates of a match.
     * Terrain below is irrelevant, but building here loads (and may generate) the chunks under the board.
     */
    public Board createInSky(ServerLevel level, TemplateStore store, java.util.UUID owner, String setId)
            throws BoardException {
        int squareSize = DEFAULT_SQUARE_SIZE;
        int n = Geometry.footprint(squareSize, BORDER);
        int height = Math.max(PieceRenderer.MAX_PLACEHOLDER_HEIGHT, store.maxHeightOfAllSets());
        int y = level.getMaxY() - SKY_GAP - height; // board.max().y = y + height = maxY - SKY_GAP
        net.minecraft.world.level.border.WorldBorder wb = level.getWorldBorder();
        int half = (int) Math.min(SKY_RANGE, wb.getSize() / 2.0 - n - 64);
        if (half < 1) throw new BoardException("The world border is too small for a sky board.");
        int cx = (int) Math.round(wb.getCenterX());
        int cz = (int) Math.round(wb.getCenterZ());
        java.util.Random rnd = new java.util.Random();
        String dimension = level.dimension().identifier().toString();
        for (int attempt = 0; attempt < 30; attempt++) {
            // Chunk aligned, so the board never starts in the middle of a chunk for no reason.
            int x = (cx + rnd.nextInt(2 * half + 1) - half) & ~15;
            int z = (cz + rnd.nextInt(2 * half + 1) - half) & ~15;
            BlockPos min = new BlockPos(x, y, z);
            Rotation rotation = Rotation.values()[rnd.nextInt(4)];
            Board probe = new Board(-1, dimension, min, rotation, squareSize, height, BORDER, owner, new Game());
            boolean clash = false;
            for (Board other : boards.values()) {
                if (probe.overlaps(other)) {
                    clash = true;
                    break;
                }
            }
            if (!clash) return createAt(level, min, rotation, squareSize, height, store, owner, setId);
        }
        throw new BoardException("Could not find a free place in the sky. Try again.");
    }

    /** Shared by the ground and sky versions: checks, snapshot, build. */
    private Board createAt(ServerLevel level, BlockPos min, Rotation rotation, int squareSize, int height,
                           TemplateStore store, java.util.UUID owner, String setId)
            throws BoardException {
        int n = Geometry.footprint(squareSize, BORDER);
        String dimension = level.dimension().identifier().toString();
        Board board = new Board(nextId, dimension, min, rotation, squareSize, height, BORDER, owner, new Game());
        board.setSet(store.exists(setId) ? setId : com.yourname.chess.match.SetIds.DEFAULT);

        if (!level.isInWorldBounds(min) || !level.isInWorldBounds(board.max())) {
            throw new BoardException("The board (" + n + " x " + n + " x " + (height + 1)
                    + ") would go outside the world's height or border. Move and try again.");
        }
        for (Board other : boards.values()) {
            if (board.overlaps(other)) {
                throw new BoardException("That would overlap board #" + other.id + ". Move away from it.");
            }
        }

        // 3. Is the space free? Never silently overwrite someone's build.
        checkSpace(level, board);

        // 4. Snapshot first. If we cannot save it we must not touch the world.
        StructureTemplate snapshot = new StructureTemplate();
        snapshot.fillFromWorld(level, min, new Vec3i(n, height + 1, n), false, List.of(Blocks.STRUCTURE_VOID));
        try {
            Path tmp = dir.resolve(board.id + ".snapshot.nbt.tmp");
            NbtIo.writeCompressed(snapshot.save(new CompoundTag()), tmp);
            Files.move(tmp, snapshotFile(board.id), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new BoardException("Could not save the area snapshot, so nothing was changed: " + e.getMessage());
        }

        // 5. Build. On any failure put the world back.
        nextId++;
        try {
            PieceRenderer.clearAirspace(level, board);
            PieceRenderer.buildFloor(level, board);
            board.replaceGame(new Game());
            java.util.Arrays.fill(board.displayed, null);
            PieceRenderer.sync(level, board, board.game().position(), store);
        } catch (RuntimeException e) {
            try {
                restoreSnapshot(level, board);
            } catch (BoardException ignored) {
                // nothing more we can do; the snapshot file is kept for manual recovery
            }
            throw new BoardException("Building the board failed and the area was restored: " + e);
        }
        boards.put(board.id, board);
        save(board);
        return board;
    }

    /** Only air, replaceable plants and natural terrain may be built over. Fluids and block entities never. */
    private static void checkSpace(ServerLevel level, Board board) throws BoardException {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int n = board.size();
        int bad = 0;
        String first = null;
        for (int dx = 0; dx < n; dx++) {
            for (int dz = 0; dz < n; dz++) {
                for (int dy = 0; dy <= board.height; dy++) {
                    p.set(board.min.getX() + dx, board.min.getY() + dy, board.min.getZ() + dz);
                    BlockState state = level.getBlockState(p);
                    if (state.isAir()) continue;
                    boolean ok;
                    if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) {
                        ok = false;
                    } else if (dy == 0) {
                        ok = state.canBeReplaced() || isNatural(state);
                    } else {
                        ok = state.canBeReplaced();
                    }
                    if (!ok) {
                        bad++;
                        if (first == null) {
                            first = BuiltInRegistries.BLOCK.getKey(state.getBlock()) + " at "
                                    + p.getX() + ", " + p.getY() + ", " + p.getZ();
                        }
                    }
                }
            }
        }
        if (bad > 0) {
            throw new BoardException("The area is not clear: " + bad + " block(s) are in the way (first: " + first
                    + "). The board needs a flat " + n + " x " + n + " patch of natural ground with "
                    + board.height + " blocks of empty air above it. Nothing was changed.");
        }
    }

    private static boolean isNatural(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY);
    }

    // ---------------------------------------------------------------- remove

    /** Puts back exactly the blocks that were there before the board and forgets the board. */
    public void remove(MinecraftServer server, Board board) throws BoardException {
        ServerLevel level = levelOf(server, board);
        if (level == null) throw new BoardException("The dimension " + board.dimension + " is not loaded.");
        PieceAnimator.cancel(board);
        restoreSnapshot(level, board);
        com.yourname.chess.mc.match.Play.boardRemoved(board);
        boards.remove(board.id);
        try {
            Files.deleteIfExists(jsonFile(board.id));
            Files.deleteIfExists(snapshotFile(board.id));
        } catch (IOException e) {
            System.err.println("[chess] could not delete files of board " + board.id + ": " + e);
        }
    }

    private void restoreSnapshot(ServerLevel level, Board board) throws BoardException {
        Path file = snapshotFile(board.id);
        if (!Files.isRegularFile(file)) {
            throw new BoardException("The snapshot for board #" + board.id + " is missing (" + file
                    + "), so the area cannot be restored. The board was kept.");
        }
        try {
            StructureTemplate snapshot = new StructureTemplate();
            snapshot.load(BuiltInRegistries.BLOCK, NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()));
            try (BoardGuard.Window ignored = BoardGuard.allow()) {
                snapshot.placeInWorld(level, board.min, board.min,
                        new StructurePlaceSettings().setIgnoreEntities(true), level.getRandom(), FLAGS);
            }
        } catch (IOException e) {
            throw new BoardException("Could not read the snapshot: " + e.getMessage());
        }
    }
}
