package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;

import java.util.Random;

/**
 * A fast mutable board used only by the bot's search (make / unmake, incremental hash). The rest of the mod
 * keeps using the immutable {@link Position}; this class is converted from it once per search.
 *
 * <p>Pieces are ints: 0 empty, 1..6 = white pawn, knight, bishop, rook, queen, king; black adds 8. So
 * {@code (code & 7) - 1} is the ordinal of {@link PieceType} and {@code code >> 3} is the colour (0 white).
 * Squares use the engine's numbering (a1 = 0, h8 = 63).
 *
 * <p>A move is packed in an int: from | to << 6 | promotionType << 12 (promotionType 0 = none, 2..5 = N B R Q).
 */
public final class FastBoard {
    public static final int EMPTY = 0, PAWN = 1, KNIGHT = 2, BISHOP = 3, ROOK = 4, QUEEN = 5, KING = 6;
    public static final int WHITE = 0, BLACK = 1;
    static final int WK = 1, WQ = 2, BK = 4, BQ = 8;

    // ---------------------------------------------------------------- tables

    private static final int[][] KNIGHT_T = new int[64][];
    private static final int[][] KING_T = new int[64][];
    /** Rays per square: 0 N, 1 S, 2 E, 3 W (rook directions), 4 NE, 5 NW, 6 SE, 7 SW (bishop directions). */
    private static final int[][][] RAY = new int[64][8][];
    private static final int[][] DIRS = {{0, 1}, {0, -1}, {1, 0}, {-1, 0}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}};

    private static final long[][] Z_PIECE = new long[16][64];
    private static final long[] Z_CASTLE = new long[16];
    private static final long[] Z_EP = new long[8];
    private static final long Z_SIDE;

    private static final int[] CASTLE_MASK = new int[64];

    static {
        for (int sq = 0; sq < 64; sq++) {
            int f = sq & 7, r = sq >> 3;
            int[][] kn = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
            KNIGHT_T[sq] = targets(f, r, kn);
            KING_T[sq] = targets(f, r, DIRS);
            for (int d = 0; d < 8; d++) {
                int n = 0;
                int[] tmp = new int[7];
                int ff = f + DIRS[d][0], rr = r + DIRS[d][1];
                while (ff >= 0 && ff < 8 && rr >= 0 && rr < 8) {
                    tmp[n++] = rr * 8 + ff;
                    ff += DIRS[d][0];
                    rr += DIRS[d][1];
                }
                RAY[sq][d] = java.util.Arrays.copyOf(tmp, n);
            }
            CASTLE_MASK[sq] = 15;
        }
        CASTLE_MASK[4] = 15 & ~(WK | WQ);
        CASTLE_MASK[0] = 15 & ~WQ;
        CASTLE_MASK[7] = 15 & ~WK;
        CASTLE_MASK[60] = 15 & ~(BK | BQ);
        CASTLE_MASK[56] = 15 & ~BQ;
        CASTLE_MASK[63] = 15 & ~BK;

        Random rnd = new Random(0x5EEDC0FFEEL);
        for (int p = 0; p < 16; p++) for (int s = 0; s < 64; s++) Z_PIECE[p][s] = rnd.nextLong();
        for (int i = 0; i < 16; i++) Z_CASTLE[i] = rnd.nextLong();
        for (int i = 0; i < 8; i++) Z_EP[i] = rnd.nextLong();
        Z_SIDE = rnd.nextLong();
    }

    private static int[] targets(int f, int r, int[][] deltas) {
        int[] tmp = new int[8];
        int n = 0;
        for (int[] d : deltas) {
            int ff = f + d[0], rr = r + d[1];
            if (ff >= 0 && ff < 8 && rr >= 0 && rr < 8) tmp[n++] = rr * 8 + ff;
        }
        return java.util.Arrays.copyOf(tmp, n);
    }

    // ---------------------------------------------------------------- state

    final int[] sq = new int[64];
    int side;
    int castling;
    int ep = -1;
    int halfmove;
    long hash;
    final int[] king = new int[2];

    private static final int MAX_STACK = 1024;
    private final int[] uCastling = new int[MAX_STACK];
    private final int[] uEp = new int[MAX_STACK];
    private final int[] uHalf = new int[MAX_STACK];
    private final long[] uHash = new long[MAX_STACK];
    private final int[] uCaptured = new int[MAX_STACK];
    private final int[] uMove = new int[MAX_STACK];
    private final boolean[] uEpCapture = new boolean[MAX_STACK];
    private int sp;

    public static FastBoard from(Position p) {
        FastBoard b = new FastBoard();
        for (int s = 0; s < 64; s++) {
            Piece pc = p.pieceAt(s);
            if (pc == null) continue;
            int code = (pc.type().ordinal() + 1) | (pc.color() == Color.BLACK ? 8 : 0);
            b.sq[s] = code;
            if ((code & 7) == KING) b.king[code >> 3] = s;
        }
        b.side = p.turn() == Color.WHITE ? WHITE : BLACK;
        b.castling = p.castlingRights();
        b.ep = p.enPassantSquare();
        b.halfmove = p.halfmoveClock();
        b.hash = b.computeHash();
        return b;
    }

    public static FastBoard fromFen(String fen) {
        return from(Position.fromFen(fen));
    }

    private long computeHash() {
        long h = 0;
        for (int s = 0; s < 64; s++) if (sq[s] != 0) h ^= Z_PIECE[sq[s]][s];
        h ^= Z_CASTLE[castling];
        if (epCapturable()) h ^= Z_EP[ep & 7];
        if (side == BLACK) h ^= Z_SIDE;
        return h;
    }

    /** The en-passant square only matters for the hash when a pawn of the side to move can really use it. */
    private boolean epCapturable() {
        if (ep < 0) return false;
        int f = ep & 7;
        if (side == WHITE) {
            return (f > 0 && sq[ep - 9] == PAWN) || (f < 7 && sq[ep - 7] == PAWN);
        }
        return (f > 0 && sq[ep + 7] == (PAWN | 8)) || (f < 7 && sq[ep + 9] == (PAWN | 8));
    }

    public long hash() {
        return hash;
    }

    public int side() {
        return side;
    }

    public int halfmove() {
        return halfmove;
    }

    public int pieceAt(int s) {
        return sq[s];
    }

    // ---------------------------------------------------------------- attacks

    public boolean isAttacked(int target, int by) {
        int tf = target & 7, tr = target >> 3;
        int pawn = PAWN | (by << 3);
        if (by == WHITE) {
            if (tr > 0) {
                if (tf > 0 && sq[target - 9] == pawn) return true;
                if (tf < 7 && sq[target - 7] == pawn) return true;
            }
        } else {
            if (tr < 7) {
                if (tf > 0 && sq[target + 7] == pawn) return true;
                if (tf < 7 && sq[target + 9] == pawn) return true;
            }
        }
        int knight = KNIGHT | (by << 3);
        for (int s : KNIGHT_T[target]) if (sq[s] == knight) return true;
        int kingCode = KING | (by << 3);
        for (int s : KING_T[target]) if (sq[s] == kingCode) return true;
        int rook = ROOK | (by << 3), queen = QUEEN | (by << 3), bishop = BISHOP | (by << 3);
        for (int d = 0; d < 4; d++) {
            for (int s : RAY[target][d]) {
                int p = sq[s];
                if (p == 0) continue;
                if (p == rook || p == queen) return true;
                break;
            }
        }
        for (int d = 4; d < 8; d++) {
            for (int s : RAY[target][d]) {
                int p = sq[s];
                if (p == 0) continue;
                if (p == bishop || p == queen) return true;
                break;
            }
        }
        return false;
    }

    public boolean inCheck() {
        return isAttacked(king[side], side ^ 1);
    }

    // ---------------------------------------------------------------- move generation

    /** Generates pseudo-legal moves into {@code out}; with {@code tacticalOnly} just captures and promotions. */
    public int generate(int[] out, boolean tacticalOnly) {
        int n = 0;
        int us = side;
        int them = us ^ 1;
        for (int from = 0; from < 64; from++) {
            int p = sq[from];
            if (p == 0 || (p >> 3) != us) continue;
            int type = p & 7;
            switch (type) {
                case PAWN -> n = pawnMoves(out, n, from, us, tacticalOnly);
                case KNIGHT -> {
                    for (int to : KNIGHT_T[from]) {
                        int t = sq[to];
                        if (t == 0) {
                            if (!tacticalOnly) out[n++] = from | to << 6;
                        } else if ((t >> 3) == them) out[n++] = from | to << 6;
                    }
                }
                case KING -> {
                    for (int to : KING_T[from]) {
                        int t = sq[to];
                        if (t == 0) {
                            if (!tacticalOnly) out[n++] = from | to << 6;
                        } else if ((t >> 3) == them) out[n++] = from | to << 6;
                    }
                    if (!tacticalOnly) n = castleMoves(out, n, from, us);
                }
                default -> {
                    int first = type == BISHOP ? 4 : 0;
                    int last = type == ROOK ? 4 : 8;
                    for (int d = first; d < last; d++) {
                        for (int to : RAY[from][d]) {
                            int t = sq[to];
                            if (t == 0) {
                                if (!tacticalOnly) out[n++] = from | to << 6;
                                continue;
                            }
                            if ((t >> 3) == them) out[n++] = from | to << 6;
                            break;
                        }
                    }
                }
            }
        }
        return n;
    }

    private int pawnMoves(int[] out, int n, int from, int us, boolean tacticalOnly) {
        int f = from & 7, r = from >> 3;
        int step = us == WHITE ? 8 : -8;
        int startRank = us == WHITE ? 1 : 6;
        int promoRank = us == WHITE ? 6 : 1; // the rank a pawn stands on just before promoting
        int one = from + step;
        if (sq[one] == 0) {
            if (r == promoRank) {
                for (int pr = QUEEN; pr >= KNIGHT; pr--) {
                    if (tacticalOnly && pr != QUEEN) continue;
                    out[n++] = from | one << 6 | pr << 12;
                }
            } else if (!tacticalOnly) {
                out[n++] = from | one << 6;
                if (r == startRank && sq[one + step] == 0) out[n++] = from | (one + step) << 6;
            }
        }
        for (int df = -1; df <= 1; df += 2) {
            int ff = f + df;
            if (ff < 0 || ff > 7) continue;
            int to = one + df;
            int t = sq[to];
            if (t != 0 && (t >> 3) != us) {
                if (r == promoRank) {
                    for (int pr = QUEEN; pr >= KNIGHT; pr--) {
                        if (tacticalOnly && pr != QUEEN) continue;
                        out[n++] = from | to << 6 | pr << 12;
                    }
                } else out[n++] = from | to << 6;
            } else if (t == 0 && to == ep) {
                out[n++] = from | to << 6;
            }
        }
        return n;
    }

    private int castleMoves(int[] out, int n, int from, int us) {
        int them = us ^ 1;
        if (us == WHITE) {
            if (from != 4) return n;
            if ((castling & WK) != 0 && sq[5] == 0 && sq[6] == 0 && sq[7] == ROOK
                    && !isAttacked(4, them) && !isAttacked(5, them)) out[n++] = 4 | 6 << 6;
            if ((castling & WQ) != 0 && sq[3] == 0 && sq[2] == 0 && sq[1] == 0 && sq[0] == ROOK
                    && !isAttacked(4, them) && !isAttacked(3, them)) out[n++] = 4 | 2 << 6;
        } else {
            if (from != 60) return n;
            int br = ROOK | 8;
            if ((castling & BK) != 0 && sq[61] == 0 && sq[62] == 0 && sq[63] == br
                    && !isAttacked(60, them) && !isAttacked(61, them)) out[n++] = 60 | 62 << 6;
            if ((castling & BQ) != 0 && sq[59] == 0 && sq[58] == 0 && sq[57] == 0 && sq[56] == br
                    && !isAttacked(60, them) && !isAttacked(59, them)) out[n++] = 60 | 58 << 6;
        }
        return n;
    }

    // ---------------------------------------------------------------- make / unmake

    public static int from(int m) {
        return m & 63;
    }

    public static int to(int m) {
        return (m >> 6) & 63;
    }

    public static int promo(int m) {
        return (m >> 12) & 7;
    }

    /** True when the move captures something (including en passant). */
    public boolean isCapture(int m) {
        int to = to(m);
        if (sq[to] != 0) return true;
        return to == ep && (sq[from(m)] & 7) == PAWN && (from(m) & 7) != (to & 7);
    }

    /** Plays a pseudo-legal move; returns false (and leaves the board unchanged) if it leaves our king in check. */
    public boolean make(int m) {
        int from = from(m), to = to(m), pr = promo(m);
        int piece = sq[from];
        int us = side;
        int type = piece & 7;

        uCastling[sp] = castling;
        uEp[sp] = ep;
        uHalf[sp] = halfmove;
        uHash[sp] = hash;
        uMove[sp] = m;

        long h = hash;
        h ^= Z_CASTLE[castling];
        if (epCapturable()) h ^= Z_EP[ep & 7];

        int captured = sq[to];
        boolean epCapture = type == PAWN && to == ep && (from & 7) != (to & 7) && captured == 0;
        if (epCapture) {
            int capSq = us == WHITE ? to - 8 : to + 8;
            captured = sq[capSq];
            sq[capSq] = 0;
            h ^= Z_PIECE[captured][capSq];
        } else if (captured != 0) {
            h ^= Z_PIECE[captured][to];
        }
        uCaptured[sp] = captured;
        uEpCapture[sp] = epCapture;

        sq[from] = 0;
        h ^= Z_PIECE[piece][from];
        int placed = pr != 0 ? (pr | (us << 3)) : piece;
        sq[to] = placed;
        h ^= Z_PIECE[placed][to];

        if (type == KING) {
            king[us] = to;
            if (to - from == 2) { // king side
                int rf = from + 3, rt = from + 1;
                int rook = sq[rf];
                sq[rf] = 0;
                sq[rt] = rook;
                h ^= Z_PIECE[rook][rf] ^ Z_PIECE[rook][rt];
            } else if (from - to == 2) { // queen side
                int rf = from - 4, rt = from - 1;
                int rook = sq[rf];
                sq[rf] = 0;
                sq[rt] = rook;
                h ^= Z_PIECE[rook][rf] ^ Z_PIECE[rook][rt];
            }
        }

        castling &= CASTLE_MASK[from] & CASTLE_MASK[to];
        ep = (type == PAWN && Math.abs(to - from) == 16) ? (from + to) / 2 : -1;
        halfmove = (type == PAWN || captured != 0) ? 0 : halfmove + 1;
        side = us ^ 1;

        h ^= Z_CASTLE[castling];
        h ^= Z_SIDE;
        hash = h;
        if (epCapturable()) hash ^= Z_EP[ep & 7];
        sp++;

        if (isAttacked(king[us], side)) {
            unmake();
            return false;
        }
        return true;
    }

    public void unmake() {
        sp--;
        int m = uMove[sp];
        int from = from(m), to = to(m), pr = promo(m);
        int us = side ^ 1;
        int placed = sq[to];
        int piece = pr != 0 ? (PAWN | (us << 3)) : placed;
        int captured = uCaptured[sp];

        sq[from] = piece;
        sq[to] = 0;
        if (uEpCapture[sp]) {
            sq[us == WHITE ? to - 8 : to + 8] = captured;
        } else {
            sq[to] = captured;
        }
        if ((piece & 7) == KING) {
            king[us] = from;
            if (to - from == 2) {
                sq[from + 3] = sq[from + 1];
                sq[from + 1] = 0;
            } else if (from - to == 2) {
                sq[from - 4] = sq[from - 1];
                sq[from - 1] = 0;
            }
        }
        castling = uCastling[sp];
        ep = uEp[sp];
        halfmove = uHalf[sp];
        hash = uHash[sp];
        side = us;
    }

    /** Passes the turn (null move). Must be undone with {@link #unmakeNull()}. */
    public void makeNull() {
        uEp[sp] = ep;
        uHash[sp] = hash;
        uHalf[sp] = halfmove;
        uMove[sp] = 0;
        uEpCapture[sp] = false;
        if (epCapturable()) hash ^= Z_EP[ep & 7];
        ep = -1;
        side ^= 1;
        hash ^= Z_SIDE;
        halfmove++;
        sp++;
    }

    public void unmakeNull() {
        sp--;
        ep = uEp[sp];
        hash = uHash[sp];
        halfmove = uHalf[sp];
        side ^= 1;
    }

    // ---------------------------------------------------------------- conversion and testing helpers

    public Move toMove(int m) {
        int pr = promo(m);
        PieceType promo = pr == 0 ? null : PieceType.values()[pr - 1];
        return new Move(from(m), to(m), promo);
    }

    /** Finds the packed move for a UCI string among the legal moves, or -1. */
    public int parseUci(String uci) {
        int[] buf = new int[256];
        int n = generate(buf, false);
        Move want = Move.fromUci(uci);
        for (int i = 0; i < n; i++) {
            int m = buf[i];
            if (from(m) == want.from() && to(m) == want.to()
                    && (promo(m) == 0 ? want.promotion() == null
                    : want.promotion() != null && want.promotion().ordinal() + 1 == promo(m))) {
                if (make(m)) {
                    unmake();
                    return m;
                }
            }
        }
        return -1;
    }

    public long perft(int depth) {
        if (depth == 0) return 1;
        int[] buf = new int[256];
        int n = generate(buf, false);
        long total = 0;
        for (int i = 0; i < n; i++) {
            if (!make(buf[i])) continue;
            total += depth == 1 ? 1 : perft(depth - 1);
            unmake();
        }
        return total;
    }

    // ---------------------------------------------------------------- accessors for the evaluator

    int[] squares() {
        return sq;
    }

    int[][] rays(int s) {
        return RAY[s];
    }

    int[] knightTargets(int s) {
        return KNIGHT_T[s];
    }
}
