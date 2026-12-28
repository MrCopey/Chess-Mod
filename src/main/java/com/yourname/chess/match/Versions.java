package com.yourname.chess.match;

/** Compares version numbers such as {@code 1.2.0} or {@code v1.10}. Pure Java, so it can be tested without Minecraft. */
public final class Versions {
    private Versions() {}

    /** True only if {@code latest} is a readable version that is higher than {@code current}. */
    public static boolean isNewer(String latest, String current) {
        int[] a = parse(latest);
        int[] b = parse(current);
        if (a == null || b == null) return false;
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? a[i] : 0;
            int y = i < b.length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    /** The numbers of a version, ignoring a leading "v" and anything from "-" or "+" on; null if unreadable. */
    private static int[] parse(String version) {
        if (version == null) return null;
        String v = version.trim();
        if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
        v = v.split("[-+]", 2)[0];
        if (!v.matches("\\d{1,9}(\\.\\d{1,9})*")) return null;
        String[] parts = v.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) out[i] = Integer.parseInt(parts[i]);
        return out;
    }
}
