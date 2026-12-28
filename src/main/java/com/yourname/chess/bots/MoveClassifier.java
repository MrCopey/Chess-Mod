package com.yourname.chess.bots;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.Analyzer;

/**
 * Decides how good a move was, from the engine's own comparison of it against the best alternatives. This is
 * what the commentary relies on: a line for a "brilliant move" is only ever picked when this class says so.
 *
 * <p>Thresholds are centipawn losses against the engine's best move. There is no opening database in the mod,
 * so "book" means: one of the first moves of the game that is (nearly) as good as the best one.
 */
public final class MoveClassifier {
    private MoveClassifier() {}

    public enum Quality { BRILLIANT, GREAT, BEST, BOOK, GOOD, INACCURACY, MISTAKE, BLUNDER, MISSED_WIN, NORMAL }

    public static final int BOOK_PLIES = 10;
    private static final int[] VALUE = {1, 3, 3, 5, 9, 0};

    public static int value(PieceType t) {
        return VALUE[t.ordinal()];
    }

    private static int clamp(int cp) {
        return Math.max(-2000, Math.min(2000, cp));
    }

    /**
     * @param ply 1-based number of the move being judged (1 = white's first move)
     */
    public static Quality classify(Position before, Move move, Analyzer.Result a, int ply) {
        if (a == null || a.best() == null || a.legalMoves() <= 1) return Quality.NORMAL;
        boolean hadMate = a.bestCp() >= Analyzer.MATE_THRESHOLD;
        boolean keepsMate = a.playedCp() >= Analyzer.MATE_THRESHOLD;
        int best = clamp(a.bestCp());
        int played = clamp(a.playedCp());
        int loss = Math.max(0, best - played);

        // Had a forced win (mate, or a decisive advantage) and let it slip.
        if ((hadMate && !keepsMate) || (best >= 500 && played <= 100)) return Quality.MISSED_WIN;

        if (loss >= 300) return Quality.BLUNDER;
        if (loss >= 100) return Quality.MISTAKE;
        if (loss >= 50) return Quality.INACCURACY;

        boolean near = loss <= 15;
        if (near && played >= -50 && best <= 800 && sacrificeValue(before, move) >= 2) return Quality.BRILLIANT;
        if (near && a.secondCp() != Integer.MIN_VALUE && best - clamp(a.secondCp()) >= 150
                && Math.abs(best) < 1500) return Quality.GREAT;
        if (ply <= BOOK_PLIES && loss <= 25) return Quality.BOOK;
        if (loss <= 10) return Quality.BEST;
        return Quality.GOOD;
    }

    /**
     * How much material the move gives up, counting the best exchange the opponent has on the destination square
     * (0 if it loses nothing). A knight moved to a square where a pawn takes it for free is 3; a rook for a
     * knight is 2. Uses legal moves only, so pins and checks are respected.
     */
    public static int sacrificeValue(Position before, Move move) {
        Piece mover = before.pieceAt(move.from());
        if (mover == null || mover.type() == PieceType.KING) return 0;
        Piece taken = before.capturedPiece(move);
        int gain = taken == null ? 0 : value(taken.type());
        Position after = before.play(move);
        int opponentGain = see(after, move.to(), 0);
        return Math.max(0, opponentGain - gain);
    }

    /** Best material the side to move wins by capturing on {@code sq}, with recaptures (never negative). */
    static int see(Position pos, int sq, int depth) {
        if (depth > 8) return 0;
        int best = 0;
        for (Move m : pos.legalMoves()) {
            if (m.to() != sq) continue;
            Piece cap = pos.capturedPiece(m);
            if (cap == null || pos.isEnPassant(m)) continue;
            int v = value(cap.type()) - see(pos.play(m), sq, depth + 1);
            if (v > best) best = v;
        }
        return best;
    }
}
