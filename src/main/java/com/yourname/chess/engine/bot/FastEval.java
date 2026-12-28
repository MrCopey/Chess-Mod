package com.yourname.chess.engine.bot;

/**
 * Static evaluation of a {@link FastBoard}, in centipawns from the side to move's point of view.
 * Material and piece-square tables (the "simplified evaluation function"), plus bishop pair, mobility,
 * rooks on open files, pawn structure (passed, doubled, isolated pawns) and a pawn shield for the king.
 */
final class FastEval {
    private FastEval() {}

    static final int[] VALUE = {0, 100, 320, 330, 500, 900, 0}; // indexed by piece type 1..6

    // Tables are written rank 8 first (as read on a diagram), files a..h, from white's point of view.
    private static final int[][] PST = {
            null,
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

    /** Bonus for a passed pawn by how far it has advanced (rank 0..7 from its own side). */
    private static final int[] PASSED = {0, 5, 10, 20, 35, 60, 100, 0};

    private static final int[] MOB_WEIGHT = {0, 0, 4, 3, 2, 1, 0}; // per reachable square: N, B, R, Q

    private static final int TEMPO = 10;

    static int evaluate(FastBoard b) {
        int[] sq = b.squares();
        int[] pawnsOnFile = new int[2 * 8];
        int[] backPawn = new int[2 * 8]; // least advanced pawn per colour/file, as a rank from its own side; 99 = none
        java.util.Arrays.fill(backPawn, 99);
        int nonPawn = 0;
        for (int s = 0; s < 64; s++) {
            int p = sq[s];
            if (p == 0) continue;
            int type = p & 7, col = p >> 3;
            if (type == FastBoard.PAWN) {
                pawnsOnFile[col * 8 + (s & 7)]++;
                int rel = col == 0 ? (s >> 3) : 7 - (s >> 3);
                if (rel < backPawn[col * 8 + (s & 7)]) backPawn[col * 8 + (s & 7)] = rel;
            } else if (type != FastBoard.KING) {
                nonPawn += VALUE[type];
            }
        }
        boolean endgame = nonPawn <= 2600;
        int pawnCount = 0;
        for (int i = 0; i < 16; i++) pawnCount += pawnsOnFile[i];
        if (pawnCount == 0 && nonPawn <= 330) return 0; // bare kings, or a king and one minor piece: dead draw

        int score = 0; // white's point of view
        int[] bishops = new int[2];
        for (int s = 0; s < 64; s++) {
            int p = sq[s];
            if (p == 0) continue;
            int type = p & 7, col = p >> 3;
            int file = s & 7, rank = s >> 3;
            int row = col == 0 ? 7 - rank : rank;
            int idx = row * 8 + file;
            int v = VALUE[type];
            if (type == FastBoard.KING) {
                v += endgame ? KING_END[idx] : PST[type][idx];
                if (!endgame) v += kingShield(sq, s, col);
            } else {
                v += PST[type][idx];
            }
            switch (type) {
                case FastBoard.PAWN -> {
                    int rel = col == 0 ? rank : 7 - rank;
                    boolean passed = true;
                    int enemy = col ^ 1;
                    for (int f = Math.max(0, file - 1); f <= Math.min(7, file + 1) && passed; f++) {
                        // An enemy pawn ahead of us on this or an adjacent file stops the pawn being passed.
                        int e = backPawn[enemy * 8 + f];
                        if (e != 99 && (7 - e) > rel) passed = false;
                    }
                    if (passed) v += PASSED[rel] + (endgame ? PASSED[rel] / 2 : 0);
                    if (pawnsOnFile[col * 8 + file] > 1) v -= 12;
                    boolean isolated = (file == 0 || pawnsOnFile[col * 8 + file - 1] == 0)
                            && (file == 7 || pawnsOnFile[col * 8 + file + 1] == 0);
                    if (isolated) v -= 12;
                }
                case FastBoard.BISHOP -> {
                    bishops[col]++;
                    v += MOB_WEIGHT[type] * mobility(b, s, col, 4, 8);
                }
                case FastBoard.KNIGHT -> v += MOB_WEIGHT[type] * knightMobility(b, s, col);
                case FastBoard.ROOK -> {
                    int own = pawnsOnFile[col * 8 + file], opp = pawnsOnFile[(col ^ 1) * 8 + file];
                    if (own == 0) v += opp == 0 ? 20 : 10;
                    v += MOB_WEIGHT[type] * mobility(b, s, col, 0, 4);
                }
                case FastBoard.QUEEN -> v += MOB_WEIGHT[type] * mobility(b, s, col, 0, 8);
                default -> { }
            }
            score += col == 0 ? v : -v;
        }
        if (bishops[0] >= 2) score += 30;
        if (bishops[1] >= 2) score -= 30;
        score += b.side == FastBoard.WHITE ? TEMPO : -TEMPO;
        return b.side == FastBoard.WHITE ? score : -score;
    }

    private static int mobility(FastBoard b, int s, int col, int firstDir, int lastDir) {
        int[] sq = b.squares();
        int[][] rays = b.rays(s);
        int n = 0;
        for (int d = firstDir; d < lastDir; d++) {
            for (int t : rays[d]) {
                int p = sq[t];
                if (p == 0) {
                    n++;
                    continue;
                }
                if ((p >> 3) != col) n++;
                break;
            }
        }
        return n;
    }

    private static int knightMobility(FastBoard b, int s, int col) {
        int[] sq = b.squares();
        int n = 0;
        for (int t : b.knightTargets(s)) {
            int p = sq[t];
            if (p == 0 || (p >> 3) != col) n++;
        }
        return n;
    }

    /** Own pawns directly in front of a castled-looking king (middlegame only). */
    private static int kingShield(int[] sq, int ks, int col) {
        int file = ks & 7, rank = ks >> 3;
        int forward = col == 0 ? 1 : -1;
        int r1 = rank + forward;
        if (r1 < 0 || r1 > 7) return 0;
        int homeRank = col == 0 ? 0 : 7;
        if (rank != homeRank && rank != homeRank + forward) return 0;
        int pawn = FastBoard.PAWN | (col << 3);
        int bonus = 0;
        for (int f = Math.max(0, file - 1); f <= Math.min(7, file + 1); f++) {
            if (sq[r1 * 8 + f] == pawn) bonus += 10;
            else {
                int r2 = r1 + forward;
                if (r2 >= 0 && r2 <= 7 && sq[r2 * 8 + f] == pawn) bonus += 5;
                else bonus -= 8;
            }
        }
        return bonus;
    }
}
