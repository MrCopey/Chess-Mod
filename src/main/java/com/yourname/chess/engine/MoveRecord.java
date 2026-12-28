package com.yourname.chess.engine;

/** One entry of the game history. {@code captured} is null if nothing was taken. */
public record MoveRecord(int ply, Color mover, Move move, String san, PieceType piece, Piece captured,
                         boolean castling, boolean enPassant, boolean check) {
}
