package com.yourname.chess.bots;

/**
 * Dream's "Speedrun mode". Pure Java. While the bot is losing a timer is shown, its moves are played faster and its
 * commentary gets more frantic. Speedrun changes only <b>when</b> a finished move is shown (the 1 second watchable
 * delay shrinks, move after move); it never shortens or lengthens the search (rule 9) and never touches the chess.
 */
public final class Speedrun {
    private Speedrun() {}

    /** Speedrun starts when the bot's evaluation (centipawns, bot's view) falls to this or lower. */
    public static final int START_CP = -300;
    /** ... and stops once it has climbed back above this (a gap, so it does not flicker on and off). */
    public static final int END_CP = -100;

    /** Delay in ticks before showing the bot's move, by how many speedrun moves it has made so far. */
    private static final int[] DELAYS = {12, 8, 5, 3, 1};

    /** Whether speedrun is on after seeing this evaluation. */
    public static boolean active(boolean wasActive, int botEvalCp) {
        return wasActive ? botEvalCp < END_CP : botEvalCp <= START_CP;
    }

    /** The show-off delay for the next bot move: never longer than {@code normalTicks}, shorter every move. */
    public static int delayTicks(int normalTicks, int speedrunMovesSoFar) {
        if (normalTicks <= 0) return normalTicks;
        return Math.min(normalTicks, DELAYS[Math.max(0, Math.min(speedrunMovesSoFar, DELAYS.length - 1))]);
    }

    /** {@code m:ss} for the timer. */
    public static String timer(long elapsedMs) {
        long s = Math.max(0, elapsedMs / 1000);
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }
}
