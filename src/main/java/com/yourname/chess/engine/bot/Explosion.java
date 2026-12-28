package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Creeper's ability "Explosion": <b>once per game</b>, instead of a chess move, blow up one enemy piece (never the king) that touches
 * one of its own pieces. Pure Java. The legality lives in {@link Position#canExplode} (own king safe afterwards, no check given, not even
 * a discovered one, opponent keeps a legal move, no dead draw by material) and {@link Game#explode}; the game stores it as an
 * {@code X:e5} history entry, so "once per game" is read from the history. This class only decides <i>whether</i> and <i>which</i>.
 * Creeper "prioritises explosions over good chess": it takes the target that leaves the best static evaluation, random among the best three.
 */
public final class Explosion {
    private Explosion() {}

    public static boolean used(Game game, Color color) {
        for (MoveRecord r : game.history()) if (r.move().isExplosion() && r.mover() == color) return true;
        return false;
    }

    public static Optional<Move> decide(Game game, Color color, double chance, int minOwnMoves, Random rnd) {
        if (game.isOver() || game.turn() != color || used(game, color)) return Optional.empty();
        int own = 0;
        for (MoveRecord r : game.history()) if (r.mover() == color) own++;
        if (own < minOwnMoves || rnd.nextDouble() >= chance) return Optional.empty();
        return choose(game.position(), rnd);
    }

    public static Optional<Move> choose(Position pos, Random rnd) {
        List<int[]> scored = new ArrayList<>(); // {score, square}
        for (int sq : pos.explosionSquares()) scored.add(new int[]{-Evaluator.evaluate(pos.play(Move.explosion(sq))), sq});
        if (scored.isEmpty()) return Optional.empty();
        scored.sort(Comparator.comparingInt((int[] a) -> -a[0]).thenComparingInt(a -> a[1]));
        return Optional.of(Move.explosion(scored.get(rnd.nextInt(Math.min(3, scored.size())))[1]));
    }
}
