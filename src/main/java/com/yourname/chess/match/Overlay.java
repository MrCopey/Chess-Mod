package com.yourname.chess.match;

import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Decides which squares get a coloured highlight, and which colour, for one viewer. Pure logic (no
 * Minecraft types) so it is tested here; the Minecraft side only maps each {@link Mark} to a block.
 *
 * <p>Two kinds of marks:
 * <ul>
 *   <li>Public, same for everybody: where the last move came from and went to, and a king in check.</li>
 *   <li>Private, only for the player who has a piece selected: the selected square and where it can go.
 *       Nobody else ever receives these, so opponents cannot see what you are considering.</li>
 * </ul>
 * If two marks land on one square the more important one wins:
 * selected, capture, move, check, last-move-to, last-move-from.
 */
public final class Overlay {
    private Overlay() {}

    public enum Mark { SELECTED, CAPTURE, MOVE, PREMOVE, CHECK, LAST_TO, LAST_FROM }

    /**
     * The marks for a player who is queueing premoves (it is not their turn): their selected square and its target
     * squares (as normal moves), every square of their queued premoves, then the public marks. Private to that player.
     *
     * @param selected the square selected on the board as it will be after the queue, or null
     * @param targets  the squares the selected piece may be premoved to
     * @param queued   the from and to squares of every queued premove
     */
    public static Map<Integer, Mark> planPremove(Game game, Integer selected, Collection<Integer> targets,
                                                 Collection<Integer> queued) {
        Map<Integer, Mark> out = new LinkedHashMap<>();
        if (selected != null) {
            out.put(selected, Mark.SELECTED);
            for (int t : targets) out.putIfAbsent(t, Mark.MOVE);
        }
        for (int q : queued) out.putIfAbsent(q, Mark.PREMOVE);
        addPublic(game, out);
        return out;
    }

    /** Crazy House: the squares where the piece the viewer holds may be dropped (green), then the public marks. */
    public static Map<Integer, Mark> planDrops(Game game, Collection<Integer> dropSquares) {
        Map<Integer, Mark> out = new LinkedHashMap<>();
        for (int sq : dropSquares) out.put(sq, Mark.MOVE);
        addPublic(game, out);
        return out;
    }

    /**
     * @param selected the square the viewer has selected, or null. Only pass the viewer's own selection.
     */
    public static Map<Integer, Mark> plan(Game game, Integer selected) {
        Map<Integer, Mark> out = new LinkedHashMap<>();

        if (selected != null && !game.isOver()) {
            out.put(selected, Mark.SELECTED);
            for (Move m : game.legalMovesFrom(selected)) {
                boolean capture = game.position().capturedPiece(m) != null;
                if (capture) out.put(m.to(), Mark.CAPTURE);
                else out.putIfAbsent(m.to(), Mark.MOVE);
            }
        }

        addPublic(game, out);
        return out;
    }

    private static void addPublic(Game game, Map<Integer, Mark> out) {
        if (game.showsCheck()) {
            int king = game.position().kingSquare(game.turn());
            if (king >= 0) out.putIfAbsent(king, Mark.CHECK);
        }

        game.lastMove().ifPresent(r -> {
            if (r.move().isPass()) return;
            out.putIfAbsent(r.move().to(), Mark.LAST_TO);
            if (!r.move().isDrop()) out.putIfAbsent(r.move().from(), Mark.LAST_FROM);
        });
    }
}
