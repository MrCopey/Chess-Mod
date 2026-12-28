package com.yourname.chess.engine.variant;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.List;

/**
 * Giveaway (Antichess) rules, as pure functions on a {@link Position}. The position class itself stays the standard
 * chess one; this class only decides which moves are legal and when the game is over.
 *
 * <ul>
 *   <li>Capturing is compulsory. If any capture exists (en passant counts) the mover must choose one of the captures.</li>
 *   <li>The king is an ordinary piece: no check, no checkmate, it can be captured, there is no castling, and a pawn may
 *       promote to a king (so every promotion also exists as a king promotion).</li>
 *   <li>A side wins by having no pieces left or by having no legal move (stalemate is a win for the stalemated side).</li>
 * </ul>
 */
public final class Giveaway {
    private Giveaway() {}

    /** All legal moves for the side to move. */
    public static List<Move> legalMoves(Position p) {
        List<Move> all = new ArrayList<>(48);
        List<Move> captures = new ArrayList<>(8);
        for (Move m : p.pseudoLegalMoves()) {
            if (p.isCastling(m)) continue; // no castling in Giveaway
            add(p, m, all, captures);
            if (m.promotion() == PieceType.QUEEN) add(p, new Move(m.from(), m.to(), PieceType.KING), all, captures);
        }
        return captures.isEmpty() ? all : captures;
    }

    private static void add(Position p, Move m, List<Move> all, List<Move> captures) {
        all.add(m);
        if (p.capturedPiece(m) != null) captures.add(m);
    }

    /** True if the side to move has no piece on the board. */
    public static boolean hasNoPieces(Position p) {
        Color side = p.turn();
        for (int sq = 0; sq < 64; sq++) {
            Piece pc = p.pieceAt(sq);
            if (pc != null && pc.color() == side) return false;
        }
        return true;
    }

    /** True if the side to move has won: no pieces, or no legal move. */
    public static boolean sideToMoveWins(Position p) {
        return hasNoPieces(p) || legalMoves(p).isEmpty();
    }

    /**
     * Key for repetition detection: placement, side to move and the en-passant square only when an en-passant capture is
     * legal. Castling rights are left out (castling does not exist here).
     */
    public static String repetitionKey(Position p) {
        String placement = p.toFen().split(" ")[0];
        String epPart = "-";
        if (p.enPassantSquare() >= 0) {
            for (Move m : legalMoves(p)) {
                if (p.isEnPassant(m)) {
                    epPart = com.yourname.chess.engine.Squares.name(p.enPassantSquare());
                    break;
                }
            }
        }
        return placement + " " + (p.turn() == Color.WHITE ? "w" : "b") + " " + epPart;
    }
}
