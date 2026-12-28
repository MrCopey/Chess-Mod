package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Everything one bot calculates, in one place: the search for its move (limited to {@link ChessBot#MOVE_LIMIT_MS}
 * from the player's move) and the <b>thinking on the player's turn</b> that prepares it.
 *
 * <p><b>Pondering.</b> While the player is deciding, {@link #ponder} works out the bot's reply to the moves the
 * player might make, starting with the one it expects (best move for the player, by a light search), then the
 * next best, up to {@link #MAX_CANDIDATES}. Each reply is a normal search of the bot's own level (same depth,
 * node budget, noise and mistakes), so a prepared move is as strong as one found after the player moved; only
 * the <em>time</em> of the work changes. When the player moves, {@link #think} then
 * <ul>
 *   <li>uses the finished reply at once ({@link Source#PREPARED}),</li>
 *   <li>or, if that reply is still being searched, lets the very same search carry on with a fresh limit that
 *       starts now ({@link Source#CONTINUED}),</li>
 *   <li>or, for an unexpected move (or one whose reply is not started yet), throws everything away and searches
 *       the new position from scratch ({@link Source#FRESH}). Nothing from the old position is reused.</li>
 * </ul>
 *
 * <p>All searching runs on the executors passed in, never on the caller's thread, and works on private copies.
 * A thinker owns at most one pondering task and one move search at a time; {@link #stop} ends both at once
 * (the searches abort at their next node check, a few milliseconds). Pure Java, no Minecraft types.
 */
public final class BotThinker {
    /** How many of the player's possible moves get a prepared reply (most likely first). */
    public static final int MAX_CANDIDATES = 5;

    /**
     * Where a returned move came from. {@code DIRECT}: the bot's move policy chose it without any search (random,
     * king-only, copy ...), so nothing was prepared or calculated.
     */
    public enum Source { PREPARED, CONTINUED, FRESH, DIRECT }

    /** The bot's move (a future, already done for {@link Source#PREPARED}) and where it comes from. */
    public record Thought(Future<Move> future, Source source) {}

    private final ChessBot bot;
    private final ExecutorService searchPool;
    private final ExecutorService ponderPool;

    private Ponder ponder;   // guarded by this
    private Job moveJob;     // guarded by this: the search that produces the bot's actual move
    private Ponder retired;  // guarded by this: a cancelled preparation whose thread may still be ending

    private interface Job {
        void cancel();

        /** True while its thread is queued or running. */
        boolean active();
    }

    /**
     * @param searchPool executor for the search of the bot's real move
     * @param ponderPool executor for thinking on the player's turn (kept apart so it can never delay a real move)
     */
    public BotThinker(ChessBot bot, ExecutorService searchPool, ExecutorService ponderPool) {
        this.bot = bot;
        this.searchPool = searchPool;
        this.ponderPool = ponderPool;
    }

    // ---------------------------------------------------------------- public API

    /**
     * The player is to move in the position reached by {@code startFen} + {@code history} (UCI moves), and the bot
     * moves after them. Starts thinking about the bot's replies. Calling it again for the same position changes
     * nothing; calling it for another position drops the old preparation first.
     */
    public synchronized void ponder(String startFen, List<String> history) {
        if (ponder != null && ponder.sameBase(startFen, history)) return;
        stopPonder();
        Ponder p = new Ponder(startFen, new ArrayList<>(history));
        ponder = p;
        p.future = ponderPool.submit(p);
    }

    /**
     * The bot is to move in the position reached by {@code startFen} + {@code history}; the last entry of
     * {@code history} is the player's move that was just made. Returns the bot's move as a future (see
     * {@link Source}). The calculating limit is {@link ChessBot#limitMs(long)} of {@code ownClockMs}, counted from now
     * (from the moment the search thread starts, for a fresh search).
     */
    public synchronized Thought think(String startFen, List<String> history, long ownClockMs) {
        if (moveJob != null) moveJob.cancel(); // never two move searches for one bot
        moveJob = null;
        long limit = ChessBot.limitMs(ownClockMs);
        // The bot's move policy decides first (no searching): most bots answer "plain engine search", and for those
        // nothing is replayed here (the search thread does that).
        Position pos = bot.enginePolicyOnly() ? null : replay(startFen, history);
        MovePolicy.Choice choice = pos == null ? MovePolicy.Choice.ENGINE : bot.decide(pos, history);

        Ponder p = ponder;
        ponder = null;
        if (choice instanceof MovePolicy.Choice.Engine && p != null && !history.isEmpty()) {
            String played = history.get(history.size() - 1);
            if (p.matches(startFen, history.subList(0, history.size() - 1))) {
                Thought reuse = p.claim(played, history, limit);
                if (reuse != null) {
                    if (reuse.source() == Source.CONTINUED) moveJob = p;
                    else p.cancel(); // the finished reply is taken; stop work on the other candidates
                    return reuse;
                }
            }
        }
        if (p != null) p.cancel(); // unexpected move, or the policy chose another way: drop every prepared line
        if (choice instanceof MovePolicy.Choice.Direct d) {
            if (p != null) retired = p; // its thread is ending; the next search waits for it
            return new Thought(CompletableFuture.completedFuture(d.move()), Source.DIRECT);
        }
        Ponder before = p != null ? p : retired;
        retired = null;
        Fresh job = new Fresh(startFen, new ArrayList<>(history), limit, before, choice, pos);
        moveJob = job;
        job.future = searchPool.submit(job);
        return new Thought(job.result, Source.FRESH);
    }

    /** True once if this bot's last decision was a Clutch search (see {@link Clutch}). */
    public boolean takeClutch() {
        return bot.takeClutch();
    }

    /** Stops the thinking on the player's turn only (a move search that is under way keeps running). */
    public synchronized void stopPonder() {
        if (ponder != null) ponder.cancel();
        ponder = null;
    }

    /** Stops everything this bot is calculating, now. Used when the game ends, pauses, resets or the board goes. */
    public synchronized void stop() {
        stopPonder();
        if (moveJob != null) moveJob.cancel();
        moveJob = null;
    }

    /** True when no thinking task of this bot is queued or running. */
    public synchronized boolean idle() {
        return (ponder == null || !ponder.active()) && (moveJob == null || !moveJob.active());
    }

    /** UCI moves the bot has a finished reply for (for tests and debugging). */
    public synchronized List<String> preparedMoves() {
        return ponder == null ? List.of() : ponder.finishedMoves();
    }

    /** UCI moves the bot plans to prepare replies for, most likely first (empty until ranked). */
    public synchronized List<String> candidateMoves() {
        return ponder == null ? List.of() : ponder.candidateMoves();
    }

    // ---------------------------------------------------------------- helpers

    /** Takes a cancelled task that never started out of its executor's queue, so nothing is left waiting there. */
    private static void dequeue(ExecutorService pool, Future<?> task) {
        if (task == null) return;
        task.cancel(false);
        if (pool instanceof ThreadPoolExecutor tpe && task instanceof Runnable r) tpe.remove(r);
    }

    private static Position replay(String startFen, List<String> history) {
        Position pos = Position.fromFen(startFen);
        for (String u : history) pos = pos.play(Move.fromUci(u));
        return pos;
    }

    private static List<String> plus(List<String> history, String uci) {
        List<String> l = new ArrayList<>(history.size() + 1);
        l.addAll(history);
        l.add(uci);
        return l;
    }

    // ---------------------------------------------------------------- a search for the bot's real move

    private final class Fresh implements Job, Runnable {
        final String startFen;
        final List<String> history;
        final long limit;
        final Ponder previous; // its thread must be gone before this search starts: one task per bot
        final MovePolicy.Choice choice;
        final Position position;
        final CompletableFuture<Move> result = new CompletableFuture<>();
        final AtomicBoolean started = new AtomicBoolean();
        final CountDownLatch finished = new CountDownLatch(1);
        volatile Searcher searcher;
        volatile boolean cancelled;
        Future<?> future;

        Fresh(String startFen, List<String> history, long limit, Ponder previous,
              MovePolicy.Choice choice, Position position) {
            this.startFen = startFen;
            this.history = history;
            this.limit = limit;
            this.previous = previous;
            this.choice = choice;
            this.position = position;
        }

        @Override
        public void run() {
            if (!started.compareAndSet(false, true)) return;
            try {
                if (previous != null) previous.awaitFinished();
                if (cancelled) {
                    result.cancel(false);
                    return;
                }
                Position pos = position != null ? position : replay(startFen, history);
                Move m = bot.play(choice, pos, ChessBot.hashesOf(startFen, history), limit, s -> {
                    searcher = s;
                    if (cancelled) s.stop();
                });
                if (cancelled) result.cancel(false);
                else result.complete(m);
            } catch (Throwable t) {
                result.completeExceptionally(t);
            } finally {
                finished.countDown();
            }
        }

        @Override
        public void cancel() {
            cancelled = true;
            Searcher s = searcher;
            if (s != null) s.stop();
            if (started.compareAndSet(false, true)) { // never began: nothing will run
                result.cancel(false);
                finished.countDown();
                dequeue(searchPool, future);
            }
        }

        @Override
        public boolean active() {
            return finished.getCount() > 0;
        }
    }

    // ---------------------------------------------------------------- thinking on the player's turn

    private final class Ponder implements Job, Runnable {
        final String startFen;
        final List<String> history; // the position where the player is to move
        final AtomicBoolean started = new AtomicBoolean();
        final CountDownLatch finished = new CountDownLatch(1);
        /** Candidate player move (UCI) -> the bot's reply. Filled once the candidates are ranked. */
        private final Map<String, CompletableFuture<Move>> replies = new LinkedHashMap<>();
        private Searcher active;        // guarded by this Ponder
        private String activeMove;      // guarded by this Ponder
        private boolean cancelled;      // guarded by this Ponder
        private boolean claimed;        // guarded by this Ponder: the player moved, no new candidates are started
        private volatile Searcher ranking;
        Future<?> future;

        Ponder(String startFen, List<String> history) {
            this.startFen = startFen;
            this.history = history;
        }

        boolean sameBase(String fen, List<String> h) {
            return !isCancelled() && matches(fen, h);
        }

        boolean matches(String fen, List<String> h) {
            return startFen.equals(fen) && history.equals(h);
        }

        synchronized boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void run() {
            if (!started.compareAndSet(false, true)) return;
            try {
                Position base = replay(startFen, history);
                List<Move> candidates = rank(base);
                synchronized (this) {
                    if (cancelled) return;
                    for (Move c : candidates) replies.put(c.toUci(), new CompletableFuture<>());
                }
                for (Move c : candidates) {
                    String uci = c.toUci();
                    Searcher s;
                    synchronized (this) {
                        if (cancelled || claimed) break;
                        List<String> h = plus(history, uci);
                        s = bot.newSearcher(base.play(c), ChessBot.hashesOf(startFen, h));
                        s.limitFromNow(bot.capMs(ChessBot.MOVE_LIMIT_MS));
                        active = s;
                        activeMove = uci;
                    }
                    int m = s.choose();
                    CompletableFuture<Move> f = replies.get(uci);
                    boolean aborted;
                    synchronized (this) {
                        aborted = cancelled;
                        active = null;
                        activeMove = null;
                    }
                    if (aborted) {
                        f.cancel(false);
                        break;
                    }
                    f.complete(m < 0 ? null : s.board().toMove(m));
                }
            } catch (Throwable t) {
                synchronized (this) {
                    for (CompletableFuture<Move> f : replies.values()) f.completeExceptionally(t);
                }
            } finally {
                finished.countDown();
            }
        }

        /** The player's legal moves, most likely first, at most {@link #MAX_CANDIDATES}. */
        private List<Move> rank(Position base) {
            List<Move> legal = base.legalMoves();
            if (legal.size() <= 1) return legal;
            BotLevel light = new BotLevel(2800, 4, true, 0, 0, 0, 300, 15_000);
            Searcher s = new Searcher(FastBoard.from(base), light, new Random(1), 1.0, null);
            ranking = s;
            if (isCancelled()) return List.of();
            Searcher.Root root = s.analyse(120);
            List<Move> out = new ArrayList<>();
            for (int i = 0; i < root.n() && out.size() < MAX_CANDIDATES; i++) {
                out.add(s.board().toMove(root.moves()[i]));
            }
            return out;
        }

        /**
         * The player has made {@code played}. Returns the bot's move if this preparation can supply it, else null
         * (the caller then discards the preparation). Called with the thinker's lock held.
         */
        Thought claim(String played, List<String> fullHistory, long limitMs) {
            synchronized (this) {
                if (cancelled) return null;
                CompletableFuture<Move> f = replies.get(played);
                if (f == null) return null;
                if (f.isDone()) {
                    if (f.isCompletedExceptionally() || f.isCancelled()) return null;
                    Move m = f.getNow(null);
                    // Defensive: only trust the prepared move if it is legal in the position that really arose.
                    if (m != null && !replay(startFen, fullHistory).legalMoves().contains(m)) return null;
                    claimed = true;
                    return new Thought(f, Source.PREPARED);
                }
                if (played.equals(activeMove) && active != null) {
                    claimed = true; // no other candidate is started any more
                    active.limitFromNow(bot.capMs(limitMs)); // the search carries on; the limit starts now
                    return new Thought(f, Source.CONTINUED);
                }
                return null; // not started yet
            }
        }

        void awaitFinished() {
            try {
                finished.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        synchronized List<String> finishedMoves() {
            List<String> out = new ArrayList<>();
            for (Map.Entry<String, CompletableFuture<Move>> e : replies.entrySet()) {
                CompletableFuture<Move> f = e.getValue();
                if (f.isDone() && !f.isCompletedExceptionally() && !f.isCancelled()) out.add(e.getKey());
            }
            return out;
        }

        synchronized List<String> candidateMoves() {
            return new ArrayList<>(replies.keySet());
        }

        @Override
        public void cancel() {
            Searcher a;
            Searcher r = ranking;
            synchronized (this) {
                cancelled = true;
                a = active;
                for (CompletableFuture<Move> f : replies.values()) f.cancel(false);
            }
            if (a != null) a.stop();
            if (r != null) r.stop();
            if (started.compareAndSet(false, true)) { // still queued: it will never run
                finished.countDown();
                dequeue(ponderPool, future);
            }
        }

        @Override
        public boolean active() {
            return finished.getCount() > 0;
        }
    }
}
