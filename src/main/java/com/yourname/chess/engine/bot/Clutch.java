package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.Position;

import java.util.List;
import java.util.Random;

/**
 * Dream's ability "Clutch": when he is <b>close to being checkmated</b> he has a chance to look much harder for a
 * defence. Pure Java, no Minecraft types. Clutch never plays a move of its own: it only decides <i>when</i> the bot
 * is in danger and rolls the chance; {@link ChessBot#decide} then answers with one search at the engine's maximum
 * level (an ordinary legal move found by an ordinary search, still under the 5 second limit), so it cannot break
 * the rules (rule 2) or the move limit (rule 9). If the harder search does not help, the game just continues.
 * <p>
 * "Close to being checkmated" means, with the bot on move: it is in check and has at most two legal moves, or the
 * opponent would have a checkmating move right now if the bot passed (a mate-in-one threat). Cheap: no search.
 */
public final class Clutch {
    private Clutch() {}

    /** Chance per qualifying turn when a profile gives no number. */
    public static final double DEFAULT_CHANCE = 0.5;

    /** True when the side to move is close to being checkmated (see the class comment). */
    public static boolean inDanger(Position pos) {
        List<Move> legal = pos.legalMoves();
        if (legal.isEmpty()) return false; // already mated or stalemated: nothing left to defend
        if (pos.inCheck()) return legal.size() <= 2;
        return mateNext(pos.play(Move.PASS));
    }

    /** True when the side to move in {@code pos} has a move that checkmates at once. */
    static boolean mateNext(Position pos) {
        for (Move m : pos.legalMoves()) if (pos.play(m).isCheckmate()) return true;
        return false;
    }

    /** Danger plus a successful roll of {@code chance}. */
    public static boolean fires(Position pos, double chance, Random rnd) {
        return chance > 0 && inDanger(pos) && rnd.nextDouble() < chance;
    }

    /**
     * Did {@code move} (played by the side to move in {@code before}) get the bot out of the danger? True when the
     * opponent has no checkmate in one afterwards. Used only to decide whether Dream may boast about it.
     */
    public static boolean survives(Position before, Move move) {
        Position after = before.play(move);
        return !after.isCheckmate() && !mateNext(after);
    }

    /** How many enemy pieces besides pawns and the king are on the board (Dream's "hunters"), at least 1. */
    public static int hunters(Position pos) {
        int n = 0;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = pos.pieceAt(sq);
            if (p != null && p.color() != pos.turn() && p.type() != PieceType.PAWN && p.type() != PieceType.KING) n++;
        }
        return Math.max(1, n);
    }
}
