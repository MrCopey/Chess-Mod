package com.yourname.chess.mc.board;

/**
 * Pure board geometry (no Minecraft types, so it is unit-tested here).
 *
 * <p>Everything is in offsets from the footprint's minimum corner. The footprint is M x M blocks where
 * M = 8 x squareSize + 2 x border. In the un-rotated frame white is on the south edge (large z), files run
 * west to east (x) and ranks run south to north. {@code quarter} is the number of clockwise quarter turns
 * (0 none, 1 clockwise 90, 2 clockwise 180, 3 counter-clockwise 90), the same convention as Minecraft's
 * structure rotation, so pieces and board always turn together.
 */
public final class Geometry {
    private Geometry() {}

    public static int footprint(int squareSize, int border) {
        return 8 * squareSize + 2 * border;
    }

    /** Rotates an un-rotated frame position into the board's real orientation. */
    public static int[] rotate(int quarter, int m, int x, int z) {
        return switch (quarter & 3) {
            case 0 -> new int[]{x, z};
            case 1 -> new int[]{m - 1 - z, x};
            case 2 -> new int[]{m - 1 - x, m - 1 - z};
            default -> new int[]{z, m - 1 - x};
        };
    }

    /** The inverse of {@link #rotate}. */
    public static int[] unrotate(int quarter, int m, int x, int z) {
        return switch (quarter & 3) {
            case 0 -> new int[]{x, z};
            case 1 -> new int[]{z, m - 1 - x};
            case 2 -> new int[]{m - 1 - x, m - 1 - z};
            default -> new int[]{m - 1 - z, x};
        };
    }

    /** Offset (dx, dz) of a square's minimum corner. Squares are 0..63 with a1 = 0, h8 = 63. */
    public static int[] squareMin(int quarter, int squareSize, int border, int sq) {
        int m = footprint(squareSize, border);
        int file = sq & 7;
        int rank = sq >> 3;
        int lx0 = border + file * squareSize;
        int lz0 = border + (7 - rank) * squareSize;
        int[] a = rotate(quarter, m, lx0, lz0);
        int[] b = rotate(quarter, m, lx0 + squareSize - 1, lz0 + squareSize - 1);
        return new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1])};
    }

    /** Which square a block offset belongs to, or -1 for the border and anything outside the squares. */
    public static int squareAt(int quarter, int squareSize, int border, int dx, int dz) {
        int m = footprint(squareSize, border);
        if (dx < 0 || dz < 0 || dx >= m || dz >= m) return -1;
        int[] local = unrotate(quarter, m, dx, dz);
        int lx = local[0] - border;
        int lz = local[1] - border;
        int span = 8 * squareSize;
        if (lx < 0 || lz < 0 || lx >= span || lz >= span) return -1;
        int file = lx / squareSize;
        int row = lz / squareSize;
        return (7 - row) * 8 + file;
    }
}
