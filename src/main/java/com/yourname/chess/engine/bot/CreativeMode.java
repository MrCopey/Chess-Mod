package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Notch's ability "Creative Mode": <b>once per game</b>, instead of a chess move, place one extra pawn on an empty
 * square of his own half. Pure Java. It never touches the rules of ordinary moves: the placing itself is checked by
 * {@link Position#canDrop} (own king not in check afterwards, no check given, opponent keeps a legal move), and the
 * game stores it as a {@code P@e3} entry in its history, so "once per game" is read from the history and survives a
 * restart. This class only decides <i>whether</i> to use it now and <i>where</i>.
 */
public final class CreativeMode {
    private CreativeMode() {}

    /** True if {@code color} has already placed its pawn in this game. */
    public static boolean used(Game game, Color color) {
        for (MoveRecord r : game.history()) if (r.move().isDrop() && r.mover() == color) return true;
        return false;
    }

    /**
     * The drop to play now, or empty. Needs the side to move to be {@code color} and the ability to be unused; waits
     * until {@code color} has made {@code minOwnMoves} moves; then each turn it fires with probability {@code chance}.
     * The square is chosen by static evaluation among squares that are not left hanging (not attacked, or defended),
     * picking randomly among the best three.
     */
    public static Optional<Move> decide(Game game, Color color, double chance, int minOwnMoves, Random rnd) {
        if (game.isOver() || game.turn() != color || used(game, color)) return Optional.empty();
        int own = 0;
        for (MoveRecord r : game.history()) if (r.mover() == color) own++;
        if (own < minOwnMoves || rnd.nextDouble() >= chance) return Optional.empty();
        return choose(game.position(), rnd);
    }

    /** Picks a square for a pawn drop, or empty when no square is good enough. */
    public static Optional<Move> choose(Position pos, Random rnd) {
        Color me = pos.turn();
        List<int[]> scored = new ArrayList<>(); // {score, square}
        for (int sq : pos.pawnDropSquares()) {
            Position after = pos.play(Move.drop(PieceType.PAWN, sq));
            boolean attacked = after.isAttacked(sq, me.opposite());
            boolean defended = after.isAttacked(sq, me);
            if (attacked && !defended) continue;
            scored.add(new int[]{-Evaluator.evaluate(after), sq});
        }
        if (scored.isEmpty()) return Optional.empty();
        scored.sort(Comparator.comparingInt((int[] a) -> -a[0]).thenComparingInt(a -> a[1]));
        int[] pick = scored.get(rnd.nextInt(Math.min(3, scored.size())));
        return Optional.of(Move.drop(PieceType.PAWN, pick[1]));
    }
}
