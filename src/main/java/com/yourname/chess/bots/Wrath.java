package com.yourname.chess.bots;

import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The stalemate sequence of a hostile bot, as a plain timeline the Minecraft side plays back tick by tick:
 * silence (one "..." in chat), a laser at every piece on the board, a laser at each human player, and then
 * that player is removed from the match. It happens after the game is already over, so it cannot affect play.
 */
public final class Wrath {
    private Wrath() {}

    public enum Kind { SILENCE, CHAT, LASER_PIECE, LASER_PLAYER, KICK }

    /** @param tick ticks after the sequence starts; {@code square} for LASER_PIECE; {@code player} for LASER_PLAYER and KICK. */
    public record Step(int tick, Kind kind, int square, UUID player, String text) {}

    public static final int SILENCE_TICKS = 50;      // "completely silent for a couple of seconds"
    public static final int TICKS_PER_PIECE = 6;
    public static final int GAP_BEFORE_PLAYERS = 25;
    public static final int TICKS_BETWEEN_PLAYERS = 40;
    public static final int LASER_TO_KICK_TICKS = 14;

    /**
     * @param finalPosition the stalemated position (the pieces that get lasered)
     * @param humans        the human players of the match, in order
     */
    public static List<Step> plan(Position finalPosition, List<UUID> humans) {
        List<Step> steps = new ArrayList<>();
        steps.add(new Step(0, Kind.CHAT, -1, null, "..."));
        int t = SILENCE_TICKS;
        // Every piece, one at a time. Kings last (they are the dramatic ones), otherwise a1..h8.
        List<Integer> squares = new ArrayList<>();
        List<Integer> kings = new ArrayList<>();
        for (int sq = 0; sq < 64; sq++) {
            var p = finalPosition.pieceAt(sq);
            if (p == null) continue;
            (p.type() == com.yourname.chess.engine.PieceType.KING ? kings : squares).add(sq);
        }
        squares.addAll(kings);
        for (int sq : squares) {
            steps.add(new Step(t, Kind.LASER_PIECE, sq, null, null));
            t += TICKS_PER_PIECE;
        }
        t += GAP_BEFORE_PLAYERS;
        for (UUID u : humans) {
            steps.add(new Step(t, Kind.LASER_PLAYER, -1, u, null));
            steps.add(new Step(t + LASER_TO_KICK_TICKS, Kind.KICK, -1, u, null));
            t += TICKS_BETWEEN_PLAYERS;
        }
        return steps;
    }
}
