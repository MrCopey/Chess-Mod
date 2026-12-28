package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.BotThinker;
import com.yourname.chess.engine.bot.ChessBot;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Tests for the 5-second move limit and for thinking on the player's turn (see {@code BotThinker}).
 * Plain Java, like the other test classes. Run from the src root; the whole class takes about 15 seconds
 * because two tests really wait for the 5-second limit to end an unbounded search.
 */
public final class BotThinkingTests {
    private static int passed, failed;

    static final String KIWIPETE = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";
    /** Deterministic (no noise, no mistakes) and quick: the same position always gives the same move. */
    static final BotLevel QUICK = new BotLevel(2000, 4, true, 0, 0, 0, 4000, 30_000);
    /** Never finishes by itself: only the time limit (or a stop) ends it. */
    static final BotLevel ENDLESS = new BotLevel(2800, 60, true, 0, 0, 0, 9000, Long.MAX_VALUE / 4);

    static void run(String name, Runnable r) {
        try {
            r.run();
            passed++;
            System.out.println("  ok   " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL " + name + ": " + t);
            t.printStackTrace(System.out);
        }
    }

    static void yes(boolean c, String m) {
        if (!c) throw new AssertionError(m);
    }

    static void eq(Object a, Object b, String m) {
        if (!Objects.equals(a, b)) throw new AssertionError(m + ": expected " + a + " but got " + b);
    }

    static boolean waitFor(BooleanSupplier c, long ms) {
        long end = System.nanoTime() + ms * 1_000_000L;
        while (System.nanoTime() < end) {
            if (c.getAsBoolean()) return true;
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return c.getAsBoolean();
    }

    static ThreadPoolExecutor pool(int threads) {
        ThreadPoolExecutor p = new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), r -> {
                    Thread t = new Thread(r, "test-think");
                    t.setDaemon(true);
                    return t;
                });
        return p;
    }

    static boolean poolIdle(ThreadPoolExecutor p) {
        return p.getActiveCount() == 0 && p.getQueue().isEmpty();
    }

    static List<String> plus(List<String> h, String m) {
        List<String> l = new ArrayList<>(h);
        l.add(m);
        return l;
    }

    static Position after(String fen, List<String> moves) {
        Position p = Position.fromFen(fen);
        for (String m : moves) p = p.play(Move.fromUci(m));
        return p;
    }

    /** What a bot of this level plays when it searches the position fresh (the reference for "same strength"). */
    static Move fresh(BotLevel level, String startFen, List<String> history) {
        return new ChessBot(level, new Random(1)).chooseMove(after(startFen, history), ChessBot.hashesOf(startFen, history));
    }

    static Move get(Future<Move> f) throws Exception {
        return f.get(15, TimeUnit.SECONDS);
    }

