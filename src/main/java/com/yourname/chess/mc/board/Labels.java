package com.yourname.chess.mc.board;

import java.util.ArrayList;
import java.util.List;

/**
 * Where the A-H / 1-8 coordinate labels go. They are no longer built out of blocks: each player gets small
 * text displays (see {@link ViewerLabels}) that only they can see, lying flat on the border of their own
 * side of the board. The file letter is centred on its file along the near edge, and the rank number is
 * centred on its rank along the left-hand edge (as on a printed board).
 *
 * <p>This class is pure geometry (no Minecraft types, so it is unit-tested here). It works in the board's
 * un-rotated footprint frame with continuous coordinates, where block (i, j) covers [i, i+1] x [j, j+1].
 * White sits on the south edge (large z); black's view is white's view turned half a turn.
 */
public final class Labels {
    private Labels() {}

    /** Border width of new boards: room for a label strip beside the squares. */
    public static final int MIN_BORDER = 6;

    /** How tall a letter is, in blocks. */
    public static final double LETTER_HEIGHT = 1.5;

    /** One label: its text and where its anchor (bottom centre of the text) goes, un-rotated frame. */
    public record Spot(String text, double x, double z) {}

    private static final String FILES = "ABCDEFGH";

    /**
     * The labels one player sees. {@code black} false = white's view (letters along the south edge, numbers
     * along the west edge); true = black's view (the same, turned 180 degrees: north and east edges).
     * Empty if the border is too thin for text.
     */
    public static List<Spot> spots(int squareSize, int border, boolean black) {
        List<Spot> out = new ArrayList<>();
        if (border < 3 || squareSize < 3) return out;
        int span = 8 * squareSize;
        int m = 2 * border + span;

        // Flat text grows from its anchor towards the top of the text, which points away from the reader
        // (north for white). The anchor is therefore half a letter nearer to the reader than the centre.
        double lift = LETTER_HEIGHT / 2.0;

        double stripNear = border + span + border / 2.0;     // middle of the south border strip
        double stripLeft = border / 2.0;                 // middle of the west border strip

        // Black's view is white's view turned half a turn, so each POSITION is mirrored. The TEXT must follow
        // the mirrored position, otherwise "A" would sit over the h-file: slot f then shows file 7 - f, and
        // slot k shows rank 8 - k. (From black's side the left-most file is h and the nearest rank is 8.)
        for (int f = 0; f < 8; f++) {
            double x = border + f * squareSize + squareSize / 2.0; // centre of the file slot
            int file = black ? 7 - f : f;
            out.add(place(String.valueOf(FILES.charAt(file)), x, stripNear + lift, m, black));
        }
        for (int k = 0; k < 8; k++) {
            double z = border + (7 - k) * squareSize + squareSize / 2.0; // centre of the rank slot
            int rank = black ? 8 - k : k + 1;
            out.add(place(String.valueOf(rank), stripLeft, z + lift, m, black));
        }
        return out;
    }

    private static Spot place(String text, double x, double z, int m, boolean black) {
        return black ? new Spot(text, m - x, m - z) : new Spot(text, x, z);
    }

    /** Rotates a continuous un-rotated-frame point to the board's real orientation (same turn as {@link Geometry#rotate}). */
    public static double[] rotate(int quarter, int m, double x, double z) {
        return switch (quarter & 3) {
            case 0 -> new double[]{x, z};
            case 1 -> new double[]{m - z, x};
            case 2 -> new double[]{m - x, m - z};
            default -> new double[]{z, m - x};
        };
    }

    /**
     * Yaw (degrees, Minecraft convention: 0 south, 90 west) a flat text must have so it reads upright from the
     * given player's side once the board has been turned by {@code quarter} clockwise quarter turns.
     */
    public static float yaw(int quarter, boolean black) {
        return ((quarter & 3) * 90f + (black ? 180f : 0f)) % 360f;
    }
}
