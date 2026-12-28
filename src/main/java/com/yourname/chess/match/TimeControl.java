package com.yourname.chess.match;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * A time control: how much time each side starts with and how much is added after every move
 * ("5+3" = five minutes, three seconds per move). {@link #UNLIMITED} means no clock at all.
 * Pure Java, no Minecraft types.
 *
 * <p>The list of choices offered to players is {@link #PRESETS}: change it there and the menus and the
 * command suggestions follow.
 */
public record TimeControl(long initialMs, long incrementMs) {

    public static final TimeControl UNLIMITED = new TimeControl(0, 0);

    /** Everything players can pick. Unlimited comes last (and is the default). */
    public static final List<TimeControl> PRESETS = List.of(
            of(1, 0), of(3, 0), of(3, 2), of(5, 0), of(5, 3), of(10, 0), of(10, 5), UNLIMITED);

    public static TimeControl of(int minutes, int incrementSeconds) {
        return new TimeControl(minutes * 60_000L, incrementSeconds * 1000L);
    }

    public boolean isUnlimited() {
        return initialMs <= 0;
    }

    /** "5+3", or "Unlimited". */
    public String label() {
        if (isUnlimited()) return "Unlimited";
        long minutes = initialMs / 60_000;
        long seconds = (initialMs % 60_000) / 1000;
        String start = seconds == 0 ? Long.toString(minutes) : minutes + ":" + two(seconds);
        return start + "+" + (incrementMs / 1000);
    }

    /** Roughly what a player would call it: Bullet, Blitz or Rapid (by the usual 20-move estimate). */
    public String category() {
        if (isUnlimited()) return "Unlimited";
        long estimateSeconds = initialMs / 1000 + 40 * (incrementMs / 1000);
        if (estimateSeconds < 180) return "Bullet";
        if (estimateSeconds < 480) return "Blitz";
        return "Rapid";
    }

    /** The PGN TimeControl tag value: "300+3" (seconds), or "-" when there is no clock. */
    public String pgnTag() {
        return isUnlimited() ? "-" : (initialMs / 1000) + "+" + (incrementMs / 1000);
    }

    /**
     * Reads "5+3", "5" (no increment), "3+2", "unlimited" or "none". Minutes may not be zero and are at most 180;
     * the increment is at most 60 seconds. Any such time is accepted, not only the presets.
     */
    public static Optional<TimeControl> parse(String text) {
        if (text == null) return Optional.empty();
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.equals("unlimited") || t.equals("none") || t.equals("off") || t.equals("-")) {
            return Optional.of(UNLIMITED);
        }
        String[] parts = t.split("\\+", -1);
        if (parts.length > 2) return Optional.empty();
        try {
            int minutes = Integer.parseInt(parts[0]);
            int inc = parts.length == 2 ? Integer.parseInt(parts[1]) : 0;
            if (minutes < 1 || minutes > 180 || inc < 0 || inc > 60) return Optional.empty();
            return Optional.of(of(minutes, inc));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * How a clock reads: "4:32" normally, and "0:07.3" (tenths) under 20 seconds. Time is rounded up, so a clock
     * never shows 0:00 while the player still has a moment left. Hours show as "1:05:00".
     */
    public static String format(long ms) {
        if (ms <= 0) return "0:00.0";
        if (ms < URGENT_MS) {
            long tenths = (ms + 99) / 100;
            return "0:" + two(tenths / 10) + "." + (tenths % 10);
        }
        long total = (ms + 999) / 1000;
        long h = total / 3600;
        long m = (total % 3600) / 60;
        long s = total % 60;
        return h > 0 ? h + ":" + two(m) + ":" + two(s) : m + ":" + two(s);
    }

    /** Under this many milliseconds a clock is shown in red with tenths. */
    public static final long URGENT_MS = 20_000;

    private static String two(long v) {
        return v < 10 ? "0" + v : Long.toString(v);
    }
}
