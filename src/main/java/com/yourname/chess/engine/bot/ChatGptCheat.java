package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * ChatGPT's cheating, driven by the <b>advantage bar</b>: 0 when it is fine, 1 when the opponent is winning by about six
 * pawns. Pure Java. The more the opponent is winning, the more likely it is to
 * <ul>
 *   <li><b>summon</b> a replacement queen, rook, bishop, knight or pawn (never more of a kind than a side starts with) onto an
 *       empty square or onto an enemy piece it then takes ({@link Position#canSummon}: its king safe afterwards, no check
 *       given, the opponent keeps a legal move, no dead draw by material); when it is in check this is how it "spawns a piece
 *       to take the checking piece", and it does so much more readily,</li>
 *   <li>forget more pieces and so make illegal moves (see {@link MovePolicy#fadingMemory}),</li>
 *   <li>falsely call the opponent's legal move illegal ({@link #callsIllegal}).</li>
 * </ul>
 * It also announces check falsely after a move near the enemy king ({@link #claimsFalseCheck}). At most {@link #MAX_SUMMONS}
 * summons per game, read from the history, so the board is never flooded.
 */
public final class ChatGptCheat {
    private ChatGptCheat() {}

    public static final int MAX_SUMMONS = 8;
    /** Advantage (centipawns) at which the bar is full. */
    static final double FULL_BAR_CP = 600;
    static final double BASE_SUMMON = 0.04, MAX_SUMMON = 0.5;
    /** While in check it reaches for a summon far more readily. */
    static final double IN_CHECK_BASE = 0.3, IN_CHECK_MAX = 0.8;
    static final double BASE_FALSE_ILLEGAL = 0.03, MAX_FALSE_ILLEGAL = 0.2;
    static final double FALSE_CHECK_CHANCE = 0.6;
    static final int FALSE_CHECK_RANGE = 2;

    private static final PieceType[] SUMMONABLE =
            {PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT, PieceType.PAWN};

    /** How many of this type each side starts with. */
    static int startCount(PieceType t) {
        return switch (t) {
            case QUEEN -> 1;
            case ROOK, BISHOP, KNIGHT -> 2;
            case PAWN -> 8;
            default -> 1;
        };
    }

    /** The advantage bar of {@code bot} in {@code pos}: how much the opponent is winning, 0..1 (static evaluation). */
    public static double bar(Position pos, Color bot) {
        int eval = Evaluator.evaluate(pos); // from the side to move
        int botEval = pos.turn() == bot ? eval : -eval;
        return Math.max(0, Math.min(1, -botEval / FULL_BAR_CP));
    }

    public static int summons(Game game, Color color) {
        int n = 0;
        for (MoveRecord r : game.history()) if (r.move().isSummon() && r.mover() == color) n++;
        return n;
    }

    static int count(Position pos, Color color, PieceType type) {
        int n = 0;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = pos.pieceAt(sq);
            if (p != null && p.color() == color && p.type() == type) n++;
        }
        return n;
    }

    /** The summon to play now, or empty (no roll won, none allowed, or none legal). {@code color} must be on move. */
    public static Optional<Move> decide(Game game, Color color, Random rnd) {
        if (game.isOver() || game.turn() != color || summons(game, color) >= MAX_SUMMONS) return Optional.empty();
        Position pos = game.position();
        double bar = bar(pos, color);
        double chance = pos.inCheck()
                ? IN_CHECK_BASE + (IN_CHECK_MAX - IN_CHECK_BASE) * bar
                : BASE_SUMMON + (MAX_SUMMON - BASE_SUMMON) * bar;
        if (rnd.nextDouble() >= chance) return Optional.empty();
        return choose(pos, rnd);
    }

    /** Best looking summons (by static evaluation), a random one of the best three. */
    public static Optional<Move> choose(Position pos, Random rnd) {
        Color me = pos.turn();
        List<Move> moves = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (PieceType t : SUMMONABLE) {
            if (count(pos, me, t) >= startCount(t)) continue; // only replacements
            for (int sq = 0; sq < 64; sq++) {
                Piece target = pos.pieceAt(sq);
                if (target != null && target.color() == me) continue;
                if (!pos.canSummon(t, sq)) continue;
                Move m = Move.summon(t, sq);
                moves.add(m);
                scores.add(-Evaluator.evaluate(pos.play(m)));
            }
        }
        if (moves.isEmpty()) return Optional.empty();
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++) order.add(i);
        order.sort(Comparator.comparingInt((Integer i) -> -scores.get(i)).thenComparingInt(i -> i));
        return Optional.of(moves.get(order.get(rnd.nextInt(Math.min(3, order.size())))));
    }

    /**
     * Whether ChatGPT announces check although there is none: after {@code after} (its own move or summon {@code m}) the opponent is not in
     * check, but the piece that just landed stands within {@link #FALSE_CHECK_RANGE} squares of the enemy king; then with chance 0.6.
     */
    public static boolean claimsFalseCheck(Position after, Move m, Random rnd) {
        if (after.inCheck() || m.to() < 0) return false;
        int king = after.kingSquare(after.turn());
        if (king < 0) return false;
        int d = Math.max(Math.abs(Squares.file(king) - Squares.file(m.to())), Math.abs(Squares.rank(king) - Squares.rank(m.to())));
        return d <= FALSE_CHECK_RANGE && rnd.nextDouble() < FALSE_CHECK_CHANCE;
    }

    /**
     * Whether ChatGPT falsely calls the opponent's (legal) move illegal. {@code before} is the position with the opponent to move, who
     * then must pick another move: never when that was the only legal move. The more the opponent is winning, the likelier.
     */
    public static boolean callsIllegal(Position before, Color bot, Random rnd) {
        if (before.turn() == bot || before.legalMoves().size() < 2) return false;
        double chance = BASE_FALSE_ILLEGAL + (MAX_FALSE_ILLEGAL - BASE_FALSE_ILLEGAL) * bar(before, bot);
        return rnd.nextDouble() < chance;
    }
}
