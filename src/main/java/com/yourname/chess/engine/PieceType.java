package com.yourname.chess.engine;

public enum PieceType {
    PAWN('p'), KNIGHT('n'), BISHOP('b'), ROOK('r'), QUEEN('q'), KING('k');

    private final char letter;

    PieceType(char letter) {
        this.letter = letter;
    }

    /** Lower-case FEN/UCI letter. */
    public char letter() {
        return letter;
    }

    public static PieceType fromLetter(char c) {
        char l = Character.toLowerCase(c);
        for (PieceType t : values()) {
            if (t.letter == l) return t;
        }
        throw new IllegalArgumentException("Unknown piece letter: " + c);
    }
}
