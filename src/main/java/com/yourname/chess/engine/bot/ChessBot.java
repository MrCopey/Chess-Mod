package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * A chess bot whose strength is set by {@link BotLevel}. The search itself lives in {@link Searcher} and runs
 * on a private {@link FastBoard}, so this class never touches live game objects and is safe to call from a
 * background thread. Pure Java, no Minecraft types.
 */
public final class ChessBot {
    /** The most a bot may spend calculating one move, counted from the moment the player's move is made. */
    public static final long MOVE_LIMIT_MS = 5000;
    /** Pass as the clock value when the game has no match timer. */
    public static final long NO_CLOCK = -1;

    private final BotLevel level;
    private final Random random;
    private final double timeScale;
    private long lastNodes;
    private RootBias bias;
    private MovePolicy policy = MovePolicy.ENGINE_ONLY;
    private double clutchChance;
    private volatile boolean clutched;

    public ChessBot(BotLevel level, Random random) {
        this(level, random, 1.0);
    }

    /** {@code timeScale} shrinks the safety time cap (used by fast tournaments); 1.0 for real play. */
    public ChessBot(BotLevel level, Random random, double timeScale) {
        this.level = level;
        this.random = random;
        this.timeScale = timeScale;
    }

    /** Adds a personality nudge to move choice (see {@link RootBias}). Returns this bot. */
    public ChessBot withBias(RootBias bias) {
        this.bias = bias;
        return this;
    }

    /** Sets how this bot chooses its moves (see {@link MovePolicy}). Returns this bot. */
    public ChessBot withPolicy(MovePolicy policy) {
        this.policy = policy == null ? MovePolicy.ENGINE_ONLY : policy;
        return this;
    }

    /** Gives this bot Dream's Clutch (see {@link Clutch}) with this chance per turn in danger. Returns this bot. */
    public ChessBot withClutch(double chance) {
        this.clutchChance = Math.max(0, Math.min(1, chance));
        return this;
    }

    /** True once if the last {@link #decide} answered with a Clutch search; then false until the next one. */
    public boolean takeClutch() {
        boolean c = clutched;
        clutched = false;
        return c;
    }

    /**
     * What to do for the next move: the policy's answer for this position. No searching happens here, so it is
     * cheap enough to call on any thread. {@code historyUci} ends with the opponent's last move.
     */
    public MovePolicy.Choice decide(Position position, List<String> historyUci) {
        clutched = false;
        if (clutchChance > 0 && Clutch.fires(position, clutchChance, random)) {
            clutched = true; // one search at the engine's maximum level, under the same limits
            return new MovePolicy.Choice.EngineAtElo(BotLevel.MAX_ELO);
        }
        return policy.decide(position, historyUci, random);
    }

    /** True when {@link #decide} hands every move to the plain engine search (the policy and luck do nothing). */
    public boolean enginePolicyOnly() {
        return policy.kind() == MovePolicy.Kind.ENGINE && policy.luckChance() <= 0 && clutchChance <= 0;
    }

    /**
     * Policy and search together: decides, then plays the choice within {@code limitMs}. For tests and tools; the
     * match code goes through {@link BotThinker}, which does the same steps on its executors.
     */
    public Move chooseMoveFor(Position position, List<String> historyUci, long limitMs) {
        return playChoice(decide(position, historyUci), position, limitMs);
    }

    /** Plays a {@link MovePolicy.Choice} within {@code limitMs} (see {@link #play}); for tests and tools. */
    public Move playChoice(MovePolicy.Choice choice, Position position, long limitMs) {
        return play(choice, position, null, limitMs, null);
    }

    /**
     * Turns a {@link MovePolicy.Choice} into a move. Searching choices run under {@code limitMs} (counted from now)
     * and report their {@link Searcher} to {@code started} first, so another thread can stop them. Never returns an
     * illegal move; returns null only when the position has no legal move.
     */
    Move play(MovePolicy.Choice choice, Position position, long[] priorHashes, long limitMs, Consumer<Searcher> started) {
        if (choice instanceof MovePolicy.Choice.Direct d) return d.move();
        if (choice instanceof MovePolicy.Choice.EngineAtElo e) {
            ChessBot other = new ChessBot(BotLevel.forElo(e.elo()), random, timeScale);
            return other.search(position, priorHashes, limitMs, started);
        }
        if (choice instanceof MovePolicy.Choice.Weakest w) return weakest(position, priorHashes, limitMs, w.among(), started);
        if (choice instanceof MovePolicy.Choice.View v) {
            Move m = search(v.seen(), null, limitMs, started);
            if (m != null && position.legalMoves().contains(m)) return m;
            if (m != null && v.allowIllegal() && m.from() >= 0 && position.canPlayIllegal(m.from(), m.to())) {
                return Move.illegal(m.from(), m.to()); // it misremembered the board: a named, checked ability (rule 2)
            }
            return v.fallback();
        }
        return search(position, priorHashes, limitMs, started);
    }

