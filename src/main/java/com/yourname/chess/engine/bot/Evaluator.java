package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;

/** Static evaluation: material plus piece-square tables ("simplified evaluation function"), in centipawns. */
final class Evaluator {
    private Evaluator() {}

    static final int[] VALUE = {100, 320, 330, 500, 900, 0}; // indexed by PieceType ordinal

    // Tables are written rank 8 first (as you read a diagram), files a..h, from White's point of view.
    private static final int[][] PST = {
            // PAWN
            {0, 0, 0, 0, 0, 0, 0, 0,
                    50, 50, 50, 50, 50, 50, 50, 50,
                    10, 10, 20, 30, 30, 20, 10, 10,
                    5, 5, 10, 25, 25, 10, 5, 5,
                    0, 0, 0, 20, 20, 0, 0, 0,
                    5, -5, -10, 0, 0, -10, -5, 5,
                    5, 10, 10, -20, -20, 10, 10, 5,
                    0, 0, 0, 0, 0, 0, 0, 0},
            // KNIGHT
            {-50, -40, -30, -30, -30, -30, -40, -50,
                    -40, -20, 0, 0, 0, 0, -20, -40,
                    -30, 0, 10, 15, 15, 10, 0, -30,
                    -30, 5, 15, 20, 20, 15, 5, -30,
                    -30, 0, 15, 20, 20, 15, 0, -30,
                    -30, 5, 10, 15, 15, 10, 5, -30,
                    -40, -20, 0, 5, 5, 0, -20, -40,
                    -50, -40, -30, -30, -30, -30, -40, -50},
            // BISHOP
            {-20, -10, -10, -10, -10, -10, -10, -20,
                    -10, 0, 0, 0, 0, 0, 0, -10,
                    -10, 0, 5, 10, 10, 5, 0, -10,
                    -10, 5, 5, 10, 10, 5, 5, -10,
                    -10, 0, 10, 10, 10, 10, 0, -10,
                    -10, 10, 10, 10, 10, 10, 10, -10,
                    -10, 5, 0, 0, 0, 0, 5, -10,
                    -20, -10, -10, -10, -10, -10, -10, -20},
            // ROOK
            {0, 0, 0, 0, 0, 0, 0, 0,
                    5, 10, 10, 10, 10, 10, 10, 5,
                    -5, 0, 0, 0, 0, 0, 0, -5,
                    -5, 0, 0, 0, 0, 0, 0, -5,
                    -5, 0, 0, 0, 0, 0, 0, -5,
                    -5, 0, 0, 0, 0, 0, 0, -5,
                    -5, 0, 0, 0, 0, 0, 0, -5,
                    0, 0, 0, 5, 5, 0, 0, 0},
            // QUEEN
            {-20, -10, -10, -5, -5, -10, -10, -20,
                    -10, 0, 0, 0, 0, 0, 0, -10,
                    -10, 0, 5, 5, 5, 5, 0, -10,
                    -5, 0, 5, 5, 5, 5, 0, -5,
                    0, 0, 5, 5, 5, 5, 0, -5,
                    -10, 5, 5, 5, 5, 5, 0, -10,
                    -10, 0, 5, 0, 0, 0, 0, -10,
                    -20, -10, -10, -5, -5, -10, -10, -20},
            // KING (middlegame)
            {-30, -40, -40, -50, -50, -40, -40, -30,
                    -30, -40, -40, -50, -50, -40, -40, -30,
                    -30, -40, -40, -50, -50, -40, -40, -30,
                    -30, -40, -40, -50, -50, -40, -40, -30,
                    -20, -30, -30, -40, -40, -30, -30, -20,
                    -10, -20, -20, -20, -20, -20, -20, -10,
                    20, 20, 0, 0, 0, 0, 20, 20,
                    20, 30, 10, 0, 0, 10, 30, 20},
    };

    private static final int[] KING_END = {
            -50, -40, -30, -20, -20, -30, -40, -50,
            -30, -20, -10, 0, 0, -10, -20, -30,
            -30, -10, 20, 30, 30, 20, -10, -30,
            -30, -10, 30, 40, 40, 30, -10, -30,
            -30, -10, 30, 40, 40, 30, -10, -30,
            -30, -10, 20, 30, 30, 20, -10, -30,
            -30, -30, 0, 0, 0, 0, -30, -30,
            -50, -30, -30, -30, -30, -30, -30, -50};

    /** Score from the side to move's point of view. */
    static int evaluate(Position pos) {
        int nonPawn = 0;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = pos.pieceAt(sq);
            if (p != null && p.type() != PieceType.PAWN && p.type() != PieceType.KING) {
                nonPawn += VALUE[p.type().ordinal()];
            }
        }
        boolean endgame = nonPawn <= 2600;

        int score = 0;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = pos.pieceAt(sq);
            if (p == null) continue;
            int file = sq & 7;
            int rank = sq >> 3;
            int row = p.color() == Color.WHITE ? 7 - rank : rank;
            int idx = row * 8 + file;
            int type = p.type().ordinal();
            int v = VALUE[type];
            if (p.type() == PieceType.KING) {
                v += endgame ? KING_END[idx] : PST[type][idx];
            } else {
                v += PST[type][idx];
            }
            score += p.color() == Color.WHITE ? v : -v;
        }
        return pos.turn() == Color.WHITE ? score : -score;
    }
}