    public static void main(String[] args) {
        ThreadPoolExecutor search = pool(2);
        ThreadPoolExecutor ponder = pool(2);

        run("limit: 5 seconds, or the bot's own clock when that is smaller, or no clock at all", () -> {
            eq(5000L, ChessBot.MOVE_LIMIT_MS, "constant");
            eq(5000L, ChessBot.limitMs(ChessBot.NO_CLOCK), "no clock");
            eq(5000L, ChessBot.limitMs(60_000), "plenty of time left");
            eq(1200L, ChessBot.limitMs(1200), "clock smaller than 5 s");
            eq(0L, ChessBot.limitMs(0), "flag about to fall");
        });

        run("the bot never goes past 5 seconds, and plays the best move found so far", () -> {
            // An endless search can only be ended by the limit.
            Position p = Position.fromFen(KIWIPETE);
            long t0 = System.nanoTime();
            Move m = new ChessBot(ENDLESS, new Random(1)).chooseMove(p, null);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            yes(ms <= 5500, "took " + ms + " ms");
            yes(ms >= 4500, "should have used the time, took only " + ms + " ms");
            yes(p.legalMoves().contains(m), "a legal move");
        });

        run("the same limit holds through the thinker, counted from the player's move", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(1);
            BotThinker t = new BotThinker(new ChessBot(ENDLESS, new Random(1)), s, pp);
            try {
                long t0 = System.nanoTime();
                BotThinker.Thought th = t.think(KIWIPETE, List.of(), ChessBot.NO_CLOCK);
                eq(BotThinker.Source.FRESH, th.source(), "nothing was prepared");
                Move m = get(th.future());
                long ms = (System.nanoTime() - t0) / 1_000_000;
                yes(ms <= 5500 && ms >= 4500, "took " + ms + " ms");
                yes(Position.fromFen(KIWIPETE).legalMoves().contains(m), "legal");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("with a match timer the bot's own clock wins when it is shorter than 5 seconds", () -> {
            Position p = Position.fromFen(KIWIPETE);
            long t0 = System.nanoTime();
            Move m = new ChessBot(ENDLESS, new Random(1)).chooseMove(p, null, ChessBot.limitMs(400));
            long ms = (System.nanoTime() - t0) / 1_000_000;
            yes(ms <= 900 && ms >= 300, "took " + ms + " ms");
            yes(p.legalMoves().contains(m), "legal");
        });

        run("a bot that has settled plays straight away instead of waiting for the 5 seconds", () -> {
            Position p = Position.fromFen(KIWIPETE);
            long t0 = System.nanoTime();
            Move m = new ChessBot(QUICK, new Random(1)).chooseMove(p, null);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            yes(ms < 3000, "took " + ms + " ms");
            yes(p.legalMoves().contains(m), "legal");
        });

        run("weak bots keep their search limits: the node budget still ends a 400 bot's search first", () -> {
            BotLevel weak = BotLevel.forElo(400);
            eq(1, weak.depth(), "depth unchanged");
            eq(1500L, weak.maxNodes(), "nodes unchanged");
            ChessBot b = new ChessBot(weak, new Random(2));
            long t0 = System.nanoTime();
            Move m = b.chooseMove(Position.fromFen(KIWIPETE), null);
            yes((System.nanoTime() - t0) / 1_000_000 < 1500, "tiny search");
            yes(b.lastNodeCount() <= 1500 + 2048, "node budget respected: " + b.lastNodeCount());
            yes(Position.fromFen(KIWIPETE).legalMoves().contains(m), "legal");
        });

        run("a move prepared in advance is used when the player plays the move the bot expected", () -> {
            BotThinker t = new BotThinker(new ChessBot(QUICK, new Random(1)), search, ponder);
            try {
                String start = Position.START_FEN;
                t.ponder(start, List.of());
                yes(waitFor(() -> !t.candidateMoves().isEmpty(), 5000), "candidates ranked");
                String expected = t.candidateMoves().get(0);
                yes(waitFor(() -> t.preparedMoves().contains(expected), 10_000), "reply to the expected move prepared");

                List<String> history = plus(List.of(), expected);
                BotThinker.Thought th = t.think(start, history, ChessBot.NO_CLOCK);
                eq(BotThinker.Source.PREPARED, th.source(), "source");
                yes(th.future().isDone(), "ready at once");
                Move prepared = get(th.future());
                eq(fresh(QUICK, start, history), prepared, "same move, and so same strength, as a search after the move");
                yes(after(start, history).legalMoves().contains(prepared), "legal");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
            }
        });

        run("the search carries on when the player moves while the reply to that move is still being worked out", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(1);
            BotThinker t = new BotThinker(new ChessBot(ENDLESS, new Random(1)), s, pp);
            try {
                t.ponder(Position.START_FEN, List.of());
                yes(waitFor(() -> !t.candidateMoves().isEmpty(), 5000), "candidates ranked");
                Thread.sleep(300); // it is now deep in the search for the first candidate
                String expected = t.candidateMoves().get(0);
                long t0 = System.nanoTime();
                BotThinker.Thought th = t.think(Position.START_FEN, List.of(expected), 600); // 600 ms on its clock
                eq(BotThinker.Source.CONTINUED, th.source(), "same search, kept");
                yes(!th.future().isDone(), "still calculating");
                Move m = get(th.future());
                long ms = (System.nanoTime() - t0) / 1_000_000;
                yes(ms >= 400 && ms <= 1200, "limit counted from the player's move, took " + ms + " ms");
                yes(after(Position.START_FEN, List.of(expected)).legalMoves().contains(m), "legal");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("an unexpected move discards everything prepared and the bot searches the new position", () -> {
            BotThinker t = new BotThinker(new ChessBot(QUICK, new Random(1)), search, ponder);
            try {
                String start = Position.START_FEN;
                t.ponder(start, List.of());
                yes(waitFor(() -> !t.candidateMoves().isEmpty(), 5000), "candidates ranked");
                yes(waitFor(() -> t.preparedMoves().size() >= 2, 15_000), "some replies prepared");
                List<String> planned = t.candidateMoves();
                String surprise = null;
                for (Move m : Position.fromFen(start).legalMoves()) {
                    if (!planned.contains(m.toUci())) {
                        surprise = m.toUci();
                        break;
                    }
                }
                yes(surprise != null, "a move outside the plan exists");
                List<String> history = plus(List.of(), surprise);
                BotThinker.Thought th = t.think(start, history, ChessBot.NO_CLOCK);
                eq(BotThinker.Source.FRESH, th.source(), "source");
                Move m = get(th.future());
                eq(fresh(QUICK, start, history), m, "exactly what a plain search of the new position gives");
                eq(List.of(), t.preparedMoves(), "nothing kept from the old position");
                eq(List.of(), t.candidateMoves(), "no plan kept");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
            }
        });

        run("a reply that was planned but not finished yet is dropped too, not guessed", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(1);
            BotThinker t = new BotThinker(new ChessBot(ENDLESS, new Random(1)), s, pp);
            try {
                t.ponder(Position.START_FEN, List.of());
                yes(waitFor(() -> t.candidateMoves().size() >= 3, 5000), "candidates ranked");
                String third = t.candidateMoves().get(2); // the endless search is still on the first one
                BotThinker.Thought th = t.think(Position.START_FEN, List.of(third), 300);
                eq(BotThinker.Source.FRESH, th.source(), "not started, so not reusable");
                Move m = get(th.future());
                yes(after(Position.START_FEN, List.of(third)).legalMoves().contains(m), "legal");
                yes(waitFor(() -> t.idle() && poolIdle(pp) && poolIdle(s), 3000), "no leftover work");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("stopping the thinking leaves no leftover task (running, then queued)", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(1); // one ponder thread: the second bot's task must queue
            BotThinker a = new BotThinker(new ChessBot(ENDLESS, new Random(1)), s, pp);
            BotThinker b = new BotThinker(new ChessBot(ENDLESS, new Random(2)), s, pp);
            try {
                a.ponder(KIWIPETE, List.of());
                yes(waitFor(() -> pp.getActiveCount() == 1, 2000), "a is thinking");
                b.ponder(Position.START_FEN, List.of());
                yes(pp.getQueue().size() == 1, "b is waiting its turn");
                b.stop();
                yes(pp.getQueue().isEmpty(), "queued task removed");
                yes(b.idle(), "b idle");
                long t0 = System.nanoTime();
                a.stop();
                yes(waitFor(() -> poolIdle(pp), 2000), "a's thread freed");
                yes((System.nanoTime() - t0) / 1_000_000 < 1000, "stopped at once");
                yes(a.idle(), "a idle");
            } finally {
                a.stop();
                b.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("stopping also ends a move search under way and cancels its result", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(1);
            BotThinker t = new BotThinker(new ChessBot(ENDLESS, new Random(1)), s, pp);
            try {
                BotThinker.Thought th = t.think(KIWIPETE, List.of(), ChessBot.NO_CLOCK);
                yes(waitFor(() -> s.getActiveCount() == 1, 2000), "searching");
                t.stop();
                yes(waitFor(() -> poolIdle(s), 2000), "search thread freed at once, not after 5 s");
                yes(th.future().isCancelled() || th.future().isDone(), "result not left pending");
                try {
                    th.future().get(1, TimeUnit.SECONDS);
                    throw new AssertionError("a stopped search must not hand out a move");
                } catch (CancellationException expected) {
                    // good
                }
                yes(t.idle(), "idle");
            } catch (AssertionError e) {
                throw e;
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("preparation that finishes by itself leaves nothing running", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(1);
            BotThinker t = new BotThinker(new ChessBot(BotLevel.forElo(400), new Random(1)), s, pp);
            try {
                t.ponder(Position.START_FEN, List.of());
                yes(waitFor(() -> t.preparedMoves().size() == BotThinker.MAX_CANDIDATES, 10_000), "all candidates done");
                yes(waitFor(() -> t.idle() && poolIdle(pp), 2000), "thread released");
                t.ponder(Position.START_FEN, List.of()); // asking again for the same position changes nothing
                yes(t.idle() && poolIdle(pp), "no new task for an unchanged position");
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("thinking about a new position replaces the old preparation and never runs two tasks", () -> {
            ThreadPoolExecutor s = pool(1), pp = pool(2);
            BotThinker t = new BotThinker(new ChessBot(ENDLESS, new Random(1)), s, pp);
            try {
                t.ponder(Position.START_FEN, List.of());
                yes(waitFor(() -> pp.getActiveCount() == 1, 2000), "thinking");
                t.ponder(Position.START_FEN, List.of("e2e4", "e7e5")); // the game moved on: new base position
                yes(waitFor(() -> !t.candidateMoves().isEmpty(), 5000), "new plan");
                Position base = after(Position.START_FEN, List.of("e2e4", "e7e5"));
                for (String c : t.candidateMoves()) {
                    yes(base.legalMoves().contains(Move.fromUci(c)), "candidate " + c + " belongs to the new position");
                }
                yes(waitFor(() -> pp.getActiveCount() == 1, 2000), "exactly one task for one bot");
            } finally {
                t.stop();
                yes(waitFor(() -> poolIdle(pp), 2000), "idle after stop");
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("stress: moves, surprises and stops in quick succession never wedge or leak", () -> {
            ThreadPoolExecutor s = pool(2), pp = pool(2);
            BotThinker t = new BotThinker(new ChessBot(BotLevel.forElo(800), new Random(5)), s, pp);
            Random rnd = new Random(9);
            try {
                List<String> history = new ArrayList<>();
                for (int i = 0; i < 40; i++) {
                    Position pos = after(Position.START_FEN, history);
                    if (pos.legalMoves().isEmpty()) break;
                    t.ponder(Position.START_FEN, history);
                    Thread.sleep(rnd.nextInt(40));
                    List<Move> legal = pos.legalMoves();
                    List<String> played = plus(history, legal.get(rnd.nextInt(legal.size())).toUci());
                    BotThinker.Thought th = t.think(Position.START_FEN, played, ChessBot.NO_CLOCK);
                    Move reply = get(th.future());
                    if (reply == null) break;
                    yes(after(Position.START_FEN, played).legalMoves().contains(reply), "legal reply at step " + i);
                    history = plus(played, reply.toUci());
                    if (i % 7 == 6) t.stop();
                }
                t.stop();
                yes(waitFor(() -> t.idle() && poolIdle(pp) && poolIdle(s), 3000), "nothing left running");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("profiles: bots that do not calculate are marked, everyone else calculates by default", () -> {
            yes(BotProfile.parse("{\"id\":\"x\"}").calculates(), "default");
            yes(!BotProfile.parse("{\"id\":\"mr_random\",\"calculates\":false}").calculates(), "explicit false");
            yes(BotProfile.parse("{\"id\":\"y\",\"calculates\":true}").calculates(), "explicit true");
        });

        search.shutdownNow();
        ponder.shutdownNow();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
        System.exit(0);
    }
}
