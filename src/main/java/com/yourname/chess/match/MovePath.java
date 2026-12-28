package com.yourname.chess.match;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Squares;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Pure Java: decides what the move animation does and how long it takes (the Minecraft side, {@code mc/board/PieceAnimator},
 * only plays the plan back with block display entities).
 *
 * <p>The idea: when a plain chess move is made, the block-built piece is turned into block displays that fly from the old square to
 * the new one. Straight moves (rook, bishop, queen, king, pawn, including diagonals) fly in a straight line. Moves that must get
 * over other pieces (the knight, and the rook when castling) <b>jump</b> in an arc. The captured piece, the en passant pawn and the
 * promotion are only changed when the mover arrives.
 *
 * <ul>
 *   <li>Only plain chess moves get a plan: normal moves, captures, castling, en passant, promotion. Every ability move (drop,
 *       pass, teleport, explosion, illegal move, summon, trade) gets none and is drawn instantly.</li>
 *   <li>Castling is two lanes that fly at the same time (king and rook).</li>
 * </ul>
 */
public final class MovePath {
    private MovePath() {}

    /** Set to false to switch every animation off (the moves then appear instantly, as before). Used by {@code PieceAnimator}. */
    public static final boolean ANIMATE_MOVES = true;

    /** Ticks between two position updates sent to the players (the client smooths between them). 2 ticks = 10 updates a second. */
    public static final int KEY_TICKS = 2;
    /** Base flight time in ticks plus this many per square of distance (20 ticks = 1 second). */
    public static final double BASE_TICKS = 3;
    public static final double TICKS_PER_SQUARE = 1.5;
    /** A jump takes this many ticks longer than a straight move. */
    public static final int JUMP_EXTRA_TICKS = 4;
    public static final int MIN_TICKS = 5;
    public static final int MAX_TICKS = 18;
    /** The smallest jump height in blocks. */
    public static final int MIN_JUMP_PEAK = 4;

    /**
     * One piece flying. {@code landing} is what stands on {@code to} afterwards (the mover, or the new piece after a promotion).
     * {@code clearOnArrival} are squares whose piece is removed when the lane arrives (the captured piece, the en passant pawn).
     * {@code jump} is true when it must fly in an arc over the other pieces.
     */
    public record Lane(Piece mover, int from, int to, Piece landing, int[] clearOnArrival, boolean jump) {}

    /** The lanes (all fly at the same time). */
    public record Plan(List<Lane> lanes) {
        /** The board after the whole plan has been played, applied to a copy of {@code before}. */
        public Piece[] result(Piece[] before) {
            Piece[] a = Arrays.copyOf(before, 64);
            for (Lane l : lanes) a[l.from()] = null;
            for (Lane l : lanes) {
                for (int c : l.clearOnArrival()) a[c] = null;
                a[l.to()] = l.landing();
            }
            return a;
        }

        /** True when playing the plan on {@code before} gives exactly {@code after}. */
        public boolean explains(Piece[] before, Piece[] after) {
            return Arrays.equals(result(before), after);
        }
    }

    /**
     * Plans a move, or returns empty when it must be drawn instantly.
     *
     * @param move      the move as played
     * @param castling  true when it was a castling move (a king move of two files)
     * @param enPassant true when it was an en passant capture
     * @param before    what stands on the board before the move (index = square, null = empty)
     */
    public static Optional<Plan> plan(Move move, boolean castling, boolean enPassant, Piece[] before) {
        if (move == null || move.teleport() || move.explode() || move.illegal() || move.summon() || move.trade()) return Optional.empty();
        int from = move.from();
        int to = move.to();
        if (from < 0 || from > 63 || to < 0 || to > 63 || from == to) return Optional.empty();
        Piece mover = before[from];
        if (mover == null) return Optional.empty();
        Piece landing = move.promotion() != null ? new Piece(mover.color(), move.promotion()) : mover;

        List<Lane> lanes = new ArrayList<>();
        if (castling) {
            if (mover.type() != PieceType.KING || Squares.rank(from) != Squares.rank(to)
                    || Math.abs(Squares.file(to) - Squares.file(from)) != 2 || before[to] != null) return Optional.empty();
            boolean kingside = Squares.file(to) > Squares.file(from);
            int rookFrom = Squares.of(kingside ? 7 : 0, Squares.rank(from));
            int rookTo = Squares.of(kingside ? Squares.file(to) - 1 : Squares.file(to) + 1, Squares.rank(from));
            Piece rook = before[rookFrom];
            if (rook == null || rook.type() != PieceType.ROOK || rook.color() != mover.color() || before[rookTo] != null && rookTo != from) {
                return Optional.empty();
            }
            lanes.add(new Lane(mover, from, to, mover, new int[0], false));
            lanes.add(new Lane(rook, rookFrom, rookTo, rook, new int[0], true)); // the rook hops over the king
            return Optional.of(new Plan(lanes));
        }

        List<Integer> clears = new ArrayList<>();
        if (before[to] != null) clears.add(to);
        if (enPassant) clears.add(Squares.of(Squares.file(to), Squares.rank(from)));
        int[] clearArr = clears.stream().mapToInt(Integer::intValue).toArray();
        lanes.add(new Lane(mover, from, to, landing, clearArr, mover.type() == PieceType.KNIGHT));
        return Optional.of(new Plan(lanes));
    }

    /** Distance between two squares in squares (straight line, so a diagonal counts the long way). */
    public static double distance(int from, int to) {
        double dx = Squares.file(to) - Squares.file(from);
        double dy = Squares.rank(to) - Squares.rank(from);
        return Math.sqrt(dx * dx + dy * dy);
    }

    /** How many ticks a flight over {@code distance} squares takes, rounded up to whole position updates. */
    public static int flightTicks(double distance, boolean jump) {
        double t = BASE_TICKS + TICKS_PER_SQUARE * distance + (jump ? JUMP_EXTRA_TICKS : 0);
        int ticks = (int) Math.round(t);
        ticks = Math.max(MIN_TICKS, Math.min(MAX_TICKS, ticks));
        return frames(ticks) * KEY_TICKS;
    }

    /** Number of position updates for a flight of {@code ticks} ticks. */
    public static int frames(int ticks) {
        return Math.max(1, (ticks + KEY_TICKS - 1) / KEY_TICKS);
    }

    /** How far along the flight (0..1) position update number {@code frame} (1..frames) is: eased so it starts and stops softly. */
    public static double progress(int frame, int frames) {
        double s = Math.max(0, Math.min(1, (double) frame / frames));
        return s * s * (3 - 2 * s);
    }

    /** Extra height in blocks at flight progress {@code s} (0..1) for a jump with the given {@code peak}: 0 at both ends. */
    public static double lift(double s, double peak) {
        double t = Math.max(0, Math.min(1, s));
        return 4 * peak * t * (1 - t);
    }

    /**
     * Jump height (blocks) so a piece clears the tallest piece it has to get over. {@code tallest} is that piece's height in
     * blocks (0 if none). The arc is only at full height in the middle, so there is some extra room.
     */
    public static int jumpPeak(int tallest) {
        return Math.max(MIN_JUMP_PEAK, (int) Math.ceil((tallest + 1) * 1.3));
    }

    /**
     * Where the flying piece is (offset from its start, in blocks) at position update {@code frame}.
     *
     * @return {dx, dy, dz}
     */
    public static double[] offset(double dx, double dz, boolean jump, double peak, int frame, int frames) {
        double p = progress(frame, frames);
        double s = Math.max(0, Math.min(1, (double) frame / frames));
        return new double[]{dx * p, jump ? lift(s, peak) : 0, dz * p};
    }
}
