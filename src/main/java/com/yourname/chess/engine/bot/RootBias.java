package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;

/**
 * A personality nudge for move choice: a small bonus (centipawns) added to a root move <em>only when the
 * search has already found it to be about as good as the alternatives</em>. It can break ties and flavour
 * the style ("likes rook moves"); it never makes the bot play a move the search considers clearly worse, and
 * it cannot make an illegal move, because it only ever re-ranks the legal moves the search produced.
 */
@FunctionalInterface
public interface RootBias {
    int bonus(Position before, Move move);

    /**
     * The style bonuses a profile can ask for: a bonus for moving a rook and a bonus for capturing a pawn. Returns
     * null when both are zero (no bias at all).
     */
    static RootBias of(int rookBonusCp, int pawnCaptureBonusCp) {
        return of(rookBonusCp, pawnCaptureBonusCp, 0);
    }

    /**
     * Same, plus the Skeleton style ({@link #ranged}): {@code rangedBonusCp} is the size of its nudges. Returns null
     * when all three are zero (no bias at all).
     */
    static RootBias of(int rookBonusCp, int pawnCaptureBonusCp, int rangedBonusCp) {
        if (rookBonusCp <= 0 && pawnCaptureBonusCp <= 0 && rangedBonusCp <= 0) return null;
        RootBias ranged = rangedBonusCp > 0 ? ranged(rangedBonusCp) : null;
        return (pos, m) -> {
            int bonus = ranged == null ? 0 : ranged.bonus(pos, m);
            Piece mover = pos.pieceAt(m.from());
            if (rookBonusCp > 0 && mover != null && mover.type() == PieceType.ROOK) bonus += rookBonusCp;
            if (pawnCaptureBonusCp > 0) {
                Piece taken = pos.capturedPiece(m);
                if (taken != null && taken.type() == PieceType.PAWN) bonus += pawnCaptureBonusCp;
            }
            return bonus;
        };
    }

    /**
     * Skeleton's style, a nudge of {@code cp} centipawns (like the other biases it only breaks ties between moves the
     * search rates about equal): <b>+cp</b> for a bishop, rook or queen moving at least 3 squares (long-range play),
     * <b>+cp</b> for a rook or queen landing on a file with no pawns at all (an open file), and <b>-cp/2</b> for any
     * piece (not pawn or king) that lands right next to an enemy piece other than a pawn or king ("keeps its
     * distance from dangerous pieces").
     */
    static RootBias ranged(int cp) {
        return (pos, m) -> {
            Piece mover = pos.pieceAt(m.from());
            if (mover == null) return 0;
            PieceType t = mover.type();
            int from = m.from(), to = m.to();
            int bonus = 0;
            boolean slider = t == PieceType.BISHOP || t == PieceType.ROOK || t == PieceType.QUEEN;
            int dist = Math.max(Math.abs((from & 7) - (to & 7)), Math.abs((from >> 3) - (to >> 3)));
            if (slider && dist >= 3) bonus += cp;
            if ((t == PieceType.ROOK || t == PieceType.QUEEN) && openFile(pos, to & 7)) bonus += cp;
            if (t != PieceType.PAWN && t != PieceType.KING && dangerNear(pos, to, mover)) bonus -= cp / 2;
            return bonus;
        };
    }

    private static boolean openFile(Position pos, int file) {
        for (int rank = 0; rank < 8; rank++) {
            Piece p = pos.pieceAt(rank * 8 + file);
            if (p != null && p.type() == PieceType.PAWN) return false;
        }
        return true;
    }

    private static boolean dangerNear(Position pos, int sq, Piece mover) {
        for (int df = -1; df <= 1; df++) {
            for (int dr = -1; dr <= 1; dr++) {
                if (df == 0 && dr == 0) continue;
                int f = (sq & 7) + df, r = (sq >> 3) + dr;
                if (f < 0 || f > 7 || r < 0 || r > 7) continue;
                Piece p = pos.pieceAt(r * 8 + f);
                if (p != null && p.color() != mover.color() && p.type() != PieceType.PAWN && p.type() != PieceType.KING) return true;
            }
        }
        return false;
    }
}
