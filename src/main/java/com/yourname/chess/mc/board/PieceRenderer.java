package com.yourname.chess.mc.board;

import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Color;
import com.yourname.chess.mc.PieceId;
import com.yourname.chess.mc.template.TemplateStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds and removes the block-built pieces on a board. It only ever reads the saved templates (a paste
 * copies them), and it only writes inside a piece's own square column, so templates and neighbouring
 * squares are never touched.
 */
public final class PieceRenderer {
    private PieceRenderer() {}

    /** Send block updates to clients but skip neighbour reactions (the saved block states are already correct). */
    private static final int FLAGS = 2;

    /**
     * Makes the world show {@code target}: removes pieces that should no longer be on a square and builds
     * the ones that should. Handles moves, captures, castling, en passant, promotion and resets alike.
     *
     * @return human-readable warnings (placeholders used, pieces that did not fit, ...)
     */
    public static List<String> sync(ServerLevel level, Board board, Position target, TemplateStore store) {
        try (BoardGuard.Window ignored = BoardGuard.allow()) {
            return syncInside(level, board, target, store);
        }
    }

    private static List<String> syncInside(ServerLevel level, Board board, Position target, TemplateStore store) {
        // A running move animation finishes first (the piece is built where it was going); a registered move may start one.
        PieceAnimator.beforeSync(level, board, target, store);
        List<String> warnings = new ArrayList<>();
        for (int sq = 0; sq < 64; sq++) {
            if (PieceAnimator.holds(board, sq)) continue; // a flying piece arrives here by itself
            Piece want = target.pieceAt(sq);
            Piece have = board.displayed[sq];
            if (Objects.equals(want, have)) continue;
            if (have != null) clearColumn(level, board, sq);
            if (want != null) place(level, board, sq, want, store, warnings);
            board.displayed[sq] = want;
        }
        return dedupe(warnings);
    }

    /** Wipes every square's column and rebuilds from scratch (use when the world and board disagree). */
    public static List<String> redraw(ServerLevel level, Board board, Position target, TemplateStore store) {
        try (BoardGuard.Window ignored = BoardGuard.allow()) {
            return redrawInside(level, board, target, store);
        }
    }

    private static List<String> redrawInside(ServerLevel level, Board board, Position target, TemplateStore store) {
        PieceAnimator.cancel(board); // everything is wiped and rebuilt, so a flying piece is simply dropped
        buildBorder(level, board); // also wipes the block-built labels that boards from older versions have
        for (int sq = 0; sq < 64; sq++) {
            clearColumn(level, board, sq);
            board.displayed[sq] = null;
        }
        return sync(level, board, target, store);
    }

    /** Border colour. The A-H / 1-8 labels are per-player text displays now (see ViewerLabels), not blocks. */
    private static final Block BORDER_BLOCK = Blocks.DARK_OAK_PLANKS;

    /** Lays the plain border and the concrete squares. a1 is dark, as on a real board. */
    public static void buildFloor(ServerLevel level, Board board) {
        try (BoardGuard.Window ignored = BoardGuard.allow()) {
            buildFloorInside(level, board);
        }
    }

