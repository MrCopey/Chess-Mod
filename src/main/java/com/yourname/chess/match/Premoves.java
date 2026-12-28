package com.yourname.chess.match;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Premoves: moves a player queues while it is not their turn. Pure Java (no Minecraft types), so it is tested here.
 *
 * <p>The queue is per match room and player, in memory only (a restart loses it). Several moves can be queued; one is
 * played on each of the player's own turns, in order. A queued move is only a pair of squares: whether it is legal is
 * decided when its turn comes ({@link #next}). If it is not legal then, the whole queue is cancelled.
 *
 * <p>While queueing, the player sees the board as it will be after their queued moves ({@link #virtualBoard}), and may
 * choose a target from the piece's movement pattern ({@link #targets}): blockers and check are ignored, but never a
 * square holding one of their own pieces. A pawn reaching the last rank always becomes a queen.
 */
public final class Premoves {
    /** One queued move. */
    public record Queued(int from, int to) {}

    /** One player's queue in one room. */
    public record Key(int room, UUID player) {}

    /** What to do now with the first queued move: play it, or cancel the whole queue. */
    public record Decision(Move move, boolean cancel) {
        public static Decision play(Move m) { return new Decision(m, false); }
        public static Decision cancelAll() { return new Decision(null, true); }
    }

    private final Map<Key, List<Queued>> queues = new HashMap<>();

    // ---------------------------------------------------------------- the queue

    /** The player's queued moves, oldest first (a copy; empty if none). */
    public List<Queued> queue(int room, UUID player) {
        List<Queued> q = queues.get(new Key(room, player));
        return q == null ? List.of() : new ArrayList<>(q);
    }

    public void add(int room, UUID player, int from, int to) {
        queues.computeIfAbsent(new Key(room, player), k -> new ArrayList<>()).add(new Queued(from, to));
    }

    /** Removes and returns the oldest queued move, or null. An emptied queue is dropped. */
    public Queued pop(int room, UUID player) {
        Key k = new Key(room, player);
        List<Queued> q = queues.get(k);
        if (q == null || q.isEmpty()) return null;
        Queued first = q.remove(0);
        if (q.isEmpty()) queues.remove(k);
        return first;
    }

    /** Cancels one player's premoves in one room. Returns true if there were any. */
    public boolean clear(int room, UUID player) {
        return queues.remove(new Key(room, player)) != null;
    }

    public void clearPlayer(UUID player) {
        queues.keySet().removeIf(k -> k.player().equals(player));
    }

    public void clearRoom(int room) {
        queues.keySet().removeIf(k -> k.room() == room);
    }

    public void clearAll() {
        queues.clear();
    }

    /** Everyone who has premoves queued (a snapshot, safe to loop over while changing the queues). */
    public List<Key> keys() {
        return new ArrayList<>(queues.keySet());
    }

    public boolean isEmpty() {
        return queues.isEmpty();
    }

    // ---------------------------------------------------------------- what the board will look like

    /** The squares (index 0..63) of the real position with every queued move made on it, ignoring all rules. */
    public static Piece[] virtualBoard(Position position, List<Queued> queue) {
        Piece[] b = new Piece[64];
        for (int sq = 0; sq < 64; sq++) b[sq] = position.pieceAt(sq);
        for (Queued q : queue) apply(b, q.from(), q.to());
        return b;
    }

    private static void apply(Piece[] b, int from, int to) {
        Piece p = b[from];
        if (p == null) return;
        b[from] = null;
        int lastRank = p.color() == Color.WHITE ? 7 : 0;
        if (p.type() == PieceType.PAWN && Squares.rank(to) == lastRank) p = new Piece(p.color(), PieceType.QUEEN);
        // Castling: the king moves two files, so the rook comes along.
        if (p.type() == PieceType.KING && Math.abs(Squares.file(to) - Squares.file(from)) == 2
                && Squares.rank(to) == Squares.rank(from)) {
            boolean kingSide = Squares.file(to) > Squares.file(from);
            int rank = Squares.rank(from);
            int rookFrom = Squares.of(kingSide ? 7 : 0, rank);
            int rookTo = Squares.of(kingSide ? 5 : 3, rank);
            Piece rook = b[rookFrom];
            if (rook != null && rook.type() == PieceType.ROOK && rook.color() == p.color()) {
                b[rookFrom] = null;
                b[rookTo] = rook;
            }
        }
        b[to] = p;
    }

    // ---------------------------------------------------------------- targets

    private static final int[][] KNIGHT = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
    private static final int[][] DIAGONAL = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int[][] STRAIGHT = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /**
     * Squares a piece of {@code mine} standing on {@code from} may be premoved to: its movement pattern on the given
     * board ({@link #virtualBoard}), ignoring blockers and check, never onto an own piece. Empty if the square holds
     * no piece of that colour.
     */
    public static Set<Integer> targets(Piece[] board, Color mine, int from) {
        return targets(board, mine, from, true);
    }

    /** Same; {@code castling} false leaves out the two castling squares (Giveaway has no castling). */
    public static Set<Integer> targets(Piece[] board, Color mine, int from, boolean castling) {
        Set<Integer> out = new LinkedHashSet<>();
        Piece p = board[from];
        if (p == null || p.color() != mine) return out;
        int f = Squares.file(from), r = Squares.rank(from);
        switch (p.type()) {
            case PAWN -> {
                int dir = mine == Color.WHITE ? 1 : -1;
                int startRank = mine == Color.WHITE ? 1 : 6;
                if (Squares.onBoard(f, r + dir) && board[Squares.of(f, r + dir)] == null) {
                    add(out, board, mine, f, r + dir);
                    if (r == startRank && board[Squares.of(f, r + 2 * dir)] == null) add(out, board, mine, f, r + 2 * dir);
                }
                // Diagonals count even when empty (a capture or en passant may be there by the time the turn comes).
                add(out, board, mine, f - 1, r + dir);
                add(out, board, mine, f + 1, r + dir);
            }
            case KNIGHT -> {
                for (int[] d : KNIGHT) add(out, board, mine, f + d[0], r + d[1]);
            }
            case KING -> {
                for (int[] d : DIAGONAL) add(out, board, mine, f + d[0], r + d[1]);
                for (int[] d : STRAIGHT) add(out, board, mine, f + d[0], r + d[1]);
                int home = mine == Color.WHITE ? 0 : 7;
                if (castling && f == 4 && r == home) { // castling is offered from the home square; whether it is legal is decided later
                    add(out, board, mine, 6, home);
                    add(out, board, mine, 2, home);
                }
            }
            case BISHOP -> slide(out, board, mine, f, r, DIAGONAL);
            case ROOK -> slide(out, board, mine, f, r, STRAIGHT);
            case QUEEN -> {
                slide(out, board, mine, f, r, DIAGONAL);
                slide(out, board, mine, f, r, STRAIGHT);
            }
        }
        return out;
    }

    private static void slide(Set<Integer> out, Piece[] board, Color mine, int f, int r, int[][] dirs) {
        for (int[] d : dirs) {
            for (int k = 1; k < 8; k++) add(out, board, mine, f + d[0] * k, r + d[1] * k);
        }
    }

    private static void add(Set<Integer> out, Piece[] board, Color mine, int f, int r) {
        if (!Squares.onBoard(f, r)) return;
        int sq = Squares.of(f, r);
        Piece there = board[sq];
        if (there != null && there.color() == mine) return;
        out.add(sq);
    }

    // ---------------------------------------------------------------- playing the first premove

    /**
     * The action-bar text for a queue that {@link #next} cancelled. In Giveaway a premove that is no longer allowed because
     * the opponent's move forced a capture says so; otherwise it is the usual "Premove cancelled.".
     */
    public static String cancelReason(Game game, List<Queued> queue) {
        if (game.mode() == com.yourname.chess.engine.GameMode.GIVEAWAY && !game.isOver() && !queue.isEmpty()) {
            for (Move m : game.legalMoves()) {
                if (game.position().capturedPiece(m) != null) return "Premove cancelled: you must capture.";
            }
        }
        return "Premove cancelled.";
    }

    /**
     * Decides what to do with the first queued move when it is the player's turn: play it (a pawn reaching the last
     * rank promotes to a queen), or cancel the whole queue because it is not legal any more (or there is nothing to
     * play, or the game is over).
     */
    public static Decision next(Game game, List<Queued> queue) {
        if (queue.isEmpty() || game.isOver()) return Decision.cancelAll();
        Queued q = queue.get(0);
        boolean promoting = game.needsPromotion(q.from(), q.to());
        return game.findLegal(q.from(), q.to(), promoting ? PieceType.QUEEN : null)
                .map(Decision::play)
                .orElseGet(Decision::cancelAll);
    }
}
