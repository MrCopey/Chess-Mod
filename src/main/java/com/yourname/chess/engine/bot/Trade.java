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
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * The Villager's ability "Trading". Instead of a move he may <b>offer a trade</b>: "your rook for his bishop", "your queen for two
 * pawns", "your knight for absolutely nothing". The player says accept or decline. On accept the player's piece and the pieces he
 * offers leave the board (his turn is used up); on decline, or when the offer runs out, nothing happens and he plays a normal move.
 * Pure Java. This class only decides <i>which</i> trade to offer and how to word it; the rules (kings never go, nobody is left in
 * check, the opponent keeps a legal move, no dead draw) are in {@link Position#canTrade}, and the answer is the player's, in the
 * Minecraft layer. The offers are deliberately random and often lopsided: he is a bad trader.
 */
public final class Trade {
    private Trade() {}

    /** Default chance per turn that he offers a trade once he has made {@code minMoves} moves. */
    public static final double DEFAULT_CHANCE = 0.12;
    public static final int DEFAULT_MIN_MOVES = 4;
    /** Most offers per game (accepted or not), so he cannot nag all game. */
    public static final int MAX_OFFERS = 4;
    /** Attempts to find a trade the rules allow. */
    static final int ATTEMPTS = 40;

    /**
     * The trade to offer now, or empty. Needs {@code color} (the Villager) to be on move and to have made {@code minMoves} moves;
     * then with probability {@code chance} a random allowed trade is returned. Never searches.
     */
    public static Optional<Move> decide(Game game, Color color, double chance, int minMoves, Random rnd) {
        if (game.isOver() || game.turn() != color) return Optional.empty();
        int own = 0;
        for (MoveRecord r : game.history()) if (r.mover() == color) own++;
        if (own < minMoves || rnd.nextDouble() >= chance) return Optional.empty();
        return offer(game.position(), rnd);
    }

    /**
     * A random trade the rules allow: one of the player's pieces (not the king) for none of his own (20%), one of his own (60%) or two
     * of his pawns (20%, one piece if he has fewer than two pawns). Empty if no random try is allowed.
     */
    public static Optional<Move> offer(Position pos, Random rnd) {
        Color me = pos.turn();
        List<Integer> theirs = new ArrayList<>();
        List<Integer> mine = new ArrayList<>();
        List<Integer> minePawns = new ArrayList<>();
        for (int sq = 0; sq < 64; sq++) {
            Piece p = pos.pieceAt(sq);
            if (p == null || p.type() == PieceType.KING) continue;
            if (p.color() == me) {
                mine.add(sq);
                if (p.type() == PieceType.PAWN) minePawns.add(sq);
            } else {
                theirs.add(sq);
            }
        }
        if (theirs.isEmpty()) return Optional.empty();
        for (int i = 0; i < ATTEMPTS; i++) {
            int give = theirs.get(rnd.nextInt(theirs.size()));
            double roll = rnd.nextDouble();
            Move m;
            if (roll < 0.2 || mine.isEmpty()) {
                m = Move.trade(give, -1, -1);
            } else if (roll < 0.8 || minePawns.size() < 2) {
                m = Move.trade(give, mine.get(rnd.nextInt(mine.size())), -1);
            } else {
                int a = minePawns.get(rnd.nextInt(minePawns.size()));
                int b = a;
                while (b == a) b = minePawns.get(rnd.nextInt(minePawns.size()));
                m = Move.trade(give, a, b);
            }
            if (pos.canTrade(m)) return Optional.of(m);
        }
        return Optional.empty();
    }

    /** The offer in the Villager's words, from the player's point of view: {@code your rook on d5 for his bishop on e7}. */
    public static String describe(Position pos, Move m) {
        StringBuilder sb = new StringBuilder("your ").append(name(pos, m.from())).append(" for ");
        List<Integer> own = m.tradeOwn();
        if (own.isEmpty()) return sb.append("absolutely nothing").toString();
        for (int i = 0; i < own.size(); i++) {
            if (i > 0) sb.append(" and ");
            sb.append("his ").append(name(pos, own.get(i)));
        }
        return sb.toString();
    }

    /** What happened after the player said yes, for the chat: {@code Your rook on d5 and his bishop on e7 left the board.} */
    public static String done(Position before, Move m) {
        StringBuilder sb = new StringBuilder("The player's ").append(name(before, m.from()));
        for (int sq : m.tradeOwn()) sb.append(" and his ").append(name(before, sq));
        return sb.append(m.tradeOwn().size() > 0 ? " left the board." : " left the board for nothing.").toString();
    }

    private static String name(Position pos, int sq) {
        Piece p = pos.pieceAt(sq);
        return (p == null ? "piece" : p.type().name().toLowerCase(java.util.Locale.ROOT)) + " on " + Squares.name(sq);
    }
}