    private Move search(Position position, long[] priorHashes, long limitMs, Consumer<Searcher> started) {
        Searcher searcher = newSearcher(position, priorHashes);
        if (started != null) started.accept(searcher);
        searcher.limitFromNow(capMs(limitMs));
        int m = searcher.choose();
        lastNodes = searcher.nodes;
        return m < 0 ? null : searcher.board().toMove(m);
    }

    /** One of the {@code among} lowest-rated legal moves, rated by a short, fixed-depth search. */
    private Move weakest(Position position, long[] priorHashes, long limitMs, int among, Consumer<Searcher> started) {
        BotLevel probe = new BotLevel(level.elo(), 3, true, 0, 0, 0, 1500, 12_000);
        Searcher searcher = new Searcher(FastBoard.from(position), probe, random, timeScale, priorHashes);
        if (started != null) started.accept(searcher);
        searcher.limitFromNow(Math.max(0, (long) (Math.min(limitMs, probe.timeMs()) * timeScale)));
        Searcher.Root root = searcher.analyse(2000);
        if (root.n() == 0) return null;
        int k = Math.max(1, Math.min(among, root.n()));
        return searcher.board().toMove(root.moves()[root.n() - 1 - random.nextInt(k)]);
    }

    /**
     * The calculating limit for one move: {@link #MOVE_LIMIT_MS}, or the time left on the bot's own clock when
     * that is smaller. {@code ownClockMs} is {@link #NO_CLOCK} (or any negative value) when there is no match timer.
     */
    public static long limitMs(long ownClockMs) {
        return ownClockMs < 0 ? MOVE_LIMIT_MS : Math.min(MOVE_LIMIT_MS, ownClockMs);
    }

    public BotLevel level() {
        return level;
    }

    public long lastNodeCount() {
        return lastNodes;
    }

    /** Picks a legal move. Never returns null while the position has a legal move. */
    public Move chooseMove(Position position) {
        return chooseMove(position, null);
    }

    /**
     * Same, but knows which positions already occurred in the game (see {@link #hashesOf}), so the bot avoids
     * walking into a threefold repetition when it is ahead and aims for one when it is behind.
     */
    public Move chooseMove(Position position, long[] priorHashes) {
        return chooseMove(position, priorHashes, MOVE_LIMIT_MS);
    }

    /**
     * Same, with an explicit calculating limit in milliseconds (see {@link #limitMs}). The search deepens one ply
     * at a time and, when the limit (or the level's own search budget) ends it, plays the best move of the last
     * finished depth. It is never slower than {@code limitMs} (plus the few milliseconds between time checks).
     */
    public Move chooseMove(Position position, long[] priorHashes, long limitMs) {
        return search(position, priorHashes, limitMs, null);
    }

    /** A searcher on a private copy of the position, with this bot's level, bias and (still open) time limit. */
    Searcher newSearcher(Position position, long[] priorHashes) {
        FastBoard board = FastBoard.from(position);
        Searcher searcher = new Searcher(board, level, random, timeScale, priorHashes);
        if (bias != null) searcher.rootBonus = packed -> bias.bonus(position, board.toMove(packed));
        return searcher;
    }

    /** The level's own time cap (a safety net) and the given limit, whichever is smaller, scaled for fast tests. */
    long capMs(long limitMs) {
        return Math.max(0, (long) (Math.min(limitMs, level.timeMs()) * timeScale));
    }

    /** Position hashes after every move of a game, for repetition detection. The final position is not included. */
    public static long[] hashesOf(String startFen, List<String> uciMoves) {
        Position pos = Position.fromFen(startFen);
        FastBoard b = FastBoard.from(pos);
        List<Long> out = new ArrayList<>();
        out.add(b.hash());
        for (int i = 0; i < uciMoves.size() - 1; i++) {
            Move mv = Move.fromUci(uciMoves.get(i));
            if (mv.isPass()) { // the turn is handed back; earlier positions stay valid for repetition
                pos = pos.play(mv);
                b = FastBoard.from(pos);
                out.add(b.hash());
                continue;
            }
            if (mv.isDrop() || mv.isTeleport() || mv.isExplosion() || mv.isIllegal() || mv.isTrade()) { // a placed or teleported piece cannot be undone: nothing before it can repeat
                pos = pos.play(mv);
                b = FastBoard.from(pos);
                out.clear();
                out.add(b.hash());
                continue;
            }
            int m = b.parseUci(uciMoves.get(i));
            if (m < 0 || !b.make(m)) break;
            pos = pos.play(mv);
            out.add(b.hash());
        }
        long[] arr = new long[out.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
        return arr;
    }
}
