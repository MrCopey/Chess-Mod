package com.yourname.chess.engine;

/** Square helpers. Squares are 0..63, index = rank * 8 + file, so a1 = 0, h1 = 7, a8 = 56, h8 = 63. */
public final class Squares {
    private Squares() {}

    public static int file(int sq) {
        return sq & 7;
    }

    public static int rank(int sq) {
        return sq >> 3;
    }

    public static int of(int file, int rank) {
        return rank * 8 + file;
    }

    public static boolean onBoard(int file, int rank) {
        return file >= 0 && file < 8 && rank >= 0 && rank < 8;
    }

    /** True for dark squares (a1 is dark). */
    public static boolean isDark(int sq) {
        return ((file(sq) + rank(sq)) & 1) == 0;
    }

    public static String name(int sq) {
        return "" + (char) ('a' + file(sq)) + (char) ('1' + rank(sq));
    }

    public static int parse(String s) {
        if (s == null || s.length() != 2) throw new IllegalArgumentException("Bad square: " + s);
        int f = s.charAt(0) - 'a';
        int r = s.charAt(1) - '1';
        if (!onBoard(f, r)) throw new IllegalArgumentException("Bad square: " + s);
        return of(f, r);
    }
}
