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
 * Dream's ability "Manhunt Escape": <b>once per game</b> the bot moves its king twice in a row. Pure Java. Both king moves
 * are ordinary legal moves one after the other, so the king can never pass through or end in check; the legality lives in
 * {@link Position#kingEscapeBase} and {@link Game#doubleKingMove} (stored as king move, pass {@code 0000}, king move).
 * This class only decides <i>when</i> (the bot's king is in check, with a chance) and <i>which</i> pair of moves.
 * "Once per game" is read from the history: a pass entry made for the opponent of {@code color} marks a used escape.
 */
public final class ManhuntEscape {
    private ManhuntEscape() {}

    public record Escape(Move first, Move second) {}

    public static boolean used(Game game, Color color) {
        for (MoveRecord r : game.history()) if (r.move().isPass() && r.mover() == color.opposite()) return true;
        return false;
    }

    /** The escape to play now, or empty: needs {@code color} to be on move, in check, unused, and a successful roll. */
    public static Optional<Escape> decide(Game game, Color color, double chance, Random rnd) {
        if (game.isOver() || game.turn() != color || used(game, color) || !game.position().inCheck()) return Optional.empty();
        if (rnd.nextDouble() >= chance) return Optional.empty();
        return choose(game.position(), rnd);
    }

    /** Best pair of king moves by static evaluation of the final position (random among the best three), or empty. */
    public static Optional<Escape> choose(Position pos, Random rnd) {
        List<Object[]> pairs = new ArrayList<>(); // {score, Escape}
        for (Move first : pos.legalMoves()) {
            Position base = pos.kingEscapeBase(first);
            if (base == null) continue;
            for (Move second : base.legalMoves()) {
                if (!base.isKingMove(second)) continue;
                Position end = base.play(second);
                pairs.add(new Object[]{-Evaluator.evaluate(end), new Escape(first, second)});
            }
        }
        if (pairs.isEmpty()) return Optional.empty();
        pairs.sort(Comparator.comparingInt((Object[] a) -> -(Integer) a[0]));
        return Optional.of((Escape) pairs.get(rnd.nextInt(Math.min(3, pairs.size())))[1]);
    }
}
