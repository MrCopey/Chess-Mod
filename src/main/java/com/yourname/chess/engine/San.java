package com.yourname.chess.engine;

import java.util.List;

/** Standard algebraic notation for a legal move in a given position. */
public final class San {
    private San() {}

    public static String of(Position pos, Move m) {
        return of(pos, m, pos.legalMoves(), true);
    }

    /**
     * Same, for a variant: {@code legal} is the mode's legal move list (used to tell identical pieces apart) and
     * {@code checkSuffix} says whether the standard "+" and "#" are written (Giveaway has no check).
     */
    public static String of(Position pos, Move m, List<Move> legal, boolean checkSuffix) {
        String suffix = "";
        if (checkSuffix) {
            Position after = pos.play(m);
            if (after.inCheck()) suffix = after.legalMoves().isEmpty() ? "#" : "+";
        }
        return of(pos, m, legal, suffix);
    }

    /** Same, with the ending ("+", "#" or "") worked out by the caller (Atomic does this with its own rules). */
    public static String of(Position pos, Move m, List<Move> legal, String suffix) {
        Piece mover = pos.pieceAt(m.from());
        StringBuilder sb = new StringBuilder();
        if (pos.isCastling(m)) {
            sb.append(m.to() > m.from() ? "O-O" : "O-O-O");
        } else {
            boolean capture = pos.capturedPiece(m) != null;
            if (mover.type() == PieceType.PAWN) {
                if (capture) sb.append((char) ('a' + Squares.file(m.from())));
            } else {
                sb.append(Character.toUpperCase(mover.type().letter()));
                sb.append(disambiguation(legal, pos, m, mover));
            }
            if (capture) sb.append('x');
            sb.append(Squares.name(m.to()));
            if (m.promotion() != null) {
                sb.append('=').append(Character.toUpperCase(m.promotion().letter()));
            }
        }
        return sb.append(suffix).toString();
    }

    private static String disambiguation(List<Move> legal, Position pos, Move m, Piece mover) {
        boolean ambiguous = false, sameFile = false, sameRank = false;
        for (Move other : legal) {
            if (other.to() != m.to() || other.from() == m.from()) continue;
            Piece p = pos.pieceAt(other.from());
            if (p.type() != mover.type()) continue;
            ambiguous = true;
            if (Squares.file(other.from()) == Squares.file(m.from())) sameFile = true;
            if (Squares.rank(other.from()) == Squares.rank(m.from())) sameRank = true;
        }
        if (!ambiguous) return "";
        if (!sameFile) return String.valueOf((char) ('a' + Squares.file(m.from())));
        if (!sameRank) return String.valueOf((char) ('1' + Squares.rank(m.from())));
        return Squares.name(m.from());
    }
}
