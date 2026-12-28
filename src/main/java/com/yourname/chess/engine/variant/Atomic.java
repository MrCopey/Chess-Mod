package com.yourname.chess.engine.variant;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Atomic chess rules, as pure functions on a {@link Position}. The position class stays the standard one; this class
 * decides which moves are legal, applies captures with their explosion, and tells when a king is in check.
 *
 * <ul>
 *   <li>Every capture explodes on the capture square (for en passant: the square the capturing pawn lands on). Removed:
 *       the captured piece (the en passant victim too), the capturing piece, and every <b>non-pawn</b> piece on the eight
 *       surrounding squares, of either colour. Pawns next to the blast survive. No chain reactions.</li>
 *   <li>A pawn that captures onto the last rank is blown up with the blast, so it never promotes: that capture is one move
 *       (promotion null), not four.</li>
 *   <li>A king can never capture, and no move may blow up the mover's own king. A move that blows up the enemy king wins and
 *       is legal even if the mover is in check.</li>
 *   <li>Kings may stand next to each other. While they touch, neither is in check (capturing either would remove both).</li>
 *   <li>Otherwise it is chess: a move that leaves the mover's king in check is illegal, and checkmate and stalemate exist.</li>
 * </ul>
 */
public final class Atomic {
    private Atomic() {}

    /** The position after a capture plus the squares where a piece was removed by the blast (never the square the mover left). */
    public record Blast(Position position, List<Integer> removed) {}

    /** All legal moves for the side to move. Empty when either king is already gone (the game is over). */
    public static List<Move> legalMoves(Position p) {
        Color me = p.turn();
        if (p.kingSquare(me) < 0 || p.kingSquare(me.opposite()) < 0) return List.of();
        List<Move> out = new ArrayList<>(48);
        for (Move raw : p.pseudoLegalMoves()) {
            Move m = raw;
            boolean capture = p.capturedPiece(m) != null;
            Position after;
            if (capture) {
                if (p.pieceAt(m.from()).type() == PieceType.KING) continue; // a king can never capture
                if (m.promotion() != null) {
                    if (m.promotion() != PieceType.QUEEN) continue; // one move per promoting capture: the pawn explodes anyway
                    m = new Move(m.from(), m.to(), null);
                }
                after = explode(p, m).position();
            } else {
                after = p.play(m);
            }
            if (after.kingSquare(me) < 0) continue; // never blow up your own king
            if (after.kingSquare(me.opposite()) < 0 || !inCheck(after, me)) out.add(m);
        }
        return out;
    }

    /** Applies a move: an ordinary move through {@link Position#play}, a capture with its explosion. */
    public static Position play(Position p, Move m) {
        return p.capturedPiece(m) != null ? explode(p, m).position() : p.play(m);
    }

    /** The squares a capture blows up (see {@link Blast}); empty for a move that is not a capture. */
    public static List<Integer> blast(Position p, Move m) {
        return p.capturedPiece(m) != null ? explode(p, m).removed() : List.of();
    }

    /**
     * Whether {@code side} is in check: its king is attacked and the kings do not touch. A missing king is never "in check"
     * (the game is over by then).
     */
    public static boolean inCheck(Position p, Color side) {
        int k = p.kingSquare(side);
        int e = p.kingSquare(side.opposite());
        if (k < 0 || e < 0) return false;
        if (Math.abs(Squares.file(k) - Squares.file(e)) <= 1 && Math.abs(Squares.rank(k) - Squares.rank(e)) <= 1) return false;
        return p.isAttacked(k, side.opposite());
    }

    /** Dead position: only the two kings are left (every other material can still end the game by an explosion or a mate). */
    public static boolean bareKings(Position p) {
        for (int sq = 0; sq < 64; sq++) {
            Piece pc = p.pieceAt(sq);
            if (pc != null && pc.type() != PieceType.KING) return false;
        }
        return true;
    }

    /** Repetition key: placement, side, castling rights and the en-passant square only when that capture is legal. */
    public static String repetitionKey(Position p) {
        String[] fen = p.toFen().split(" ");
        String epPart = "-";
        if (p.enPassantSquare() >= 0) {
            for (Move m : legalMoves(p)) {
                if (p.isEnPassant(m)) {
                    epPart = Squares.name(p.enPassantSquare());
                    break;
                }
            }
        }
        return fen[0] + " " + fen[1] + " " + fen[2] + " " + epPart;
    }

    // ---------------------------------------------------------------- the explosion

    private static Blast explode(Position p, Move m) {
        Piece[] b = new Piece[64];
        for (int sq = 0; sq < 64; sq++) b[sq] = p.pieceAt(sq);
        Color mover = p.turn();
        int centre = m.to();
        TreeSet<Integer> removed = new TreeSet<>();
        removed.add(centre); // the capturing piece lands here and explodes with the captured one
        if (p.isEnPassant(m)) {
            int victim = Squares.of(Squares.file(m.to()), Squares.rank(m.from()));
            b[victim] = null;
            removed.add(victim);
        }
        b[m.from()] = null;
        b[centre] = null;
        int cf = Squares.file(centre), cr = Squares.rank(centre);
        for (int df = -1; df <= 1; df++) {
            for (int dr = -1; dr <= 1; dr++) {
                if (df == 0 && dr == 0) continue;
                int nf = cf + df, nr = cr + dr;
                if (!Squares.onBoard(nf, nr)) continue;
                int n = Squares.of(nf, nr);
                Piece pc = b[n];
                if (pc != null && pc.type() != PieceType.PAWN) {
                    b[n] = null;
                    removed.add(n);
                }
            }
        }
        int castling = p.castlingRights() & clearMask(m.from());
        for (int sq : removed) castling &= clearMask(sq);
        Position after = Position.of(b, mover.opposite(), castling, -1, 0,
                mover == Color.BLACK ? p.fullmoveNumber() + 1 : p.fullmoveNumber());
        return new Blast(after, new ArrayList<>(removed));
    }

    private static int clearMask(int sq) {
        return switch (sq) {
            case 4 -> ~(Position.WK | Position.WQ);
            case 0 -> ~Position.WQ;
            case 7 -> ~Position.WK;
            case 60 -> ~(Position.BK | Position.BQ);
            case 56 -> ~Position.BQ;
            case 63 -> ~Position.BK;
            default -> ~0;
        };
    }
}
