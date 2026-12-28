package com.yourname.chess.engine.bot;

/**
 * Strength settings for a bot, derived from a target Elo.
 *
 * <p>Strength is set by a <b>node budget</b>, not by wall-clock time, so a bot plays the same on a slow or a
 * fast server. <b>The Elo labels are estimates, not measurements:</b> they have not been calibrated against
 * rated opponents or Stockfish, so treat them as a rough ladder (a higher level reliably beats a lower one).
 * Weaker levels see less deeply, add noise to
 * their evaluation, and sometimes pick a clearly inferior move on purpose, which is how a bot can drop a
 * piece the way a club player does.
 *
 * @param elo            the label
 * @param depth          maximum search depth in plies
 * @param quiescence     whether captures are searched out at the horizon (avoids simple blunders)
 * @param noiseCp        standard deviation of random noise added to each root move's score, in centipawns
 * @param blunderChance  chance that the bot deliberately plays a move that is not its best
 * @param blunderMarginCp how much worse than the best a deliberate mistake may be, in centipawns
 * @param timeMs         safety cap on thinking time (the node budget normally ends the search first)
 * @param maxNodes       search budget in nodes
 */
public record BotLevel(int elo, int depth, boolean quiescence, double noiseCp, double blunderChance,
                       int blunderMarginCp, int timeMs, long maxNodes) {

    public static final int MIN_ELO = 400;
    public static final int MAX_ELO = 2800;

    /** Elo anchors: {elo, depth, quiescence(0/1), noise, blunderChance*1000, blunderMargin, timeMs, nodes}. */
    private static final int[][] ANCHORS = {
            {400, 1, 0, 130, 300, 900, 1500, 1500},
            {800, 2, 1, 70, 150, 500, 1500, 5000},
            {1200, 3, 1, 40, 80, 300, 2000, 20000},
            {1600, 5, 1, 20, 30, 200, 3000, 60000},
            {2000, 8, 1, 8, 10, 120, 4000, 200000},
            {2400, 14, 1, 2, 0, 0, 6000, 800000},
            {2800, 30, 1, 0, 0, 0, 9000, 3000000},
    };

    public static BotLevel forElo(int requested) {
        int elo = Math.max(MIN_ELO, Math.min(MAX_ELO, requested));
        int hi = 0;
        while (hi < ANCHORS.length - 1 && ANCHORS[hi][0] < elo) hi++;
        int lo = Math.max(0, hi - 1);
        int[] a = ANCHORS[lo];
        int[] b = ANCHORS[hi];
        double t = a[0] == b[0] ? 0 : (double) (elo - a[0]) / (b[0] - a[0]);
        // Depth and quiescence snap to the lower anchor until the upper one is reached.
        int depth = t >= 1.0 ? b[1] : a[1];
        boolean qs = (t >= 1.0 ? b[2] : a[2]) == 1;
        double noise = lerp(a[3], b[3], t);
        double blunder = lerp(a[4], b[4], t) / 1000.0;
        int margin = (int) Math.round(lerp(a[5], b[5], t));
        int time = (int) Math.round(lerp(a[6], b[6], t));
        // Nodes grow geometrically between anchors (each Elo step is worth a constant factor of search effort).
        long nodes = Math.round(Math.exp(lerp(Math.log(a[7]), Math.log(b[7]), t)));
        return new BotLevel(elo, depth, qs, noise, blunder, margin, time, nodes);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    public static int clamp(int elo) {
        return Math.max(MIN_ELO, Math.min(MAX_ELO, elo));
    }
}
