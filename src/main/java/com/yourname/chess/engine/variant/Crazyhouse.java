package com.yourname.chess.engine.variant;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;

import java.util.ArrayList;
import java.util.List;

/**
 * Crazy House (Crazyhouse) rules, as pure functions on a {@link Position} plus a small immutable {@link State}.
 *
 * <ul>
 *   <li>A piece you capture goes into your <b>pocket</b> (it changes colour). Instead of a move you may <b>drop</b> a pocket piece on
 *       any empty square. A drop uses the whole turn, so a capture and a drop are always two different turns.</li>
 *   <li>Pawns may not be dropped on the first or last rank. Other pieces may, unless {@link #CLOSE_BACK_RANKS_FOR_ALL_PIECES} is set.</li>
 *   <li>A promoted piece that is captured goes into the pocket as a <b>pawn</b> ({@link State#promoted()} remembers which
 *       squares hold promoted pieces).</li>
 *   <li>A drop may not leave your own king in check, but it may block a check, and it may give check or checkmate.
 *       So "checkmate" means no legal move <b>and</b> no legal drop.</li>
 *   <li>A dropped pawn on its second rank may still move two squares; a dropped rook never gets castling rights (rights
 *       belong to the original pieces and are already gone when the square is free).</li>
 * </ul>
 */
public final class Crazyhouse {
    private Crazyhouse() {}

    /**
     * The user wrote "can't go on back ranks". Standard Crazyhouse only forbids <b>pawns</b> there. Set this to true to close the
     * first and last rank to every dropped piece instead (one-line switch).
     */
    public static final boolean CLOSE_BACK_RANKS_FOR_ALL_PIECES = false;

    /** The pocket piece types in pocket order. */
    public static final PieceType[] POCKET_TYPES = {PieceType.PAWN, PieceType.KNIGHT, PieceType.BISHOP, PieceType.ROOK, PieceType.QUEEN};

    /** Both pockets and the set of squares that hold a promoted piece. Immutable. */
    public static final class State {
        public static final State EMPTY = new State(new int[10], 0L);

        private final int[] pockets; // [colour * 5 + piece ordinal PAWN..QUEEN]
        private final long promoted; // bit per square

        State(int[] pockets, long promoted) {
            this.pockets = pockets;
            this.promoted = promoted;
        }

        /** How many pieces of this type the colour holds in its pocket. */
        public int count(Color c, PieceType t) {
            return t == PieceType.KING ? 0 : pockets[idx(c, t)];
        }

        public int total(Color c) {
            int n = 0;
            for (PieceType t : POCKET_TYPES) n += count(c, t);
            return n;
        }

        public boolean isPromoted(int sq) {
            return (promoted & (1L << sq)) != 0;
        }

        /** A state with extra pocket pieces (used to set up test positions and by captures). */
        public State withPocket(Color c, PieceType t, int delta) {
            int[] p = pockets.clone();
            p[idx(c, t)] += delta;
            return new State(p, promoted);
        }

        State withPromoted(long mask) {
            return new State(pockets, mask);
        }

        long promotedMask() {
            return promoted;
        }

        /** Text for the repetition key and saves: "pppnn/Q 1f0" style, stable and unique. */
        public String key() {
            StringBuilder sb = new StringBuilder();
            for (int c = 0; c < 2; c++) {
                for (int t = 0; t < 5; t++) sb.append(pockets[c * 5 + t]).append(t < 4 ? "," : "");
                sb.append(c == 0 ? "/" : "");
            }
            return sb.append(' ').append(Long.toHexString(promoted)).toString();
        }
    }

    private static int idx(Color c, PieceType t) {
        return (c == Color.WHITE ? 0 : 5) + t.ordinal();
    }

    // ---------------------------------------------------------------- legal moves and drops

    /** Every legal move (ordinary moves first) and every legal drop for the side to move. */
    public static List<Move> legalMoves(Position p, State s) {
        List<Move> out = new ArrayList<>(p.legalMoves());
        out.addAll(legalDrops(p, s));
        return out;
    }

    /** Every legal drop for the side to move. */
    public static List<Move> legalDrops(Position p, State s) {
        List<Move> out = new ArrayList<>();
        Color me = p.turn();
        boolean check = p.inCheck();
        for (PieceType t : POCKET_TYPES) {
            if (s.count(me, t) == 0) continue;
            for (int sq = 0; sq < 64; sq++) {
                if (p.pieceAt(sq) != null) continue;
                if (!allowedSquare(t, sq)) continue;
                Move drop = Move.drop(t, sq);
                // A drop only adds a piece, so it can only matter when the king is in check (it must block).
                if (check && p.play(drop).inCheck(me)) continue;
                out.add(drop);
            }
        }
        return out;
    }

    /** Whether a piece of this type may be dropped on the square (the rank rule only). */
    public static boolean allowedSquare(PieceType t, int sq) {
        int rank = Squares.rank(sq);
        boolean back = rank == 0 || rank == 7;
        return !back || (t != PieceType.PAWN && !CLOSE_BACK_RANKS_FOR_ALL_PIECES);
    }

    // ---------------------------------------------------------------- state changes

    /** The state after an ordinary move {@code m} is played in {@code before}: captures fill the pocket, promoted flags follow. */
    public static State afterMove(Position before, State s, Move m) {
        Color me = before.turn();
        long promoted = s.promotedMask();
        int[] pockets = null;
        Piece captured = before.capturedPiece(m);
        if (captured != null) {
            int victimSq = before.isEnPassant(m) ? Squares.of(Squares.file(m.to()), Squares.rank(m.from())) : m.to();
            PieceType gained = s.isPromoted(victimSq) ? PieceType.PAWN : captured.type();
            pockets = s.pockets.clone();
            if (gained != PieceType.KING) pockets[idx(me, gained)]++;
            promoted &= ~(1L << victimSq);
        }
        boolean carried = (promoted & (1L << m.from())) != 0;
        promoted &= ~(1L << m.from());
        promoted &= ~(1L << m.to());
        if (carried || m.promotion() != null) promoted |= 1L << m.to();
        return new State(pockets != null ? pockets : s.pockets, promoted);
    }

    /** The state after the side {@code c} drops a piece of type {@code t}. */
    public static State afterDrop(State s, Color c, PieceType t) {
        return s.withPocket(c, t, -1);
    }

    /** Repetition key: placement, side, castling, a legal en passant square, both pockets and the promoted squares. */
    public static String repetitionKey(Position p, State s) {
        return p.repetitionKey() + " " + s.key();
    }
}
