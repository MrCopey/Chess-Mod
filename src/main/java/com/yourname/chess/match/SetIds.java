package com.yourname.chess.match;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Pure helpers for Chess Sets (no Minecraft types, so they are tested with the engine). A set lives in a folder
 * called {@code chess_1}, {@code chess_2}, {@code chess_3} and so on.
 */
public final class SetIds {
    private SetIds() {}

    /** The set every board uses unless told otherwise: the original 3D pieces. */
    public static final String DEFAULT = "chess_1";

    /** True for {@code chess_<number>} with a number from 1 to 9999 and no leading zero. */
    public static boolean valid(String id) {
        if (id == null || !id.startsWith("chess_")) return false;
        String n = id.substring(6);
        if (n.isEmpty() || n.length() > 4 || n.charAt(0) == '0') return false;
        for (int i = 0; i < n.length(); i++) {
            if (n.charAt(i) < '0' || n.charAt(i) > '9') return false;
        }
        return true;
    }

    /** The number of a valid id ({@code chess_7} gives 7). */
    public static int number(String id) {
        return Integer.parseInt(id.substring(6));
    }

    /** chess_2 before chess_10. */
    public static final Comparator<String> ORDER = Comparator.comparingInt(SetIds::number);

    /** The id for a brand new set: one more than the highest existing number. Ignores invalid names. */
    public static String next(Collection<String> existing) {
        int max = 0;
        for (String id : existing) {
            if (valid(id)) max = Math.max(max, number(id));
        }
        return "chess_" + (max + 1);
    }

    /** Splits a description into lines of at most {@code width} characters, breaking at spaces. */
    public static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        if (text == null) return lines;
        StringBuilder cur = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            if (word.isEmpty()) continue;
            if (cur.length() > 0 && cur.length() + 1 + word.length() > width) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(word);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }
}
