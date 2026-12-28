package com.yourname.chess.match;

/**
 * Converts a countdown measured in server ticks into a wall-clock time that survives a restart, and back.
 * (Server ticks start from zero every launch, so they cannot be saved as they are.) Pure logic.
 */
public final class Deadlines {
    private Deadlines() {}

    public static final long MILLIS_PER_TICK = 50;

    /** Wall-clock time at which a countdown with {@code ticksLeft} ticks remaining will end. */
    public static long toEpochMillis(long nowMillis, long ticksLeft) {
        return nowMillis + Math.max(0, ticksLeft) * MILLIS_PER_TICK;
    }

    /**
     * Ticks remaining for a saved deadline. Never less than {@code minTicks}, so that players who log in
     * after a restart still get to read the warning before a board that expired meanwhile disappears.
     */
    public static long ticksLeft(long nowMillis, long deadlineEpochMillis, long minTicks) {
        long left = (deadlineEpochMillis - nowMillis) / MILLIS_PER_TICK;
        return Math.max(minTicks, left);
    }
}
