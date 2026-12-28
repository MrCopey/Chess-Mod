package com.yourname.chess.mc.board;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.match.MovePath;
import com.yourname.chess.mc.template.TemplateStore;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Move animation: a moved piece flies from its old square to its new one as block displays, and jumps over other pieces when it
 * has to (knights, and the rook when castling). What flies is a copy of the piece's blocks. Which moves fly, how long they take
 * and the arc are decided by the pure {@link MovePath} (tests: {@code MovePathTests}).
 *
 * <p>How it works, step by step:
 * <ol>
 *   <li>{@code MatchManager.applyMove} calls {@link #register} with the move just played.</li>
 *   <li>{@code PieceRenderer.sync} calls {@link #beforeSync} first. If the move can be animated and someone is watching, the
 *       piece's blocks are read from the world, the piece is removed from its old square (the world is then true: the old square
 *       is empty) and a block display is shown to each nearby player for every visible block of the piece.</li>
 *   <li>Every tick {@link #tick} moves them (a position update every {@link MovePath#KEY_TICKS} ticks; the client smooths in between
 *       through the displays' {@code teleport_duration}).</li>
 *   <li>On arrival the captured piece is removed and the piece is built on its new square with the normal piece placing code, then
 *       the displays are removed again. Promotion happens at this moment too.</li>
 * </ol>
 *
 * <p>The displays are <b>never added to the world</b>: they are fake entities sent as packets to nearby players, exactly like
 * {@link ViewerLabels}. So there is nothing to save or clean up, and they cannot be left behind by a crash. {@code board.displayed}
 * is always what the world really contains, so any other redraw simply continues from it: a running animation is first finished
 * instantly (the piece is built where it was going) before anything else is drawn.
 *
 * <p>Set {@link MovePath#ANIMATE_MOVES} to {@code false} to turn all of this off.
 */
public final class PieceAnimator {
    private PieceAnimator() {}

    /** Players within this many blocks (sideways) of the board's middle see the animation. */
    private static final double VIEW_RADIUS = 160;
    /** More displays than this for one move and the move is drawn instantly instead (keeps a server from choking). */
    private static final int MAX_DISPLAYS = 1600;

    /**
     * Ticks the displays stand exactly on top of the piece's blocks before the blocks are taken away, and the ticks they stay at the
     * end after the blocks are built. Block changes reach the players a little later than the display packets, so without this
     * overlap the piece blinks out for a moment at the start and at the end.
     */
    private static final int OVERLAP_TICKS = 2;

    private record Pending(Move move, boolean castling, boolean enPassant) {}

    /** One display entity: its id, entity object (kept so its data can be re-sent) and where it starts. */
    private record Cell(Entity entity, double x, double y, double z) {}

    /** One flying piece: its lane, how far it goes (blocks), how high it jumps and its displays. */
    private record Flight(MovePath.Lane lane, double dx, double dz, double peak, List<Cell> cells) {}

    private static final class Running {
        final Board board;
        final MinecraftServer server;
        final TemplateStore store;
        final List<Flight> flights;
        final Set<UUID> viewers;
        final int frames;
        /** Counts up from {@code -OVERLAP_TICKS}: below 0 the displays only cover the still standing piece, 0 = the flight starts. */
        int ticks = -OVERLAP_TICKS;
        /** Ticks left before the displays of a finished animation are removed (they cover the freshly built blocks meanwhile). */
        int lingerTicks;

        Running(Board board, MinecraftServer server, TemplateStore store, List<Flight> flights, Set<UUID> viewers, int frames) {
            this.board = board;
            this.server = server;
            this.store = store;
            this.flights = flights;
            this.viewers = viewers;
            this.frames = frames;
        }
    }

    private static final Map<Board, Pending> PENDING = new IdentityHashMap<>();
    private static final Map<Board, Running> RUNNING = new IdentityHashMap<>();
    /** Finished animations whose displays are still shown for a moment. */
    private static final List<Running> LINGERING = new ArrayList<>();

    // ---------------------------------------------------------------- entry points

    /**
     * True while a move is being drawn on this board (waiting to be drawn, flying, or its displays still lingering). Premoves
     * wait for this to be false so the opponent's move is not cut short.
     */
    public static boolean busy(Board board) {
        if (PENDING.containsKey(board) || RUNNING.containsKey(board)) return true;
        for (Running r : LINGERING) if (r.board == board) return true;
        return false;
    }

    /** The move that is about to be drawn on this board (called by {@code MatchManager.applyMove} just before the redraw). */
    public static void register(Board board, Move move, boolean castling, boolean enPassant) {
        if (!MovePath.ANIMATE_MOVES) return;
        PENDING.put(board, new Pending(move, castling, enPassant));
    }

    /**
     * Called at the start of every {@code PieceRenderer.sync}, inside the board-write window. Finishes a running animation
     * instantly, then starts the registered one if it explains exactly the change that is about to be drawn.
     */
    static void beforeSync(ServerLevel level, Board board, Position target, TemplateStore store) {
        Running old = RUNNING.remove(board);
        if (old != null) finish(level, board, old, false);

        Pending p = PENDING.remove(board);
        if (p == null || !MovePath.ANIMATE_MOVES) return;
        try {
            start(level, board, target, store, p);
        } catch (RuntimeException e) {
            // Nothing was written to the world before the last step of start(), and displayed[] is always true, so the normal
            // sync that follows draws the move instantly.
            System.err.println("[chess] move animation failed, drawing the move instantly: " + e);
        }
    }

    /** True when a running animation on this board is in charge of this square, so a redraw must leave it alone until it arrives. */
    static boolean holds(Board board, int sq) {
        Running r = RUNNING.get(board);
        if (r == null) return false;
        for (Flight f : r.flights) {
            MovePath.Lane lane = f.lane();
            if (lane.from() == sq || lane.to() == sq) return true;
            for (int c : lane.clearOnArrival()) if (c == sq) return true;
        }
        return false;
    }

    /** Server tick: advances every running animation and removes the displays of finished ones. */
    public static void tick(MinecraftServer server) {
        if (!LINGERING.isEmpty()) {
            for (Running r : new ArrayList<>(LINGERING)) {
                if (--r.lingerTicks <= 0) {
                    LINGERING.remove(r);
                    removeDisplays(r);
                }
            }
        }
        if (RUNNING.isEmpty()) return;
        for (Map.Entry<Board, Running> en : new ArrayList<>(RUNNING.entrySet())) {
            Board board = en.getKey();
            Running r = en.getValue();
            ServerLevel level = BoardManager.levelOf(server, board);
            if (level == null) {
                RUNNING.remove(board);
                removeDisplays(r);
                continue;
            }
            r.ticks++;
            if (r.ticks < 0) continue; // the displays are up and cover the piece; its blocks are still there
            if (r.ticks == 0) {
                // Now the blocks go (the displays have been in front of them for a moment) and the flight begins.
                try (BoardGuard.Window ignored = BoardGuard.allow()) {
                    takeOffBlocks(level, board, r);
                }
                sendFrame(level, r, 1);
                continue;
            }
            if (r.ticks % MovePath.KEY_TICKS == 0) {
                int frame = r.ticks / MovePath.KEY_TICKS + 1;
                if (frame <= r.frames) sendFrame(level, r, frame);
            }
            if (r.ticks >= r.frames * MovePath.KEY_TICKS) {
                RUNNING.remove(board);
                try (BoardGuard.Window ignored = BoardGuard.allow()) {
                    finish(level, board, r, true);
                }
            }
        }
    }

    /** Drops a board's animation without building anything (the board is about to be wiped or removed). Removes the displays. */
    public static void cancel(Board board) {
        PENDING.remove(board);
        Running r = RUNNING.remove(board);
        if (r != null) removeDisplays(r);
        for (Running l : new ArrayList<>(LINGERING)) {
            if (l.board == board) {
                LINGERING.remove(l);
                removeDisplays(l);
            }
        }
    }

    /** Server stopping: every running animation is finished now, so the world is saved with every piece on its square. */
    public static void finishAll(MinecraftServer server) {
        for (Map.Entry<Board, Running> en : new ArrayList<>(RUNNING.entrySet())) {
            ServerLevel level = BoardManager.levelOf(server, en.getKey());
            RUNNING.remove(en.getKey());
            if (level == null) continue;
            try (BoardGuard.Window ignored = BoardGuard.allow()) {
                finish(level, en.getKey(), en.getValue(), false);
            }
        }
        for (Running l : LINGERING) removeDisplays(l);
        LINGERING.clear();
        PENDING.clear();
    }

    /** Forgets everything (after the server stopped). */
    public static void forget() {
        PENDING.clear();
        RUNNING.clear();
        LINGERING.clear();
    }

    // ---------------------------------------------------------------- starting

    private static void start(ServerLevel level, Board board, Position target, TemplateStore store, Pending p) {
        Piece[] before = Arrays.copyOf(board.displayed, 64);
        Piece[] after = new Piece[64];
        for (int i = 0; i < 64; i++) after[i] = target.pieceAt(i);
        Optional<MovePath.Plan> plan = MovePath.plan(p.move(), p.castling(), p.enPassant(), before);
        if (plan.isEmpty() || !plan.get().explains(before, after)) return; // not a plain move, or the board is not as expected

        Set<UUID> viewers = new HashSet<>();
        for (ServerPlayer v : viewersOf(level, board)) viewers.add(v.getUUID());
        if (viewers.isEmpty()) return; // nobody to show it to

        // 1. Read the pieces and build everything. Nothing is written to the world yet.
        List<MovePath.Lane> lanes = plan.get().lanes();
        int[] tops = new int[lanes.size()];
        List<List<Cell>> cells = new ArrayList<>();
        int total = 0;
        for (int i = 0; i < lanes.size(); i++) {
            List<Cell> list = new ArrayList<>();
            tops[i] = scanPiece(level, board, lanes.get(i).from(), list);
            total += list.size();
            cells.add(list);
        }
        if (total > MAX_DISPLAYS) return;

        List<Flight> flights = new ArrayList<>();
        int ticks = 0;
        for (int i = 0; i < lanes.size(); i++) {
            MovePath.Lane lane = lanes.get(i);
            BlockPos a = board.squareMin(lane.from());
            BlockPos b = board.squareMin(lane.to());
            double peak = 0;
            if (lane.jump()) {
                int tallest = tallestBetween(level, board, lane.from(), lane.to());
                for (int j = 0; j < lanes.size(); j++) if (j != i) tallest = Math.max(tallest, tops[j]);
                tallest = Math.max(tallest, 0);
                peak = MovePath.jumpPeak(tallest);
            }
            flights.add(new Flight(lane, b.getX() - a.getX(), b.getZ() - a.getZ(), peak, cells.get(i)));
            ticks = Math.max(ticks, MovePath.flightTicks(MovePath.distance(lane.from(), lane.to()), lane.jump()));
        }
        Running run = new Running(board, level.getServer(), store, flights, viewers, MovePath.frames(ticks));

        // 2. Show the displays exactly on top of the piece. The blocks stay for OVERLAP_TICKS ticks (see tick) so the players
        //    always have the piece or its copy in front of them. Until then the squares count as held (see holds).
        RUNNING.put(board, run);
        sendAll(level, run, addPackets(run));
    }

    /** The piece's blocks go (their old squares are empty and true again) at the moment the flight starts. */
    private static void takeOffBlocks(ServerLevel level, Board board, Running run) {
        for (Flight f : run.flights) {
            PieceRenderer.clearColumn(level, board, f.lane().from());
            board.displayed[f.lane().from()] = null;
        }
    }

    /**
     * Reads the blocks of the piece standing on a square and makes a display for every block that can be seen (a block with a
     * full opaque block on all six sides inside the piece is left out: it can never be seen, and this saves most of the entities).
     *
     * @return the height of the piece in blocks (0 if the square is empty)
     */
    private static int scanPiece(ServerLevel level, Board board, int sq, List<Cell> out) {
        int s = board.squareSize;
        int h = board.height;
        BlockPos m = board.squareMin(sq);
        BlockState[][][] st = new BlockState[s][s][h];
        boolean[][][] cover = new boolean[s][s][h];
        int top = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dx = 0; dx < s; dx++) {
            for (int dz = 0; dz < s; dz++) {
                for (int dy = 0; dy < h; dy++) {
                    pos.set(m.getX() + dx, m.getY() + 1 + dy, m.getZ() + dz);
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    st[dx][dz][dy] = state;
                    cover[dx][dz][dy] = state.canOcclude() && state.isCollisionShapeFullBlock(level, pos);
                    top = Math.max(top, dy + 1);
                }
            }
        }
        // The light the piece stands in, read from the air just above it (inside the piece it is dark). These are the raw
        // levels: each player's client darkens sky light by itself as night falls, so the copy follows the time of day.
        BlockPos above = new BlockPos(m.getX() + s / 2, m.getY() + 1 + top, m.getZ() + s / 2);
        int blockLight = level.getBrightness(LightLayer.BLOCK, above);
        int skyLight = level.getBrightness(LightLayer.SKY, above);
        for (int dx = 0; dx < s; dx++) {
            for (int dz = 0; dz < s; dz++) {
                for (int dy = 0; dy < h; dy++) {
                    BlockState state = st[dx][dz][dy];
                    if (state == null) continue;
                    boolean hidden = covered(cover, s, h, dx + 1, dz, dy) && covered(cover, s, h, dx - 1, dz, dy)
                            && covered(cover, s, h, dx, dz + 1, dy) && covered(cover, s, h, dx, dz - 1, dy)
                            && covered(cover, s, h, dx, dz, dy + 1) && covered(cover, s, h, dx, dz, dy - 1);
                    if (hidden) continue;
                    out.add(newDisplay(level, state, m.getX() + dx, m.getY() + 1 + dy, m.getZ() + dz,
                            Math.max(blockLight, state.getLightEmission()), skyLight)); // glowing blocks keep glowing
                }
            }
        }
        return top;
    }

    private static boolean covered(boolean[][][] cover, int s, int h, int x, int z, int y) {
        return x >= 0 && x < s && z >= 0 && z < s && y >= 0 && y < h && cover[x][z][y];
    }

    /** Height in blocks of the tallest piece standing on a square between the two (the rectangle they span, not counting them). */
    private static int tallestBetween(ServerLevel level, Board board, int from, int to) {
        int f0 = Math.min(Squares.file(from), Squares.file(to)), f1 = Math.max(Squares.file(from), Squares.file(to));
        int r0 = Math.min(Squares.rank(from), Squares.rank(to)), r1 = Math.max(Squares.rank(from), Squares.rank(to));
        int tallest = 0;
        for (int f = f0; f <= f1; f++) {
            for (int r = r0; r <= r1; r++) {
                int sq = Squares.of(f, r);
                if (sq == from || sq == to || board.displayed[sq] == null) continue;
                tallest = Math.max(tallest, columnHeight(level, board, sq));
            }
        }
        return tallest;
    }

    private static int columnHeight(ServerLevel level, Board board, int sq) {
        BlockPos m = board.squareMin(sq);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int dy = board.height; dy >= 1; dy--) {
            for (int dx = 0; dx < board.squareSize; dx++) {
                for (int dz = 0; dz < board.squareSize; dz++) {
                    pos.set(m.getX() + dx, m.getY() + dy, m.getZ() + dz);
                    if (!level.getBlockState(pos).isAir()) return dy;
                }
            }
        }
        return 0;
    }

    // ---------------------------------------------------------------- display entities (fake, never added to the world)

    private static Cell newDisplay(ServerLevel level, BlockState state, double x, double y, double z,
                                   int blockLight, int skyLight) {
        Entity e = EntityType.BLOCK_DISPLAY.create(level, EntitySpawnReason.COMMAND);
        if (e == null) throw new IllegalStateException("could not create a block display");
        CompoundTag tag = new CompoundTag();
        tag.put("Pos", doubles(x, y, z));
        tag.put("Motion", doubles(0, 0, 0));
        tag.put("Rotation", floats(0f, 0f));
        tag.put("block_state", NbtUtils.writeBlockState(state));
        tag.putInt("teleport_duration", MovePath.KEY_TICKS); // the client glides between two position updates
        tag.putFloat("view_range", 2.0f);
        // A display is lit by the light at its own position, which is inside the piece's solid blocks (light 0 = black).
        // So it is given the light measured around the piece instead (see scanPiece).
        CompoundTag brightness = new CompoundTag();
        brightness.putInt("block", blockLight);
        brightness.putInt("sky", skyLight);
        tag.put("brightness", brightness);
        e.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        return new Cell(e, x, y, z);
    }

    private static List<Packet<?>> addPackets(Running run) {
        List<Packet<?>> out = new ArrayList<>();
        for (Flight f : run.flights) {
            for (Cell c : f.cells()) {
                Entity e = c.entity();
                out.add(new ClientboundAddEntityPacket(e.getId(), e.getUUID(), c.x(), c.y(), c.z(),
                        0f, 0f, EntityType.BLOCK_DISPLAY, 0, Vec3.ZERO, 0f));
                var data = e.getEntityData().getNonDefaultValues();
                if (data != null) out.add(new ClientboundSetEntityDataPacket(e.getId(), data));
            }
        }
        return out;
    }

    /** Position update number {@code frame}: every display of every flight goes to where it should be at that point. */
    private static void sendFrame(ServerLevel level, Running run, int frame) {
        List<Packet<?>> packets = new ArrayList<>();
        for (Flight f : run.flights) {
            double[] off = MovePath.offset(f.dx(), f.dz(), f.lane().jump(), f.peak(), frame, run.frames);
            for (Cell c : f.cells()) {
                packets.add(new ClientboundTeleportEntityPacket(c.entity().getId(),
                        new PositionMoveRotation(new Vec3(c.x() + off[0], c.y() + off[1], c.z() + off[2]), Vec3.ZERO, 0f, 0f),
                        Set.of(), false));
            }
        }
        sendAll(level, run, packets);
    }

    private static void sendAll(ServerLevel level, Running run, List<Packet<?>> packets) {
        for (UUID id : run.viewers) {
            ServerPlayer p = run.server.getPlayerList().getPlayer(id);
            if (p == null || p.level() != level) continue;
            for (Packet<?> packet : packets) p.connection.send(packet);
        }
    }

    private static void removeDisplays(Running run) {
        List<Integer> ids = new ArrayList<>();
        for (Flight f : run.flights) for (Cell c : f.cells()) ids.add(c.entity().getId());
        if (ids.isEmpty()) return;
        ClientboundRemoveEntitiesPacket packet = new ClientboundRemoveEntitiesPacket(ids.stream().mapToInt(Integer::intValue).toArray());
        for (UUID id : run.viewers) {
            ServerPlayer p = run.server.getPlayerList().getPlayer(id);
            if (p != null) p.connection.send(packet);
        }
    }

    private static List<ServerPlayer> viewersOf(ServerLevel level, Board board) {
        double cx = board.min.getX() + board.size() / 2.0;
        double cz = board.min.getZ() + board.size() / 2.0;
        List<ServerPlayer> out = new ArrayList<>();
        for (ServerPlayer p : level.players()) {
            double dx = p.getX() - cx, dz = p.getZ() - cz;
            if (dx * dx + dz * dz <= VIEW_RADIUS * VIEW_RADIUS) out.add(p);
        }
        return out;
    }

    // ---------------------------------------------------------------- arriving

    /**
     * The pieces arrive: whatever was captured goes, each piece is built on its new square (a promoted pawn as its new piece) and
     * the displays are removed. Used when the animation ends and whenever something else has to be drawn first (then the blocks of
     * a piece that has not taken off yet are removed too). Must run inside the board-write window.
     *
     * @param linger true: the displays stay a moment longer on top of the freshly built blocks (block changes reach the players a
     *               little after the packets that remove the displays, which would make the piece blink); false: remove at once
     */
    private static void finish(ServerLevel level, Board board, Running run, boolean linger) {
        List<String> warnings = new ArrayList<>();
        for (Flight f : run.flights) { // a piece that never took off still stands on its old square
            int from = f.lane().from();
            if (board.displayed[from] != null) {
                PieceRenderer.clearColumn(level, board, from);
                board.displayed[from] = null;
            }
        }
        for (Flight f : run.flights) {
            MovePath.Lane lane = f.lane();
            for (int c : lane.clearOnArrival()) {
                PieceRenderer.clearColumn(level, board, c);
                board.displayed[c] = null;
            }
            PieceRenderer.place(level, board, lane.to(), lane.landing(), run.store, warnings);
            board.displayed[lane.to()] = lane.landing();
        }
        warnings.forEach(w -> System.out.println("[chess] board " + board.id + ": " + w));
        if (linger) {
            run.lingerTicks = OVERLAP_TICKS;
            LINGERING.add(run);
        } else {
            removeDisplays(run);
        }
    }

    // ---------------------------------------------------------------- nbt helpers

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
