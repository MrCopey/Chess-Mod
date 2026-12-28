package com.yourname.chess.bots;

/** What one bot remembers during one game (reset for a rematch). Kept apart from the engine and the profile. */
public final class BotMemory {
    /** Moves seen so far by either side. */
    public int movesSeen;
    /** Value of {@link #movesSeen} when the bot last spoke about a move; -1000 = never. */
    public int lastSpokeAt = -1000;
    public boolean introduced;
    /** Lowest evaluation (centipawns, bot's view) seen this game. */
    public int worstEval;
    public boolean comebackFired;
    public int lastWinningAt = -1000;
    public int lastLosingAt = -1000;
    public int lastNearMateAt = -1000;
    /** Set while the stalemate sequence runs: the bot says nothing at all. */
    public boolean muted;
    /** Wall-clock time (ms) of the last line spoken, for the idle chatter. */
    public long lastSpokeMillis;
    /** Wall-clock time (ms) at which the next unprompted line is due; 0 = not scheduled. */
    public long nextIdleMillis;

    /** Speedrun mode (Dream) is on: the bot is losing. */
    public boolean speedrun;
    /** Wall-clock time (ms) when speedrun began. */
    public long speedrunStartMs;
    /** Bot moves made while speedrun has been on (the delay before its moves shrinks with this). */
    public int speedrunMoves;

    public void reset() {
        speedrun = false;
        speedrunStartMs = 0;
        speedrunMoves = 0;
        movesSeen = 0;
        lastSpokeAt = -1000;
        introduced = false;
        worstEval = 0;
        comebackFired = false;
        lastWinningAt = -1000;
        lastLosingAt = -1000;
        lastNearMateAt = -1000;
        muted = false;
        nextIdleMillis = 0;
    }
}