    private static void buildFloorInside(ServerLevel level, Board board) {
        buildBorder(level, board);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int sq = 0; sq < 64; sq++) {
            Block block = com.yourname.chess.engine.Squares.isDark(sq) ? Blocks.BLACK_CONCRETE : Blocks.WHITE_CONCRETE;
            BlockPos m = board.squareMin(sq);
            for (int dx = 0; dx < board.squareSize; dx++) {
                for (int dz = 0; dz < board.squareSize; dz++) {
                    p.set(m.getX() + dx, m.getY(), m.getZ() + dz);
                    level.setBlock(p, block.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    private static void buildBorder(ServerLevel level, Board board) {
        if (board.border <= 0) return;
        int m = board.size();
        int span = board.squareSize * 8;
        for (int lx = 0; lx < m; lx++) {
            for (int lz = 0; lz < m; lz++) {
                boolean inSquares = lx >= board.border && lx < board.border + span
                        && lz >= board.border && lz < board.border + span;
                if (!inSquares) {
                    level.setBlock(board.worldAtLocal(lx, lz), BORDER_BLOCK.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    /** Sets the whole reserved airspace above the floor to air. */
    public static void clearAirspace(ServerLevel level, Board board) {
        try (BoardGuard.Window ignored = BoardGuard.allow()) {
            clearAirspaceInside(level, board);
        }
    }

    private static void clearAirspaceInside(ServerLevel level, Board board) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int n = board.size();
        for (int dx = 0; dx < n; dx++) {
            for (int dz = 0; dz < n; dz++) {
                for (int dy = 1; dy <= board.height; dy++) {
                    p.set(board.min.getX() + dx, board.min.getY() + dy, board.min.getZ() + dz);
                    if (!level.getBlockState(p).isAir()) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), FLAGS);
                    }
                }
            }
        }
    }

    static void clearColumn(ServerLevel level, Board board, int sq) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        BlockPos m = board.squareMin(sq);
        for (int dx = 0; dx < board.squareSize; dx++) {
            for (int dz = 0; dz < board.squareSize; dz++) {
                for (int dy = 1; dy <= board.height; dy++) {
                    p.set(m.getX() + dx, m.getY() + dy, m.getZ() + dz);
                    if (!level.getBlockState(p).isAir()) {
                        level.setBlock(p, Blocks.AIR.defaultBlockState(), FLAGS);
                    }
                }
            }
        }
    }

    static void place(ServerLevel level, Board board, int sq, Piece piece, TemplateStore store, List<String> warnings) {
        PieceId id = new PieceId(piece.color(), piece.type());
        Optional<TemplateStore.Loaded> loaded = Optional.empty();
        try {
            loaded = store.get(board.set(), id);
            if (loaded.isEmpty() && !com.yourname.chess.match.SetIds.DEFAULT.equals(board.set())) {
                // A set may be unfinished: use the original set's piece for whatever it does not have yet.
                loaded = store.get(com.yourname.chess.match.SetIds.DEFAULT, id);
                if (loaded.isPresent()) {
                    warnings.add(id.fileName() + " is missing from " + board.set() + "; the original set's piece is used.");
                }
            }
        } catch (IllegalStateException e) {
            warnings.add(id.fileName() + " is corrupt (" + e.getMessage() + "); using a placeholder.");
        }
        BlockPos m = board.squareMin(sq);

        if (loaded.isPresent()) {
            StructureTemplate template = loaded.get().template();
            Vec3i size = template.getSize();
            String problem = null;
            if (size.getX() != size.getZ() || size.getX() % 2 == 0) {
                problem = "its floor is " + size.getX() + " x " + size.getZ() + " (must be square with an odd side, e.g. 7 x 7)";
            } else if (size.getX() > board.squareSize) {
                problem = "its floor (" + size.getX() + ") is wider than the " + board.squareSize + " block squares";
            } else if (size.getY() > board.height) {
                problem = "it is " + size.getY() + " tall but this board only reserves " + board.height
                        + " layers (recreate the board to fit taller pieces)";
            }
            if (problem == null) {
                int off = (board.squareSize - size.getX()) / 2;
                BlockPos origin = new BlockPos(m.getX() + off, m.getY() + 1, m.getZ() + off);
                StructurePlaceSettings settings = new StructurePlaceSettings()
                        .setRotation(board.rotation)
                        .setRotationPivot(new BlockPos(size.getX() / 2, 0, size.getZ() / 2))
                        .setIgnoreEntities(true);
                template.placeInWorld(level, origin, origin, settings, level.getRandom(), FLAGS);
                return;
            }
            warnings.add(id.fileName() + ": " + problem + ". Using a placeholder.");
        } else if (warnings.stream().noneMatch(w -> w.startsWith(id.fileName()))) {
            warnings.add(id.fileName() + " is not saved or bundled. Using a placeholder.");
        }
        placePlaceholder(level, board, m, piece);
    }

    /** A plain 3 x 3 pillar so a missing piece never crashes anything. Taller = more valuable. */
    private static void placePlaceholder(ServerLevel level, Board board, BlockPos squareMin, Piece piece) {
        Block block = piece.color() == Color.WHITE ? Blocks.QUARTZ_BLOCK : Blocks.POLISHED_BLACKSTONE;
        int h = placeholderHeight(piece.type());
        int off = (board.squareSize - 3) / 2;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int dx = 0; dx < 3; dx++) {
            for (int dz = 0; dz < 3; dz++) {
                for (int dy = 1; dy <= h; dy++) {
                    p.set(squareMin.getX() + off + dx, squareMin.getY() + dy, squareMin.getZ() + off + dz);
                    level.setBlock(p, block.defaultBlockState(), FLAGS);
                }
            }
        }
    }

    /** Tallest placeholder; boards always reserve at least this many layers. */
    public static final int MAX_PLACEHOLDER_HEIGHT = 6;

    private static int placeholderHeight(PieceType type) {
        return switch (type) {
            case PAWN -> 2;
            case KNIGHT, ROOK -> 3;
            case BISHOP -> 4;
            case QUEEN -> 5;
            case KING -> 6;
        };
    }

    private static List<String> dedupe(List<String> in) {
        return new ArrayList<>(new java.util.LinkedHashSet<>(in));
    }
}
