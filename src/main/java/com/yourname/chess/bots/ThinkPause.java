package com.yourname.chess.bots;

import java.util.Map;
import java.util.Random;

/**
 * A bot's habit of waiting before it moves (Grandma, The Tryhard, The Intern, The AFK). Pure Java, no clock of its own.
 * <p>
 * A pause is only <b>waiting</b>: it never changes how long or how deeply the bot calculates (that is the 5-second
 * limit and {@code BotLevel}). The match manager adds the pause to the delay before the finished move is played.
 * The bot's own clock keeps running meanwhile, so an ordinary pause is always cut short to leave
 * {@link #SAFETY_MS} on the clock. Only an AFK-style pause ({@code untilClockLeft*} set) may run the clock out
 * on purpose, and only when the match really has a clock.
 *
 * @param chance          chance (0..1) that a given move is preceded by a pause
 * @param minMs           shortest ordinary pause
 * @param maxMs           longest ordinary pause
 * @param untilLeftMinMs  AFK style: wait until this much is left on the bot's clock (lowest value), or -1 for off
 * @param untilLeftMaxMs  AFK style: highest value of the same range
 * @param missChance      AFK style: chance that, instead, the bot never moves and lets its clock fall (clock only)
 */
public record ThinkPause(double chance, long minMs, long maxMs, long untilLeftMinMs, long untilLeftMaxMs,
                         double missChance) {

    /** An ordinary pause always leaves at least this much on the clock. */
    public static final long SAFETY_MS = 1500;
    /** Marker for "never moves": longer than any clock. */
    public static final long NEVER = Long.MAX_VALUE / 4;

    public static final ThinkPause NONE = new ThinkPause(0, 0, 0, -1, -1, 0);

    public boolean none() {
        return chance <= 0;
    }

    public boolean afkStyle() {
        return untilLeftMinMs >= 0;
    }

    /** Reads the optional {@code "pause"} object of a profile ({@code chance}, {@code minSeconds}, ...). */
    public static ThinkPause parse(Map<String, Object> o) {
        if (o == null || o.isEmpty()) return NONE;
        double chance = clamp01(MiniJson.num(o, "chance", 0));
        long min = ms(MiniJson.num(o, "minSeconds", 0));
        long max = Math.max(min, ms(MiniJson.num(o, "maxSeconds", min / 1000.0)));
        boolean afk = o.containsKey("untilClockLeftMinSeconds") || o.containsKey("untilClockLeftMaxSeconds");
        long lo = -1, hi = -1;
        if (afk) {
            lo = ms(MiniJson.num(o, "untilClockLeftMinSeconds", 2));
            hi = Math.max(lo, ms(MiniJson.num(o, "untilClockLeftMaxSeconds", lo / 1000.0)));
        }
        return new ThinkPause(chance, min, max, lo, hi, clamp01(MiniJson.num(o, "missChance", 0)));
    }

    /**
     * How long to wait before playing the move.
     *
     * @param clockLeftMs time left on the bot's own clock, or a negative number when the match has no clock
     * @return milliseconds to wait: 0 for no pause; {@link #NEVER} when the bot goes AFK for good (clock only)
     */
    public long decide(Random random, long clockLeftMs) {
        if (none() || random.nextDouble() >= chance) return 0;
        boolean clock = clockLeftMs >= 0;
        if (afkStyle() && clock) {
            if (random.nextDouble() < missChance) return NEVER;
            long target = untilLeftMinMs + (long) (random.nextDouble() * (untilLeftMaxMs - untilLeftMinMs));
            return Math.max(0, clockLeftMs - target); // comes back when about `target` is left
        }
        long wait = minMs + (long) (random.nextDouble() * (maxMs - minMs));
        if (clock) wait = Math.min(wait, Math.max(0, clockLeftMs - SAFETY_MS));
        return wait;
    }

    private static long ms(double seconds) {
        return Math.round(Math.max(0, seconds) * 1000);
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }
}
