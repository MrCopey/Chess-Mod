package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Position;

import java.util.Random;

/**
 * Judges a move that was just played: how good was it compared to the best one? Used by the commentary layer
 * (it is what decides "brilliant", "mistake" and so on). Pure Java, safe on a background thread.
 *
 * <p>All scores are centipawns from the point of view of the side that made the move.
 */
public final class Analyzer {
    private Analyzer() {}

    /** Scores further below the best than this are reported as "at least this much worse". */
    public static final int WINDOW = 350;
    public static final int MATE_THRESHOLD = Searcher.MATE - 100;

    /**
     * @param best        the engine's preferred move
     * @param bestCp      score of the best move
     * @param secondCp    score of the second-best move ({@link Integer#MIN_VALUE} if there is only one legal move)
     * @param playedCp    score of the move that was played (a lower bound of {@code bestCp - WINDOW} for very bad moves)
     * @param legalMoves  number of legal moves in the position
     * @param mateIn      moves until forced mate: positive when the mover can force mate, negative when the mover
     *                    is being mated after the played move, 0 for neither (judged after the played move)
     */
    public record Result(Move best, int bestCp, int secondCp, int playedCp, int legalMoves, int mateIn) {
        public int loss() {
            return Math.max(0, bestCp - playedCp);
        }

        public boolean playedBest(Move played) {
            return best != null && best.equals(played);
        }
    }

    public static Result analyse(Position before, Move played, long nodes, int depth) {
        FastBoard board = FastBoard.from(before);
        BotLevel lvl = new BotLevel(2800, depth, true, 0, 0, 0, 4000, nodes);
        Searcher s = new Searcher(board, lvl, new Random(1), 1.0, null);
        Searcher.Root root = s.analyse(WINDOW);
        if (root.n() == 0) return new Result(null, 0, Integer.MIN_VALUE, 0, 0, 0);
        int packedPlayed = board.parseUci(played.toUci());
        int bestCp = root.scores()[0];
        if (root.n() == 1) {
            return new Result(board.toMove(root.moves()[0]), 0, Integer.MIN_VALUE, 0, 1, 0);
        }
        int playedCp = bestCp - WINDOW;
        for (int i = 0; i < root.n(); i++) {
            if (root.moves()[i] == packedPlayed) {
                playedCp = Math.max(root.scores()[i], bestCp - WINDOW);
                break;
            }
        }
        int mateIn = 0;
        if (playedCp >= MATE_THRESHOLD) mateIn = (Searcher.MATE - playedCp + 1) / 2;
        else if (playedCp <= -MATE_THRESHOLD) mateIn = -((Searcher.MATE + playedCp + 1) / 2);
        return new Result(board.toMove(root.moves()[0]), bestCp, root.scores()[1], playedCp, root.n(), mateIn);
    }
}
