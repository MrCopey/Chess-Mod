package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

/**
 * Marloww's ability "Illegal moves": <b>every turn</b> he plays an illegal move with one of his pieces (jumping, the wrong
 * direction, onto one of his own pieces, anywhere on the board), except that his <b>king always moves normally</b>. Pure Java.
 * The rules live in {@link Position#canPlayIllegal} (own king safe afterwards, no king ever taken, no stalemate, no dead draw,
 * no pawn on a back rank, and the move must really be illegal) and {@link Game#illegalMove}; the game stores it as an
 * {@code I:e2e6} history entry. This class only decides <i>which</i> move to play. It never searches: Marloww plays like an
 * 800 Elo player, so he looks at a handful of random candidates and usually, but not always, picks the best looking one.
 * <p>
 * He never plays an ordinary move with any piece but the king. If he has neither an illegal move nor a king move, {@link #decide}
 * returns empty and the caller lets the profile's fallback policy move (a random legal move), so a match can never get stuck.
 */
public final class IllegalPlay {
    private IllegalPlay() {}

    /** Default chance per turn that he moves his king (a normal, legal king move) when it can move. */
    public static final double DEFAULT_KING_CHANCE = 0.2;
    /** Default chance that he picks the best looking of his candidates instead of a random one. */
    public static final double DEFAULT_BEST_CHANCE = 0.4;
    /** How many candidate illegal moves he looks at per turn. */
    static final int SAMPLE = 10;

    /**
     * The move to play now, or empty (see class comment). Needs {@code color} to be on move. Either a legal king move (with
     * probability {@code kingChance}, or when no illegal move exists) or an illegal move from {@link #choose}.
     */
    public static Optional<Move> decide(Game game, Color color, double kingChance, double bestChance, Random rnd) {
        if (game.isOver() || game.turn() != color) return Optional.empty();
        Position pos = game.position();
        List<Move> kingMoves = kingMoves(pos);
        if (!kingMoves.isEmpty() && rnd.nextDouble() < kingChance) {
            return Optional.of(kingMoves.get(rnd.nextInt(kingMoves.size())));
        }
        Optional<Move> illegal = choose(pos, bestChance, rnd);
        if (illegal.isPresent()) return illegal;
        if (!kingMoves.isEmpty()) return Optional.of(kingMoves.get(rnd.nextInt(kingMoves.size())));
        return Optional.empty();
    }

    /** The legal moves of the side to move's king (castling included). */
    static List<Move> kingMoves(Position pos) {
        List<Move> out = new ArrayList<>();
        for (Move m : pos.legalMoves()) {
            Piece p = pos.pieceAt(m.from());
            if (p != null && p.type() == PieceType.KING) out.add(m);
        }
        return out;
    }

    /**
     * Picks an illegal move: looks at up to {@link #SAMPLE} random allowed ones, then with chance {@code bestChance} takes the one
     * with the best static evaluation for him, otherwise a random one of them. Empty if there is no allowed illegal move.
     */
    public static Optional<Move> choose(Position pos, double bestChance, Random rnd) {
        Color me = pos.turn();
        List<int[]> pairs = new ArrayList<>();
        for (int from = 0; from < 64; from++) {
            Piece p = pos.pieceAt(from);
            if (p == null || p.color() != me || p.type() == PieceType.KING) continue;
            for (int to = 0; to < 64; to++) if (to != from) pairs.add(new int[]{from, to});
        }
        Collections.shuffle(pairs, rnd);
        Set<Integer> legal = pos.legalPairs();
        List<Move> found = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (int[] pr : pairs) {
            if (found.size() >= SAMPLE) break;
            if (!pos.canPlayIllegal(pr[0], pr[1], legal)) continue;
            Move m = Move.illegal(pr[0], pr[1]);
            found.add(m);
            scores.add(-Evaluator.evaluate(pos.play(m)));
        }
        if (found.isEmpty()) return Optional.empty();
        if (rnd.nextDouble() < bestChance) {
            int best = 0;
            for (int i = 1; i < found.size(); i++) if (scores.get(i) > scores.get(best)) best = i;
            return Optional.of(found.get(best));
        }
        return Optional.of(found.get(rnd.nextInt(found.size())));
    }

    /** True if {@code color} has played an illegal move in this game (used for his one-line announcement and for tests). */
    public static boolean played(Game game, Color color) {
        for (MoveRecord r : game.history()) if (r.move().isIllegal() && r.mover() == color) return true;
        return false;
    }
}
