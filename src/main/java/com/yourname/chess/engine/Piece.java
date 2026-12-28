package com.yourname.chess.engine;

public record Piece(Color color, PieceType type) {

    /** FEN character: upper case for white, lower case for black. */
    public char fenChar() {
        char c = type.letter();
        return color == Color.WHITE ? Character.toUpperCase(c) : c;
    }

    public static Piece fromFenChar(char c) {
        Color color = Character.isUpperCase(c) ? Color.WHITE : Color.BLACK;
        return new Piece(color, PieceType.fromLetter(c));
    }
}
