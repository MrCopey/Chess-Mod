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
 * Enderman's ability "Teleport": <b>once per game</b>, instead of a chess move, move one of its pieces (not the king) to
 * any empty square. Pure Java. The legality lives in {@link Position#canTeleport} (own king safe afterwards, no check
 * given, opponent keeps a legal move, no pawn on a back rank, no dead draw by material) and {@link Game#teleport}; the game
 * stores it as a {@code T:e2e6} history entry, so "once per game" is read from the history and survives a restart. This
 * class only decides <i>whether</i> to use it now and <i>which</i> teleport.
 */
public final class Teleport {
    private Teleport() {}

    /** Static-evaluation slack: a teleport costs a tempo, so it may be a little worse than standing still. */
    static final int TEMPO_SLACK_CP = 30;

    /** True if {@code color} has already teleported a piece in this game. */
    public static boolean used(Game game, Color color) {
        for (MoveRecord r : game.history()) if (r.move().isTeleport() && r.mover() == color) return true;
        return false;
    }

    /**
     * The teleport to play now, or empty. Needs {@code color} to be on move and the ability unused; waits until
     * {@code color} has made {@code minOwnMoves} moves; then each turn it fires with probability {@code chance}.
     */
    public static Optional<Move> decide(Game game, Color color, double chance, int minOwnMoves, Random rnd) {
        if (game.isOver() || game.turn() != color || used(game, color)) return Optional.empty();
        int own = 0;
        for (MoveRecord r : game.history()) if (r.mover() == color) own++;
        if (own < minOwnMoves || rnd.nextDouble() >= chance) return Optional.empty();
        return choose(game.position(), rnd);
    }

    /**
     * Picks a teleport: among all legal ones, the pieces must land on a square that is not hanging (not attacked, or
     * defended) and the position must not be clearly worse than now; random among the best three by static evaluation.
     */
    public static Optional<Move> choose(Position pos, Random rnd) {
        Color me = pos.turn();
        int now = Evaluator.evaluate(pos);
        List<int[]> scored = new ArrayList<>(); // {score, index into moves}
        List<Move> moves = pos.teleportMoves();
        for (int i = 0; i < moves.size(); i++) {
            Move m = moves.get(i);
            Position after = pos.play(m);
            boolean attacked = after.isAttacked(m.to(), me.opposite());
            boolean defended = after.isAttacked(m.to(), me);
            if (attacked && !defended) continue;
            int score = -Evaluator.evaluate(after);
            if (score < now - TEMPO_SLACK_CP) continue;
            scored.add(new int[]{score, i});
        }
        if (scored.isEmpty()) return Optional.empty();
        scored.sort(Comparator.comparingInt((int[] a) -> -a[0]).thenComparingInt(a -> a[1]));
        return Optional.of(moves.get(scored.get(rnd.nextInt(Math.min(3, scored.size())))[1]));
    }
}
