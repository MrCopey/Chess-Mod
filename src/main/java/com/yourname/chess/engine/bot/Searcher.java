package com.yourname.chess.engine.bot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * The bot's search: iterative deepening with principal-variation search, a transposition table, null-move
 * pruning, late-move reductions, killer and history move ordering, futility pruning and a quiescence search.
 * Strength is limited by a node budget (not wall-clock time), so a bot plays at the same level on a slow
 * or a fast server; {@link BotLevel} also adds noise and deliberate mistakes for the weaker levels.
 */
final class Searcher {
    static final int INF = 1_000_000;
    static final int MATE = 100_000;
    static final long NO_DEADLINE = Long.MAX_VALUE;
    private static final int MAX_PLY = 96;

    private static final class Abort extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Abort() {
            super(null, null, false, false);
        }
    }

    private final FastBoard b;
    private final BotLevel level;
    private final Random random;
    private final long maxNodes;
    /** Absolute {@link System#nanoTime()} after which the search aborts; {@link #NO_DEADLINE} = none. */
    private volatile long deadline;
    /** Set from another thread to end the search at once (it aborts at the next node check). */
    private volatile boolean stopped;
    private final boolean useQuiescence;

    long nodes;
    /** Optional bonus (centipawns) per packed root move, used only when picking among near-equal moves. */
    java.util.function.IntUnaryOperator rootBonus;

    // Transposition table: key check + packed data.
    private final long[] ttKey;
    private final long[] ttData;
    private final int ttMask;

    private final int[][] moveBuf = new int[MAX_PLY + 4][256];
    private final int[][] scoreBuf = new int[MAX_PLY + 4][256];
    private final int[][] killers = new int[MAX_PLY + 4][2];
    private final int[][] history = new int[2][64 * 64];
    private final long[] path = new long[MAX_PLY + 8];
    private final Set<Long> prior;

    Searcher(FastBoard board, BotLevel level, Random random, double timeScale, long[] priorHashes) {
        this.b = board;
        this.level = level;
        this.random = random;
        this.maxNodes = Math.max(200, level.maxNodes());
        this.deadline = System.nanoTime() + (long) (level.timeMs() * timeScale * 1_000_000L);
        this.useQuiescence = level.quiescence();
        int bits = level.maxNodes() > 200_000 ? 19 : 17;
        this.ttKey = new long[1 << bits];
        this.ttData = new long[1 << bits];
        this.ttMask = (1 << bits) - 1;
        this.prior = new HashSet<>();
        if (priorHashes != null) for (long h : priorHashes) prior.add(h);
    }

    FastBoard board() {
        return b;
    }

    // ---------------------------------------------------------------- time control

    /** Ends the search at its next node check, from any thread. The search then returns its best finished result. */
    void stop() {
        stopped = true;
    }

    /** Replaces the time limit: the search aborts {@code ms} milliseconds from now. Safe to call from any thread. */
    void limitFromNow(long ms) {
        deadline = System.nanoTime() + Math.max(0, ms) * 1_000_000L;
    }

    /** Removes the time limit (only the node budget and the depth limit still apply). */
    void noTimeLimit() {
        deadline = NO_DEADLINE;
    }

    private boolean outOfTime() {
        long d = deadline;
        return stopped || (d != NO_DEADLINE && System.nanoTime() - d > 0);
    }

    // ---------------------------------------------------------------- root

    /** Returns the chosen move (packed), or -1 if there is no legal move. */
    int choose() {
        int[] legal = new int[256];
        int n = rootLegal(legal);
        if (n == 0) return -1;
        if (n == 1) return legal[0];

        int[] scores = new int[n];
        orderRoot(legal, scores, n, 0);
        int[] bestSoFar = legal.clone();
        int[] bestScores = null;
        boolean needScores = level.noiseCp() > 0 || level.blunderChance() > 0;
        int window = (int) Math.max(60, Math.max(level.noiseCp() * 4,
                level.blunderChance() > 0 ? level.blunderMarginCp() : 0));

        path[0] = b.hash();
        for (int depth = 1; depth <= level.depth(); depth++) {
            try {
                int[] iter = new int[n];
                int best = -INF;
                for (int i = 0; i < n; i++) {
                    b.make(legal[i]);
                    path[1] = b.hash();
                    int s;
                    if (i == 0) {
                        s = -search(depth - 1, -INF, INF, 1, true);
                    } else if (needScores) {
                        int lower = Math.max(-INF, best - window);
                        s = -search(depth - 1, -INF, -lower, 1, true);
                    } else {
                        s = -search(depth - 1, -best - 1, -best, 1, true);
                        if (s > best) s = -search(depth - 1, -INF, -best, 1, true);
                    }
                    b.unmake();
                    iter[i] = s;
                    if (s > best) best = s;
                }
                bestSoFar = legal.clone();
                bestScores = iter.clone();
                // Next iteration starts with the best move so far.
                System.arraycopy(iter, 0, scores, 0, n);
                orderRoot(legal, scores, n, 0);
                if (best >= MATE - 100) break;
            } catch (Abort a) {
                break;
            }
            if (nodes >= maxNodes) break;
        }
        if (bestScores == null) return legal[0];
        return select(bestSoFar, bestScores, n);
    }

    /** Result of {@link #analyse}: legal root moves (best first) with their scores. */
    record Root(int[] moves, int[] scores, int n) {}

    /**
     * Searches the root with no noise and no deliberate mistakes and returns every legal move with a score.
     * Scores within {@code window} of the best are exact; worse moves are reported as "at most best - window".
     */
    Root analyse(int window) {
        int[] legal = new int[256];
        int n = rootLegal(legal);
        if (n == 0) return new Root(legal, new int[0], 0);
        int[] scores = new int[n];
        orderRoot(legal, scores, n, 0);
        int[] outMoves = legal.clone();
        int[] outScores = new int[n];
        if (n == 1) return new Root(outMoves, outScores, 1);
        path[0] = b.hash();
        for (int depth = 1; depth <= Math.max(1, level.depth()); depth++) {
            try {
                int[] iter = new int[n];
                int best = -INF;
                for (int i = 0; i < n; i++) {
                    b.make(legal[i]);
                    path[1] = b.hash();
                    int s;
                    if (i == 0) {
                        s = -search(depth - 1, -INF, INF, 1, true);
                    } else {
                        int lower = Math.max(-INF, best - window);
                        s = -search(depth - 1, -INF, -lower, 1, true);
                    }
                    b.unmake();
                    iter[i] = s;
                    if (s > best) best = s;
                }
                outMoves = legal.clone();
                outScores = iter.clone();
                System.arraycopy(iter, 0, scores, 0, n);
                orderRoot(legal, scores, n, 0);
                if (best >= MATE - 100) break;
            } catch (Abort a) {
                break;
            }
            if (nodes >= maxNodes) break;
        }
        // Sort best first.
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        final int[] sc = outScores;
        java.util.Arrays.sort(idx, (x, y) -> Integer.compare(sc[y], sc[x]));
        int[] m2 = new int[n], s2 = new int[n];
        for (int i = 0; i < n; i++) {
            m2[i] = outMoves[idx[i]];
            s2[i] = outScores[idx[i]];
        }
        return new Root(m2, s2, n);
    }

    private int rootLegal(int[] out) {
        int[] buf = new int[256];
        int total = b.generate(buf, false);
        int n = 0;
        for (int i = 0; i < total; i++) {
            if (b.make(buf[i])) {
                b.unmake();
                out[n++] = buf[i];
            }
        }
        return n;
    }

    /** Sorts moves by score descending (captures first when nothing is known yet). */
    private void orderRoot(int[] moves, int[] scores, int n, int unused) {
        Integer[] idx = new Integer[n];
        int[] key = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = i;
            key[i] = scores[i] != 0 ? scores[i] : captureScore(moves[i]);
        }
        java.util.Arrays.sort(idx, (x, y) -> Integer.compare(key[y], key[x]));
        int[] m2 = new int[n], s2 = new int[n];
        for (int i = 0; i < n; i++) {
            m2[i] = moves[idx[i]];
            s2[i] = scores[idx[i]];
        }
        System.arraycopy(m2, 0, moves, 0, n);
        System.arraycopy(s2, 0, scores, 0, n);
    }

    /** Applies noise and deliberate mistakes on top of the searched scores. */
    private int select(int[] moves, int[] scores, int n) {
        int best = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) best = Math.max(best, scores[i]);
        if (best >= MATE - 100) {
            for (int i = 0; i < n; i++) if (scores[i] == best) return moves[i];
        }
        if (level.blunderChance() > 0 && random.nextDouble() < level.blunderChance()) {
            List<Integer> candidates = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if (scores[i] > -MATE + 1000 && scores[i] >= best - level.blunderMarginCp()) candidates.add(moves[i]);
            }
            if (!candidates.isEmpty()) return candidates.get(random.nextInt(candidates.size()));
        }
        int pick = moves[0];
        double pickScore = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double s = scores[i] + (rootBonus != null ? rootBonus.applyAsInt(moves[i]) : 0)
                    + (level.noiseCp() > 0 ? random.nextGaussian() * level.noiseCp() : 0);
            if (s > pickScore) {
                pickScore = s;
                pick = moves[i];
            }
        }
        return pick;
    }

    // ---------------------------------------------------------------- search

    private boolean repeated(int ply, long hash) {
        for (int i = ply - 2; i >= 0; i -= 2) if (path[i] == hash) return true;
        return ply > 0 && prior.contains(hash);
    }

    private int search(int depth, int alpha, int beta, int ply, boolean nullOk) {
        if ((++nodes & 1023) == 0 && (nodes >= maxNodes || outOfTime())) throw new Abort();
        long hash = b.hash();
        path[ply] = hash;
        if (b.halfmove() >= 100 || repeated(ply, hash)) return 0;
        if (ply >= MAX_PLY - 1) return FastEval.evaluate(b);

        boolean inCheck = b.inCheck();
        if (inCheck) depth++;
        if (depth <= 0) return useQuiescence ? quiesce(alpha, beta, ply, 0) : FastEval.evaluate(b);

        boolean pv = beta - alpha > 1;
        int alphaOrig = alpha;

        // Transposition table.
        int ttMove = 0;
        int slot = (int) hash & ttMask;
        if (ttKey[slot] == hash) {
            long d = ttData[slot];
            ttMove = (int) (d & 0x7FFF);
            int flag = (int) ((d >> 15) & 3);
            int tdepth = (int) ((d >> 17) & 0xFF);
            int tscore = (int) ((d >> 25) & 0x7FFFF) - 262144;
            tscore = fromTT(tscore, ply);
            if (tdepth >= depth && !pv) {
                if (flag == 0) return tscore;
                if (flag == 1 && tscore >= beta) return tscore;
                if (flag == 2 && tscore <= alpha) return tscore;
            }
        }

        int staticEval = 0;
        if (!inCheck && !pv && depth <= 3) {
            staticEval = FastEval.evaluate(b);
            // Reverse futility: far above beta already, cheap to say it will hold.
            if (staticEval - 110 * depth >= beta && beta < MATE - 1000) return staticEval;
        }

        // Null move: if passing still beats beta, a real move will too.
        if (nullOk && !inCheck && !pv && depth >= 3 && hasPieces(b.side())) {
            int r = depth > 6 ? 3 : 2;
            b.makeNull();
            int s = -search(depth - 1 - r, -beta, -beta + 1, ply + 1, false);
            b.unmakeNull();
            if (s >= beta) return s >= MATE - 1000 ? beta : s;
        }

        int[] moves = moveBuf[ply];
        int[] sc = scoreBuf[ply];
        int count = b.generate(moves, false);
        int side = b.side();
        for (int i = 0; i < count; i++) sc[i] = orderScore(moves[i], ttMove, ply, side);

        int legal = 0;
        int best = -INF;
        int bestMove = 0;
        for (int i = 0; i < count; i++) {
            // Selection sort step: bring the best remaining move to position i.
            int bi = i;
            for (int j = i + 1; j < count; j++) if (sc[j] > sc[bi]) bi = j;
            if (bi != i) {
                int tm = moves[i]; moves[i] = moves[bi]; moves[bi] = tm;
                int ts = sc[i]; sc[i] = sc[bi]; sc[bi] = ts;
            }
            int m = moves[i];
            boolean quiet = !b.isCapture(m) && FastBoard.promo(m) == 0;

            // Futility: a quiet move this late near the horizon cannot lift a hopeless position.
            if (quiet && legal > 0 && !inCheck && depth <= 2 && !pv) {
                if (staticEval == 0) staticEval = FastEval.evaluate(b);
                if (staticEval + 130 * depth <= alpha) continue;
            }

            if (!b.make(m)) continue;
            legal++;
            boolean givesCheck = b.inCheck();

            int s;
            if (legal == 1) {
                s = -search(depth - 1, -beta, -alpha, ply + 1, true);
            } else {
                int reduction = 0;
                if (depth >= 3 && legal > 3 && quiet && !inCheck && !givesCheck) {
                    reduction = 1;
                    if (depth >= 5 && legal > 8) reduction = 2;
                }
                s = -search(depth - 1 - reduction, -alpha - 1, -alpha, ply + 1, true);
                if (s > alpha && reduction > 0) s = -search(depth - 1, -alpha - 1, -alpha, ply + 1, true);
                if (s > alpha && s < beta) s = -search(depth - 1, -beta, -alpha, ply + 1, true);
            }
            b.unmake();

            if (s > best) {
                best = s;
                bestMove = m;
            }
            if (s > alpha) alpha = s;
            if (alpha >= beta) {
                if (quiet) {
                    if (killers[ply][0] != m) {
                        killers[ply][1] = killers[ply][0];
                        killers[ply][0] = m;
                    }
                    int[] h = history[side];
                    int idx = FastBoard.from(m) * 64 + FastBoard.to(m);
                    h[idx] = Math.min(h[idx] + depth * depth, 60_000);
                }
                break;
            }
        }

        if (legal == 0) return inCheck ? -(MATE - ply) : 0;

        int flag = best >= beta ? 1 : (best <= alphaOrig ? 2 : 0);
        ttKey[slot] = hash;
        ttData[slot] = (bestMove & 0x7FFFL) | ((long) flag << 15) | ((long) Math.min(depth, 255) << 17)
                | ((long) (toTT(best, ply) + 262144) << 25);
        return best;
    }

    private int quiesce(int alpha, int beta, int ply, int qd) {
        if ((++nodes & 1023) == 0 && (nodes >= maxNodes || outOfTime())) throw new Abort();
        if (ply >= MAX_PLY - 1) return FastEval.evaluate(b);
        boolean inCheck = b.inCheck();
        int stand = -INF;
        if (!inCheck) {
            stand = FastEval.evaluate(b);
            if (stand >= beta) return stand;
            if (stand > alpha) alpha = stand;
        } else if (qd >= 5) {
            return FastEval.evaluate(b);
        }
        int[] moves = moveBuf[ply];
        int[] sc = scoreBuf[ply];
        int count = b.generate(moves, !inCheck);
        for (int i = 0; i < count; i++) sc[i] = captureScore(moves[i]);

        int best = stand;
        int legal = 0;
        for (int i = 0; i < count; i++) {
            int bi = i;
            for (int j = i + 1; j < count; j++) if (sc[j] > sc[bi]) bi = j;
            if (bi != i) {
                int tm = moves[i]; moves[i] = moves[bi]; moves[bi] = tm;
                int ts = sc[i]; sc[i] = sc[bi]; sc[bi] = ts;
            }
            int m = moves[i];
            if (!inCheck && FastBoard.promo(m) == 0) {
                int victim = victimValue(m);
                if (stand + victim + 200 < alpha) continue; // delta pruning
            }
            if (!b.make(m)) continue;
            legal++;
            int s = -quiesce(-beta, -alpha, ply + 1, qd + 1);
            b.unmake();
            if (s > best) best = s;
            if (s > alpha) alpha = s;
            if (alpha >= beta) break;
        }
        if (inCheck && legal == 0) return -(MATE - ply);
        return best;
    }

    // ---------------------------------------------------------------- helpers

    private boolean hasPieces(int side) {
        int[] sq = b.squares();
        for (int s = 0; s < 64; s++) {
            int p = sq[s];
            if (p != 0 && (p >> 3) == side) {
                int t = p & 7;
                if (t >= FastBoard.KNIGHT && t <= FastBoard.QUEEN) return true;
            }
        }
        return false;
    }

    private int victimValue(int m) {
        int t = b.pieceAt(FastBoard.to(m)) & 7;
        if (t == 0) return FastEval.VALUE[FastBoard.PAWN]; // en passant
        return FastEval.VALUE[t];
    }

    /** MVV-LVA: take the most valuable victim with the least valuable attacker; quiet moves score 0. */
    private int captureScore(int m) {
        int promo = FastBoard.promo(m);
        int victim = b.pieceAt(FastBoard.to(m)) & 7;
        int attacker = b.pieceAt(FastBoard.from(m)) & 7;
        int s = 0;
        if (victim != 0) s = 1_000_000 + victim * 16 - attacker;
        else if (attacker == FastBoard.PAWN && (FastBoard.from(m) & 7) != (FastBoard.to(m) & 7)) s = 1_000_000 + 16 - 1;
        if (promo != 0) s += 900_000 + promo;
        return s;
    }

    private int orderScore(int m, int ttMove, int ply, int side) {
        if ((m & 0x7FFF) == ttMove && ttMove != 0) return 2_000_000;
        int cs = captureScore(m);
        if (cs != 0) return cs;
        if (m == killers[ply][0]) return 900_000;
        if (m == killers[ply][1]) return 800_000;
        return history[side][FastBoard.from(m) * 64 + FastBoard.to(m)];
    }

    private static int toTT(int score, int ply) {
        if (score >= MATE - 1000) return score + ply;
        if (score <= -MATE + 1000) return score - ply;
        return score;
    }

    private static int fromTT(int score, int ply) {
        if (score >= MATE - 1000) return score - ply;
        if (score <= -MATE + 1000) return score + ply;
        return score;
    }
}
