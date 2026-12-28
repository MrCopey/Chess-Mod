package com.yourname.chess.engine.bot;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * How a bot <em>chooses</em> its move, separate from how strong it is ({@link BotLevel}) and from what it says.
 * A policy never plays an illegal move: every move it returns is taken from {@link Position#legalMoves()}, or it
 * hands the decision back to the engine. One policy per bot, chosen in the profile ({@code style.policy}).
 *
 * <p>{@link #decide} is cheap (no search). It answers with a {@link Choice}:
 * <ul>
 *   <li>{@link Choice.Direct}: the move is already chosen (random, king-only, pawn-first, avoid-captures, copy),</li>
 *   <li>{@link Choice.Engine}: search normally at the bot's own level,</li>
 *   <li>{@link Choice.EngineAtElo}: search at another strength for this move (a lucky good move, a 6 on the dice),</li>
 *   <li>{@link Choice.Weakest}: pick one of the worst moves a short search finds (a bad roll),</li>
 *   <li>{@link Choice.View}: search a position with some of the opponent's pieces hidden (limited view).</li>
 * </ul>
 * {@link ChessBot} turns every {@code Choice} into a move; any searching still goes through the 5 second limit.
 * Pure Java, no Minecraft types.
 */
public record MovePolicy(Kind kind, double luckChance, int luckElo, double diceChance,
                         double randomPromotionChance, double missChance) {

    public enum Kind {
        ENGINE("engine"), RANDOM("random"), KING_ONLY("king-only"), PAWN_FIRST("pawn-first"),
        AVOID_CAPTURES("avoid-captures"), COPY_OPPONENT("copy-opponent"), DICE("dice"), LIMITED_VIEW("limited-view"),
        FADING_MEMORY("fading-memory");

        public final String id;

        Kind(String id) {
            this.id = id;
        }

        /** Parses a profile value; null or blank means {@link #ENGINE}. */
        public static Kind parse(String text) {
            if (text == null || text.isBlank()) return ENGINE;
            String t = text.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            for (Kind k : values()) if (k.id.equals(t)) return k;
            throw new IllegalArgumentException("unknown move policy '" + text + "'");
        }
    }

    /** What to do for one move. */
    public sealed interface Choice permits Choice.Direct, Choice.Engine, Choice.EngineAtElo, Choice.Weakest, Choice.View {
        /** Search normally at the bot's own level. */
        Engine ENGINE = new Engine();

        record Direct(Move move) implements Choice {}

        record Engine() implements Choice {}

        record EngineAtElo(int elo) implements Choice {}

        /** One of the {@code among} lowest-rated legal moves (by a short search). */
        record Weakest(int among) implements Choice {}

        /** Search {@code seen} (the real position with some opposing pieces hidden); {@code fallback} if that fails. */
        record View(Position seen, Move fallback, boolean allowIllegal) implements Choice {
            public View(Position seen, Move fallback) {
                this(seen, fallback, false);
            }
        }
    }

    /** Plain engine play: no policy, no luck. */
    public static final MovePolicy ENGINE_ONLY = new MovePolicy(Kind.ENGINE, 0, 1800, 0.4, 0, 0.15);

    /** Values the profile gives: chances are clamped to 0..1 and {@code luckElo} to the engine's Elo range. */
    public static MovePolicy of(Kind kind, double luckChance, int luckElo, double diceChance,
                                double randomPromotionChance, double missChance) {
        return new MovePolicy(kind, clamp01(luckChance), BotLevel.clamp(luckElo), clamp01(diceChance),
                clamp01(randomPromotionChance), clamp01(missChance));
    }

    private static double clamp01(double v) {
        return Math.max(0, Math.min(1, v));
    }

    /**
     * True when this policy normally ends in a plain engine search at the bot's own level, so preparing replies
     * while the player thinks pays off (see {@link BotThinker}). The default of the profile's {@code calculates}.
     */
    public boolean canPrepare() {
        return kind == Kind.ENGINE || kind == Kind.DICE;
    }

    // ---------------------------------------------------------------- deciding

    /**
     * @param pos     the position the bot is to move in
     * @param history every move of the game so far (UCI), the last one being the opponent's move just made
     */
    public Choice decide(Position pos, List<String> history, Random rnd) {
        if (kind == Kind.ENGINE && luckChance <= 0) return Choice.ENGINE; // the common case costs nothing
        List<Move> legal = pos.legalMoves();
        if (legal.isEmpty()) return Choice.ENGINE; // game over: the caller deals with "no move"
        if (kind != Kind.ENGINE && legal.size() == 1) return new Choice.Direct(legal.get(0));
        if (luckChance > 0 && rnd.nextDouble() < luckChance) return new Choice.EngineAtElo(luckElo);
        return switch (kind) {
            case ENGINE -> Choice.ENGINE;
            case RANDOM -> new Choice.Direct(pick(legal, rnd));
            case KING_ONLY -> new Choice.Direct(kingOnly(pos, legal, rnd));
            case PAWN_FIRST -> new Choice.Direct(pawnFirst(pos, legal, rnd));
            case AVOID_CAPTURES -> new Choice.Direct(cautious(pos, legal, rnd));
            case COPY_OPPONENT -> copy(pos, legal, history, rnd);
            case DICE -> dice(rnd);
            case LIMITED_VIEW -> limitedView(pos, legal, history, rnd);
            case FADING_MEMORY -> fadingMemory(pos, legal, rnd);
        };
    }

    private static Move pick(List<Move> moves, Random rnd) {
        return moves.get(rnd.nextInt(moves.size()));
    }

    // ---------------------------------------------------------------- king-only

    /** A random king move (castling included) if there is one; otherwise it has to move something else. */
    static Move kingOnly(Position pos, List<Move> legal, Random rnd) {
        List<Move> king = new ArrayList<>();
        for (Move m : legal) if (pos.pieceAt(m.from()).type() == PieceType.KING) king.add(m);
        return pick(king.isEmpty() ? legal : king, rnd);
    }

    // ---------------------------------------------------------------- pawn-first

    /**
     * Promotes whenever it can (usually to a queen, to a random piece with {@code randomPromotionChance}), otherwise
     * moves a pawn, favouring the most advanced ones, otherwise any move.
     */
    Move pawnFirst(Position pos, List<Move> legal, Random rnd) {
        List<Move> promos = new ArrayList<>();
        List<Move> queenPromos = new ArrayList<>();
        List<Move> pawns = new ArrayList<>();
        for (Move m : legal) {
            if (m.promotion() != null) {
                promos.add(m);
                if (m.promotion() == PieceType.QUEEN) queenPromos.add(m);
            } else if (pos.pieceAt(m.from()).type() == PieceType.PAWN) {
                pawns.add(m);
            }
        }
        if (!promos.isEmpty()) {
            if (rnd.nextDouble() < randomPromotionChance || queenPromos.isEmpty()) return pick(promos, rnd);
            return pick(queenPromos, rnd);
        }
        if (pawns.isEmpty()) return pick(legal, rnd);
        Color me = pos.turn();
        double total = 0;
        double[] w = new double[pawns.size()];
        for (int i = 0; i < w.length; i++) {
            int r = Squares.rank(pawns.get(i).to());
            int advance = me == Color.WHITE ? r : 7 - r; // 2..6 for a pawn that has moved
            w[i] = (advance + 1) * (advance + 1);
            total += w[i];
        }
        double x = rnd.nextDouble() * total;
        for (int i = 0; i < w.length; i++) {
            x -= w[i];
            if (x <= 0) return pawns.get(i);
        }
        return pawns.get(pawns.size() - 1);
    }

    // ---------------------------------------------------------------- avoid-captures (The Coward)

    private static final int[] VALUE = {1, 3, 3, 5, 9, 0}; // by PieceType ordinal

    /**
     * Scores every legal move for safety and takes the best: it dislikes captures, dislikes leaving a piece attacked
     * (less so when the piece is defended), likes retreating, castling and a little development. One ply only, no
     * search, so it is cautious rather than clever.
     */
    static Move cautious(Position pos, List<Move> legal, Random rnd) {
        Color me = pos.turn();
        Color them = me.opposite();
        double best = Double.NEGATIVE_INFINITY;
        List<Move> top = new ArrayList<>();
        for (Move m : legal) {
            Position next = pos.play(m);
            Piece mover = pos.pieceAt(m.from());
            double score = 0;
            if (pos.capturedPiece(m) != null) score -= 40;
            double risk = 0;
            for (int sq = 0; sq < 64; sq++) {
                Piece p = next.pieceAt(sq);
                if (p == null || p.color() != me || p.type() == PieceType.KING) continue;
                if (!next.isAttacked(sq, them)) continue;
                int v = VALUE[p.type().ordinal()];
                risk += next.isAttacked(sq, me) ? v * 0.4 : v;
            }
            score -= risk * 10;
            if (pos.isCastling(m)) score += 12;
            else if (mover.type() == PieceType.KING) score -= 4;
            int back = me == Color.WHITE ? Squares.rank(m.from()) - Squares.rank(m.to())
                    : Squares.rank(m.to()) - Squares.rank(m.from());
            if (mover.type() != PieceType.PAWN && back > 0) score += 2 * back + (mover.type() == PieceType.QUEEN ? 3 : 0);
            if (mover.type() == PieceType.PAWN && m.promotion() == null) score += 1;
            if ((mover.type() == PieceType.KNIGHT || mover.type() == PieceType.BISHOP)
                    && Squares.rank(m.from()) == (me == Color.WHITE ? 0 : 7)) score += 2;
            score += rnd.nextDouble() * 0.5; // breaks ties; never outweighs a real difference
            if (score > best + 1e-9) {
                best = score;
                top.clear();
                top.add(m);
            } else if (Math.abs(score - best) <= 1e-9) {
                top.add(m);
            }
        }
        return pick(top, rnd);
    }

    // ---------------------------------------------------------------- copy-opponent

    /**
     * Mirrors the opponent's last move (same file, rank flipped) when that is legal; else any move of the same kind of
     * piece that goes the mirrored way; else a normal engine move.
     */
    static Choice copy(Position pos, List<Move> legal, List<String> history, Random rnd) {
        if (history.isEmpty()) return Choice.ENGINE;
        Move last;
        try {
            last = Move.fromUci(history.get(history.size() - 1));
        } catch (IllegalArgumentException e) {
            return Choice.ENGINE;
        }
        if (last.isDrop() || last.isPass() || last.isTeleport() || last.isExplosion() || last.isIllegal() || last.isTrade()) return Choice.ENGINE; // a placed or teleported piece or a pass cannot be copied
        Move mirror = new Move(flip(last.from()), flip(last.to()), last.promotion());
        if (legal.contains(mirror)) return new Choice.Direct(mirror);

        Piece moved = pos.pieceAt(last.to());
        PieceType type = last.promotion() != null ? PieceType.PAWN : moved == null ? null : moved.type();
        if (type == null) return Choice.ENGINE;
        int dx = Squares.file(last.to()) - Squares.file(last.from());
        int dy = Squares.rank(last.to()) - Squares.rank(last.from());
        List<Move> similar = new ArrayList<>();
        for (Move m : legal) {
            if (pos.pieceAt(m.from()).type() != type) continue;
            if (Squares.file(m.to()) - Squares.file(m.from()) == dx
                    && Squares.rank(m.to()) - Squares.rank(m.from()) == -dy
                    && m.promotion() == last.promotion()) {
                similar.add(m);
            }
        }
        if (!similar.isEmpty()) return new Choice.Direct(pick(similar, rnd));
        return Choice.ENGINE;
    }

    private static int flip(int sq) {
        return Squares.of(Squares.file(sq), 7 - Squares.rank(sq));
    }

    // ---------------------------------------------------------------- dice (The Gambler)

    /** Sometimes rolls a die: 1-3 a terrible move, 4-5 a normal one, 6 a very strong one. */
    Choice dice(Random rnd) {
        if (rnd.nextDouble() >= diceChance) return Choice.ENGINE;
        int roll = 1 + rnd.nextInt(6);
        if (roll <= 3) return new Choice.Weakest(4);
        if (roll <= 5) return Choice.ENGINE;
        return new Choice.EngineAtElo(BotLevel.MAX_ELO);
    }

    // ---------------------------------------------------------------- limited view

    /** Opposing pieces within this many squares of one of the bot's own pieces are heard; the rest are not. */
    static final int HEARING_RANGE = 2;

    Choice limitedView(Position pos, List<Move> legal, List<String> history, Random rnd) {
        Position seen = hideUnheard(pos, history, rnd, missChance);
        if (seen == pos) return Choice.ENGINE;
        return new Choice.View(seen, pick(legal, rnd));
    }

    /** ChatGPT's piece memory: chance to forget a piece grows with every capture and with how well the opponent is doing. */
    static final double FORGET_PER_CAPTURE = 0.025;
    static final double FORGET_PER_ADVANTAGE = 0.2;
    static final double FORGET_MAX = 0.6;

    /** Chance that each non-king piece is forgotten this turn: {@code missChance} + more for every capture + more as the opponent wins. */
    public double forgetChance(Position pos) {
        int pieces = 0;
        for (int sq = 0; sq < 64; sq++) if (pos.pieceAt(sq) != null) pieces++;
        int captured = Math.max(0, 32 - pieces);
        double bar = ChatGptCheat.bar(pos, pos.turn());
        return Math.min(FORGET_MAX, missChance + FORGET_PER_CAPTURE * captured + FORGET_PER_ADVANTAGE * bar);
    }

    /**
     * Fading memory (ChatGPT): every piece except the kings is forgotten with {@link #forgetChance}; the engine then searches the
     * board it still remembers. The move it finds may not be legal on the real board (it slides through a forgotten piece, lands
     * on a forgotten piece of its own, ignores a forgotten checker); {@link Choice.View#allowIllegal} lets {@link ChessBot} play
     * it as an illegal move when {@link Position#canPlayIllegal} allows, otherwise a random legal move is played.
     */
    Choice fadingMemory(Position pos, List<Move> legal, Random rnd) {
        double p = forgetChance(pos);
        boolean[] hidden = new boolean[64];
        boolean any = false;
        for (int sq = 0; sq < 64; sq++) {
            Piece piece = pos.pieceAt(sq);
            if (piece == null || piece.type() == PieceType.KING) continue;
            if (rnd.nextDouble() < p) {
                hidden[sq] = true;
                any = true;
            }
        }
        if (!any) return Choice.ENGINE;
        Position seen = without(pos, hidden);
        if (seen == pos) return Choice.ENGINE;
        return new Choice.View(seen, pick(legal, rnd), true);
    }

    /**
     * The position as the bot "hears" it: the opponent's king, the piece that just moved and every piece near one of
     * its own pieces are known (each of the near ones missed with chance {@code miss}); all other opposing pieces are
     * gone. Returns {@code pos} itself when nothing is hidden or the hiding would make an impossible position.
     */
    public static Position hideUnheard(Position pos, List<String> history, Random rnd, double miss) {
        Color me = pos.turn();
        Color them = me.opposite();
        int heard = -1;
        if (!history.isEmpty()) {
            try {
                heard = Move.fromUci(history.get(history.size() - 1)).to(); // a drop's square is heard too
            } catch (IllegalArgumentException ignored) {
                // no last move to hear
            }
        }
        boolean[] hidden = new boolean[64];
        boolean any = false;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = pos.pieceAt(sq);
            if (p == null || p.color() != them || p.type() == PieceType.KING || sq == heard) continue;
            if (!nearOwn(pos, sq, me) || rnd.nextDouble() < miss) {
                hidden[sq] = true;
                any = true;
            }
        }
        if (!any) return pos;
        return without(pos, hidden);
    }

    /** {@code pos} with the flagged squares emptied; {@code pos} itself when that would be an impossible position. */
    static Position without(Position pos, boolean[] hidden) {
        Color them = pos.turn().opposite();
        String[] parts = pos.toFen().split(" ");
        StringBuilder placement = new StringBuilder();
        for (int rank = 7; rank >= 0; rank--) {
            int empty = 0;
            for (int file = 0; file < 8; file++) {
                int sq = Squares.of(file, rank);
                Piece p = hidden[sq] ? null : pos.pieceAt(sq);
                if (p == null) {
                    empty++;
                } else {
                    if (empty > 0) placement.append(empty);
                    empty = 0;
                    placement.append(p.fenChar());
                }
            }
            if (empty > 0) placement.append(empty);
            if (rank > 0) placement.append('/');
        }
        parts[0] = placement.toString();
        Position seen;
        try {
            seen = Position.fromFen(String.join(" ", parts));
        } catch (RuntimeException e) {
            return pos;
        }
        // Hiding a blocker can leave the opponent's king attacked while it is our turn: impossible, so look properly.
        if (seen.inCheck(them) || seen.legalMoves().isEmpty()) return pos;
        return seen;
    }

    private static boolean nearOwn(Position pos, int sq, Color me) {
        int f = Squares.file(sq), r = Squares.rank(sq);
        for (int q = 0; q < 64; q++) {
            Piece p = pos.pieceAt(q);
            if (p == null || p.color() != me) continue;
            if (Math.max(Math.abs(Squares.file(q) - f), Math.abs(Squares.rank(q) - r)) <= HEARING_RANGE) return true;
        }
        return false;
    }
}
