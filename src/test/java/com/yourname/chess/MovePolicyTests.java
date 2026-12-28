package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.bots.BotRoster;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.BotThinker;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.MovePolicy;
import com.yourname.chess.engine.bot.MovePolicy.Choice;
import com.yourname.chess.engine.bot.MovePolicy.Kind;
import com.yourname.chess.engine.bot.RootBias;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Tests for the move-policy layer (random, king-only, pawn-first, avoid-captures, copy-opponent, dice, limited view,
 * luck) and for the ten profiles that use it. Plain Java, run from the src root like the other test classes.
 */
public final class MovePolicyTests {
    private static int passed, failed;

    static final String KIWIPETE = "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1";

    static void run(String name, Runnable r) {
        try {
            r.run();
            passed++;
            System.out.println("  ok   " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL " + name + ": " + t);
            t.printStackTrace(System.out);
        }
    }

    static void yes(boolean c, String m) {
        if (!c) throw new AssertionError(m);
    }

    static void eq(Object a, Object b, String m) {
        if (!Objects.equals(a, b)) throw new AssertionError(m + ": expected " + a + " but got " + b);
    }

    static MovePolicy policy(Kind k) {
        return MovePolicy.of(k, 0, 1800, 0.4, 0, 0.15);
    }

    static MovePolicy policy(Kind k, double luck, int luckElo, double dice, double promo, double miss) {
        return MovePolicy.of(k, luck, luckElo, dice, promo, miss);
    }

    static Position pos(String fen) {
        return Position.fromFen(fen);
    }

    /** The move a direct policy picks (fails the test if it wants a search). */
    static Move direct(MovePolicy p, Position pos, List<String> history, Random rnd) {
        Choice c = p.decide(pos, history, rnd);
        if (!(c instanceof Choice.Direct d)) throw new AssertionError("expected a direct move but got " + c);
        return d.move();
    }

    static BotRoster roster() {
        Path base = Path.of("src/main/resources/data/chess/bots");
        return BotRoster.load(p -> {
            try {
                return Files.exists(base.resolve(p)) ? Files.readString(base.resolve(p)) : null;
            } catch (Exception e) {
                return null;
            }
        });
    }

    static ThreadPoolExecutor pool() {
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "test-policy");
            t.setDaemon(true);
            return t;
        });
    }

    static final BotLevel QUICK = new BotLevel(1200, 3, true, 0, 0, 0, 500, 5_000);

    public static void main(String[] args) {
        // ------------------------------------------------------------ parsing and profiles
        run("policy names parse; unknown names are rejected; blank means engine", () -> {
            eq(Kind.ENGINE, Kind.parse(null), "null");
            eq(Kind.ENGINE, Kind.parse(" "), "blank");
            eq(Kind.KING_ONLY, Kind.parse("king-only"), "king-only");
            eq(Kind.COPY_OPPONENT, Kind.parse("Copy_Opponent"), "case and underscore");
            eq(Kind.LIMITED_VIEW, Kind.parse("limited-view"), "limited-view");
            boolean threw = false;
            try {
                Kind.parse("cheat");
            } catch (IllegalArgumentException e) {
                threw = true;
            }
            yes(threw, "unknown policy");
            threw = false;
            try {
                BotProfile.parse("{\"id\":\"x\",\"style\":{\"policy\":\"cheat\"}}");
            } catch (IllegalArgumentException e) {
                threw = true;
            }
            yes(threw, "a profile with an unknown policy is refused (the roster then skips it)");
        });

        run("profile: style numbers are read, clamped, and calculates defaults from the policy", () -> {
            BotProfile p = BotProfile.parse("{\"id\":\"z\",\"style\":{\"policy\":\"random\",\"luckChance\":3,\"luckElo\":99999,"
                    + "\"pawnCaptureBonusCp\":40}}");
            eq(Kind.RANDOM, p.movePolicy().kind(), "kind");
            eq(1.0, p.movePolicy().luckChance(), "chance clamped to 1");
            eq(BotLevel.MAX_ELO, p.movePolicy().luckElo(), "luck Elo clamped");
            eq(40, p.pawnCaptureBonusCp(), "pawn bonus");
            yes(!p.calculates(), "random does not prepare");
            yes(BotProfile.parse("{\"id\":\"e\"}").calculates(), "plain engine prepares");
            yes(BotProfile.parse("{\"id\":\"d\",\"style\":{\"policy\":\"dice\"}}").calculates(), "dice prepares");
            yes(!BotProfile.parse("{\"id\":\"c\",\"style\":{\"policy\":\"copy-opponent\"}}").calculates(), "copy does not");
            yes(!BotProfile.parse("{\"id\":\"v\",\"style\":{\"policy\":\"limited-view\"}}").calculates(), "view does not");
            yes(!BotProfile.parse("{\"id\":\"c\",\"calculates\":false}").calculates(), "explicit false still wins");
            yes(BotProfile.parse("{\"id\":\"c\",\"style\":{\"policy\":\"random\"},\"calculates\":true}").calculates(),
                    "explicit true still wins");
            eq(Kind.ENGINE, BotProfile.parse("{\"id\":\"levy\"}").movePolicy().kind(), "no style means engine");
        });

        run("roster: the ten policy bots load with the right policy and Elo; Evil Levy is unchanged", () -> {
            BotRoster r = roster();
            String[][] expect = {
                    {"mr_random", "random", "500"}, {"zombie", "random", "300"}, {"the_king", "king-only", "100"},
                    {"the_pawn", "pawn-first", "400"}, {"the_coward", "avoid-captures", "900"},
                    {"the_copycat", "copy-opponent", "1200"}, {"the_intern", "engine", "700"},
                    {"the_gambler", "dice", "1500"}, {"villager", "engine", "1000"}, {"stockfish", "engine", "2800"},
                    {"evil_levy", "engine", "2500"}};
            for (String[] e : expect) {
                BotProfile p = r.get(e[0]).orElseThrow(() -> new AssertionError(e[0] + " missing")).profile();
                eq(e[1], p.movePolicy().kind().id, e[0] + " policy");
                eq(Integer.parseInt(e[2]), p.elo(), e[0] + " elo");
                yes(!p.blurb().isBlank(), e[0] + " has a blurb for the menu");
            }
            yes(r.get("zombie").get().profile().movePolicy().luckChance() > 0, "zombie is sometimes lucky");
            yes(r.get("the_intern").get().profile().movePolicy().luckChance() > 0, "intern is sometimes lucky");
            yes(r.get("the_pawn").get().profile().movePolicy().randomPromotionChance() > 0, "pawn promotes randomly sometimes");
            yes(r.get("villager").get().profile().pawnCaptureBonusCp() > 0, "villager loves pawns");
            yes(r.get("evil_levy").get().profile().movePolicy().canPrepare(), "levy still prepares");
            yes(r.get("evil_levy").get().profile().calculates(), "levy still calculates");
            yes(!r.get("mr_random").get().profile().calculates(), "mr random does not calculate");
            yes(!r.get("the_copycat").get().profile().calculates(), "copycat does not prepare");
        });

        run("warden profile: limited view, sometimes lucky, sonic boom, plays only legal moves", () -> {
            BotProfile w = roster().get("warden").orElseThrow(() -> new AssertionError("warden missing")).profile();
            eq("limited-view", w.movePolicy().kind().id, "policy");
            eq(1600, w.elo(), "elo");
            yes(w.has("sonicBoom") && w.movePolicy().luckChance() > 0 && !w.calculates() && !w.blurb().isBlank(), "profile");
            Random rnd = new Random(41);
            ChessBot bot = new ChessBot(BotLevel.forElo(w.elo()), rnd).withPolicy(w.movePolicy());
            for (int g = 0; g < 3; g++) {
                Game game = new Game();
                for (int ply = 0; ply < 40 && !game.isOver(); ply++) {
                    Move m;
                    if (ply % 2 == 0) {
                        m = bot.chooseMoveFor(game.position(), game.historyUci(), 150);
                        yes(game.position().legalMoves().contains(m), "warden move legal: " + m.toUci());
                    } else {
                        List<Move> legal = game.legalMoves();
                        m = legal.get(rnd.nextInt(legal.size()));
                    }
                    game.play(m.from(), m.to(), m.promotion());
                }
            }
        });

        // ------------------------------------------------------------ engine and luck
        run("engine policy without luck always says: plain search (and costs nothing)", () -> {
            Random rnd = new Random(1);
            for (int i = 0; i < 20; i++) {
                eq(Choice.ENGINE, MovePolicy.ENGINE_ONLY.decide(Position.start(), List.of(), rnd), "engine");
            }
        });

        run("luck: chance 1 always asks for a stronger search; chance 0 never does", () -> {
            Random rnd = new Random(2);
            MovePolicy lucky = policy(Kind.RANDOM, 1.0, 1700, 0, 0, 0);
            for (int i = 0; i < 10; i++) {
                Choice c = lucky.decide(Position.start(), List.of(), rnd);
                yes(c instanceof Choice.EngineAtElo e && e.elo() == 1700, "luck gives " + c);
            }
            MovePolicy never = policy(Kind.RANDOM, 0, 1700, 0, 0, 0);
            for (int i = 0; i < 10; i++) yes(never.decide(Position.start(), List.of(), rnd) instanceof Choice.Direct, "no luck");
            // Luck on an engine bot (The Intern): the lucky move is a search at the higher Elo, the rest plain.
            MovePolicy intern = policy(Kind.ENGINE, 0.5, 1800, 0, 0, 0);
            int lucky1 = 0, plain = 0;
            for (int i = 0; i < 400; i++) {
                Choice c = intern.decide(Position.start(), List.of(), rnd);
                if (c instanceof Choice.EngineAtElo) lucky1++;
                else if (c instanceof Choice.Engine) plain++;
                else throw new AssertionError("unexpected " + c);
            }
            yes(lucky1 > 140 && lucky1 < 260 && lucky1 + plain == 400, "about half lucky, got " + lucky1);
        });

        // ------------------------------------------------------------ random and single legal move
        run("random: always a legal move, and it uses many different ones", () -> {
            Random rnd = new Random(3);
            MovePolicy p = policy(Kind.RANDOM);
            Position pos = pos(KIWIPETE);
            java.util.Set<Move> seen = new java.util.HashSet<>();
            for (int i = 0; i < 300; i++) {
                Move m = direct(p, pos, List.of(), rnd);
                yes(pos.legalMoves().contains(m), "legal " + m.toUci());
                seen.add(m);
            }
            yes(seen.size() > 20, "variety: " + seen.size());
        });

        run("a policy bot with a single legal move just plays it (no search, no roll)", () -> {
            // Black king h8 is in check from the rook on h1; Kg6 covers g7 and h7, so Kg8 is the only legal move.
            Position pos = pos("7k/8/6K1/8/8/8/8/7R b - - 0 1");
            List<Move> legal = pos.legalMoves();
            yes(legal.size() == 1, "setup has one legal move, has " + legal.size());
            for (Kind k : Kind.values()) {
                if (k == Kind.ENGINE) continue;
                Choice c = policy(k, 0, 1800, 1.0, 0, 0).decide(pos, List.of("e1e2"), new Random(4));
                yes(c instanceof Choice.Direct d && d.move().equals(legal.get(0)), k + " gave " + c);
            }
        });

        // ------------------------------------------------------------ king-only
        run("king-only: a king move whenever there is one (castling counts), else the only legal moves", () -> {
            Random rnd = new Random(5);
            MovePolicy p = policy(Kind.KING_ONLY);
            Position pos = pos(KIWIPETE);
            boolean castled = false;
            for (int i = 0; i < 300; i++) {
                Move m = direct(p, pos, List.of(), rnd);
                yes(pos.pieceAt(m.from()).type() == PieceType.KING, "king moves only: " + m.toUci());
                yes(pos.legalMoves().contains(m), "legal");
                if (pos.isCastling(m)) castled = true;
            }
            yes(castled, "castling is a king move too");
            // King boxed in but the rook can move: it has to move the rook.
            Position boxed = pos("7k/8/8/8/8/8/5PPP/5RKR w - - 0 1");
            Move m = direct(p, boxed, List.of(), rnd);
            yes(boxed.legalMoves().contains(m), "legal");
            yes(boxed.legalMoves().stream().noneMatch(x -> boxed.pieceAt(x.from()).type() == PieceType.KING),
                    "setup: the king really has no move");
        });

        // ------------------------------------------------------------ pawn-first
        run("pawn-first: promotes when it can (queen by default), otherwise pushes pawns, otherwise anything", () -> {
            Random rnd = new Random(6);
            Position promo = pos("4k3/P6P/8/8/8/8/8/4K3 w - - 0 1");
            MovePolicy plain = policy(Kind.PAWN_FIRST);
            for (int i = 0; i < 50; i++) {
                Move m = direct(plain, promo, List.of(), rnd);
                eq(PieceType.QUEEN, m.promotion(), "queen when not random");
                yes(promo.legalMoves().contains(m), "legal");
            }
            MovePolicy wild = policy(Kind.PAWN_FIRST, 0, 1800, 0, 1.0, 0);
            java.util.Set<PieceType> seen = new java.util.HashSet<>();
            for (int i = 0; i < 200; i++) {
                Move m = direct(wild, promo, List.of(), rnd);
                yes(m.promotion() != null && promo.legalMoves().contains(m), "promotion, legal");
                seen.add(m.promotion());
            }
            eq(4, seen.size(), "random promotion reaches every piece");

            Position start = Position.start();
            for (int i = 0; i < 50; i++) {
                Move m = direct(plain, start, List.of(), rnd);
                eq(PieceType.PAWN, start.pieceAt(m.from()).type(), "a pawn move from the start");
            }
            Position noPawns = pos("4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1");
            Move m = direct(plain, noPawns, List.of(), rnd);
            yes(noPawns.legalMoves().contains(m), "no pawns: any legal move");
        });

        run("pawn-first prefers the most advanced pawn", () -> {
            Random rnd = new Random(7);
            // One pawn on the 6th rank, one on the 2nd: the advanced one should move far more often.
            Position pos = pos("4k3/8/P7/8/8/8/1P6/4K3 w - - 0 1");
            int advanced = 0;
            for (int i = 0; i < 400; i++) {
                Move m = direct(policy(Kind.PAWN_FIRST), pos, List.of(), rnd);
                if (Squares.file(m.from()) == 0) advanced++;
            }
            yes(advanced > 230, "advanced pawn moved " + advanced + " of 400");
        });

        // ------------------------------------------------------------ avoid-captures (The Coward)
        run("avoid-captures: moves a threatened queen to safety instead of leaving it", () -> {
            Random rnd = new Random(8);
            // The white queen on d4 is attacked by the black pawn on e5 (which is defended by d6, so taking it is unsafe).
            Position pos = pos("4k3/8/3p4/4p3/3Q4/8/8/4K3 w - - 0 1");
            for (int i = 0; i < 30; i++) {
                Move m = direct(policy(Kind.AVOID_CAPTURES), pos, List.of(), rnd);
                yes(pos.legalMoves().contains(m), "legal");
                eq(PieceType.QUEEN, pos.pieceAt(m.from()).type(), "the queen is the piece that has to move: " + m.toUci());
                yes(!pos.play(m).isAttacked(m.to(), Color.BLACK), "and it ends on a safe square: " + m.toUci());
            }
        });

        run("avoid-captures: does not take a free pawn when a quiet safe move exists, and never hangs its pieces", () -> {
            Random rnd = new Random(9);
            Position pos = pos("4k3/8/8/3p4/8/8/8/3QK3 w - - 0 1"); // Qxd5 is free and safe, still refused
            int captures = 0;
            for (int i = 0; i < 100; i++) {
                Move m = direct(policy(Kind.AVOID_CAPTURES), pos, List.of(), rnd);
                yes(pos.legalMoves().contains(m), "legal");
                if (pos.capturedPiece(m) != null) captures++;
            }
            eq(0, captures, "it avoids captures when it can");
            // When every move is a capture (only move is capture), it still has to play legally.
            Position forced = pos("7k/8/8/8/8/8/6q1/7K w - - 0 1");
            Move m = direct(policy(Kind.AVOID_CAPTURES), forced, List.of(), rnd);
            yes(forced.legalMoves().contains(m), "forced capture is legal");
        });

        run("avoid-captures: played over many positions it stays legal", () -> {
            Random rnd = new Random(10);
            Position pos = Position.start();
            for (int ply = 0; ply < 80 && !pos.legalMoves().isEmpty(); ply++) {
                Move m = pos.turn() == Color.WHITE ? direct(policy(Kind.AVOID_CAPTURES), pos, List.of(), rnd)
                        : pos.legalMoves().get(rnd.nextInt(pos.legalMoves().size()));
                yes(pos.legalMoves().contains(m), "legal at ply " + ply);
                pos = pos.play(m);
            }
        });

        // ------------------------------------------------------------ copy-opponent
        run("copy-opponent: mirrors the opponent's last move (e4 -> e5, Nf3 -> Nf6), castling included", () -> {
            Random rnd = new Random(11);
            MovePolicy p = policy(Kind.COPY_OPPONENT);
            Position afterE4 = Position.start().play(Move.fromUci("e2e4"));
            eq("e7e5", direct(p, afterE4, List.of("e2e4"), rnd).toUci(), "e4 -> e5");
            Position afterNf3 = Position.start().play(Move.fromUci("g1f3"));
            eq("g8f6", direct(p, afterNf3, List.of("g1f3"), rnd).toUci(), "Nf3 -> Nf6");
            // Bot plays white and copies black: black's d7d5 is answered by d2d4.
            Position g = Position.start().play(Move.fromUci("a2a3")).play(Move.fromUci("d7d5"));
            eq("d2d4", direct(p, g, List.of("a2a3", "d7d5"), rnd).toUci(), "mirrored for white");
            // Castling: white castles short, black can too.
            Position afterCastle = pos("r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R4RK1 b kq - 1 1");
            eq("e8g8", direct(p, afterCastle, List.of("e1g1"), rnd).toUci(), "castle copies castle");
        });

        run("copy-opponent: when the mirror is illegal it plays the same kind of piece the mirrored way, else the engine", () -> {
            Random rnd = new Random(12);
            MovePolicy p = policy(Kind.COPY_OPPONENT);
            // White just played Ng1-f3 but black's knight on g8 is gone (b8 knight remains): mirror g8f6 is illegal.
            Position pos = pos("rn1qkbr1/pppppppp/8/8/8/5N2/PPPPPPPP/RNBQKB1R b KQq - 1 1");
            Move m = direct(p, pos, List.of("g1f3"), rnd);
            eq(PieceType.KNIGHT, pos.pieceAt(m.from()).type(), "a knight");
            yes(pos.legalMoves().contains(m), "legal");
            eq(-1, Squares.file(m.to()) - Squares.file(m.from()), "knight went one file left");
            eq(-2, Squares.rank(m.to()) - Squares.rank(m.from()), "and two ranks down, like the mirror");
            // Nothing similar at all: the engine decides. No history: the engine decides.
            Position start = Position.start();
            eq(Choice.ENGINE, p.decide(start, List.of(), rnd), "bot moves first");
            Position odd = pos("4k3/8/8/8/8/8/4P3/4K2R b - - 0 1");
            Choice c = p.decide(odd, List.of("e1h1"), rnd); // black has only a king: cannot copy a rook move
            yes(c instanceof Choice.Engine || c instanceof Choice.Direct, "falls back: " + c);
        });

        // ------------------------------------------------------------ dice
        run("dice: chance 0 never rolls; chance 1 gives 1-3 weak (half), 4-5 normal (third), 6 strong (sixth)", () -> {
            Random rnd = new Random(13);
            MovePolicy never = policy(Kind.DICE, 0, 1800, 0, 0, 0);
            for (int i = 0; i < 50; i++) eq(Choice.ENGINE, never.decide(Position.start(), List.of(), rnd), "no roll");
            MovePolicy always = policy(Kind.DICE, 0, 1800, 1.0, 0, 0);
            int weak = 0, normal = 0, strong = 0;
            for (int i = 0; i < 6000; i++) {
                Choice c = always.decide(Position.start(), List.of(), rnd);
                if (c instanceof Choice.Weakest) weak++;
                else if (c instanceof Choice.Engine) normal++;
                else if (c instanceof Choice.EngineAtElo e && e.elo() == BotLevel.MAX_ELO) strong++;
                else throw new AssertionError("unexpected " + c);
            }
            yes(Math.abs(weak - 3000) < 250, "weak " + weak);
            yes(Math.abs(normal - 2000) < 250, "normal " + normal);
            yes(Math.abs(strong - 1000) < 200, "strong " + strong);
        });

        run("dice: a bad roll plays a legal move that is not the best; a good roll finds it", () -> {
            // The white rook is attacked by the queen and Rxd8+ Kxd8 is the only way to save the game (a draw).
            Position pos = pos("3qk3/8/8/8/8/8/8/3RK3 w - - 0 1");
            ChessBot bot = new ChessBot(new BotLevel(1500, 4, true, 0, 0, 0, 1000, 20_000), new Random(14), 1.0);
            int bestPlayed = 0;
            for (int i = 0; i < 10; i++) {
                Move m = bot.playChoice(new Choice.Weakest(3), pos, 2000);
                yes(pos.legalMoves().contains(m), "weak move legal");
                if (m.toUci().equals("d1d8")) bestPlayed++;
            }
            eq(0, bestPlayed, "a terrible move is never the best move");
            Move good = bot.playChoice(new Choice.EngineAtElo(2800), pos, 2000);
            eq("d1d8", good.toUci(), "the strong roll finds the best move");
        });

        // ------------------------------------------------------------ limited view
        run("limited view: far-away opposing pieces are hidden, own pieces and both kings stay, last mover is heard", () -> {
            Position afterE4 = Position.start().play(Move.fromUci("e2e4"));
            Position seen = MovePolicy.hideUnheard(afterE4, List.of("e2e4"), new Random(15), 0);
            yes(seen != afterE4, "something is hidden");
            int white = 0, black = 0;
            for (int sq = 0; sq < 64; sq++) {
                Piece p = seen.pieceAt(sq);
                if (p == null) continue;
                if (p.color() == Color.WHITE) white++;
                else black++;
            }
            eq(16, black, "black (the bot) keeps all its pieces");
            eq(2, white, "white: only the king and the pawn that just moved");
            eq(PieceType.PAWN, seen.pieceAt(Squares.parse("e4")).type(), "e4 heard");
            eq(PieceType.KING, seen.pieceAt(Squares.parse("e1")).type(), "king known");
            eq(Color.BLACK, seen.turn(), "same side to move");
        });

        run("limited view: pieces next to the bot's pieces are heard, unless missed", () -> {
            Position pos = pos("4k3/8/8/3n4/3P4/8/8/4K3 b - - 0 1"); // knight d5 next to pawn d4
            Position all = MovePolicy.hideUnheard(pos, List.of(), new Random(16), 0);
            eq(pos.toFen(), all.toFen(), "close pieces are heard, nothing hidden");
            int hiddenCount = 0;
            for (int i = 0; i < 200; i++) {
                Position s = MovePolicy.hideUnheard(pos, List.of(), new Random(100 + i), 1.0);
                if (s.pieceAt(Squares.parse("d4")) == null) hiddenCount++;
            }
            eq(200, hiddenCount, "miss chance 1 always misses it");
        });

        run("limited view never produces an impossible position (hiding a blocker that shields a king)", () -> {
            // The white bishop on e2 shields the white king from the black rook on e8... black to move, rook far away.
            Position pos = pos("4r1k1/8/8/8/8/8/4B3/4K3 b - - 0 1");
            Position seen = MovePolicy.hideUnheard(pos, List.of("g1g2"), new Random(17), 0);
            yes(!seen.inCheck(Color.WHITE), "the side not on move is never in check");
        });

        run("limited view: whatever it sees, the bot's move is legal in the real position", () -> {
            MovePolicy view = policy(Kind.LIMITED_VIEW, 0, 1800, 0, 0, 0.3);
            ChessBot bot = new ChessBot(QUICK, new Random(18), 1.0).withPolicy(view);
            Random rnd = new Random(19);
            Position pos = Position.start();
            List<String> history = new ArrayList<>();
            for (int ply = 0; ply < 60 && !pos.legalMoves().isEmpty(); ply++) {
                Move m;
                if (pos.turn() == Color.BLACK) {
                    m = bot.chooseMoveFor(pos, history, 300);
                    yes(pos.legalMoves().contains(m), "legal at ply " + ply + ": " + (m == null ? null : m.toUci()));
                } else {
                    m = pos.legalMoves().get(rnd.nextInt(pos.legalMoves().size()));
                }
                history.add(m.toUci());
                pos = pos.play(m);
            }
        });

        // ------------------------------------------------------------ the bot, the limit and the thinker
        run("ChessBot with no policy behaves exactly as before (same move from the same position)", () -> {
            Position pos = pos(KIWIPETE);
            BotLevel det = new BotLevel(2000, 4, true, 0, 0, 0, 4000, 30_000);
            Move a = new ChessBot(det, new Random(1)).chooseMove(pos, null);
            Move b = new ChessBot(det, new Random(1)).chooseMoveFor(pos, List.of(), 4000);
            eq(a, b, "engine move");
            yes(new ChessBot(det, new Random(1)).enginePolicyOnly(), "engine-only bot is recognised");
            yes(!new ChessBot(det, new Random(1)).withPolicy(policy(Kind.RANDOM)).enginePolicyOnly(), "random is not");
        });

        run("the thinker: a direct policy answers at once with Source.DIRECT and leaves nothing running", () -> {
            ThreadPoolExecutor s = pool(), pp = pool();
            ChessBot bot = new ChessBot(QUICK, new Random(20), 1.0).withPolicy(policy(Kind.RANDOM));
            BotThinker t = new BotThinker(bot, s, pp);
            try {
                List<String> hist = List.of("e2e4");
                BotThinker.Thought th = t.think(Position.START_FEN, hist, ChessBot.NO_CLOCK);
                eq(BotThinker.Source.DIRECT, th.source(), "source");
                yes(th.future().isDone(), "done at once, nothing was calculated");
                Move m = th.future().get();
                Position pos = Position.start().play(Move.fromUci("e2e4"));
                yes(pos.legalMoves().contains(m), "legal");
                yes(t.idle(), "nothing running");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("the thinker: a lucky move is a fresh search that drops what was prepared", () -> {
            ThreadPoolExecutor s = pool(), pp = pool();
            // Luck 1: always the stronger search, so a prepared reply is never used.
            ChessBot lucky = new ChessBot(QUICK, new Random(21), 1.0).withPolicy(policy(Kind.ENGINE, 1.0, 2000, 0, 0, 0));
            BotThinker t = new BotThinker(lucky, s, pp);
            try {
                t.ponder(Position.START_FEN, List.of());
                BotThinker.Thought th = t.think(Position.START_FEN, List.of("e2e4"), ChessBot.NO_CLOCK);
                eq(BotThinker.Source.FRESH, th.source(), "lucky move searches fresh");
                Move m = th.future().get(10, TimeUnit.SECONDS);
                yes(Position.start().play(Move.fromUci("e2e4")).legalMoves().contains(m), "legal");
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                t.stop();
                s.shutdownNow();
                pp.shutdownNow();
            }
        });

        run("whole games: every policy plays only legal moves against a random mover and the game ends or runs on", () -> {
            for (Kind k : Kind.values()) {
                if (k == Kind.FADING_MEMORY) continue; // ChatGPT may play checked illegal moves on purpose: see ChatGptTests
                MovePolicy p = policy(k, 0.1, 1500, 0.5, 0.3, 0.2);
                ChessBot bot = new ChessBot(QUICK, new Random(30 + k.ordinal()), 1.0).withPolicy(p);
                Random rnd = new Random(40 + k.ordinal());
                Game game = new Game();
                for (int ply = 0; ply < 120 && !game.isOver(); ply++) {
                    Move m;
                    if (game.turn() == Color.WHITE) {
                        m = bot.chooseMoveFor(game.position(), game.historyUci(), 150);
                        yes(m != null && game.legalMoves().contains(m), k + " played an illegal move at ply " + ply
                                + ": " + (m == null ? null : m.toUci()));
                    } else {
                        List<Move> legal = game.legalMoves();
                        m = legal.get(rnd.nextInt(legal.size()));
                    }
                    game.play(m.from(), m.to(), m.promotion());
                }
            }
        });

        run("searching choices respect the time limit (a 6 on the dice, a bad roll, a hidden-piece search)", () -> {
            BotLevel endless = new BotLevel(2800, 60, true, 0, 0, 0, 9000, Long.MAX_VALUE / 4);
            ChessBot bot = new ChessBot(endless, new Random(50), 1.0);
            Position pos = pos(KIWIPETE);
            for (Choice c : new Choice[]{new Choice.EngineAtElo(2800), new Choice.Weakest(3),
                    new Choice.View(pos, pos.legalMoves().get(0))}) {
                long t0 = System.nanoTime();
                Move m = bot.playChoice(c, pos, 400);
                long ms = (System.nanoTime() - t0) / 1_000_000;
                yes(ms < 1500, c + " took " + ms + " ms for a 400 ms limit");
                yes(pos.legalMoves().contains(m), "legal");
            }
        });

        // ------------------------------------------------------------ style bonuses
        run("RootBias.of: rook and pawn-capture bonuses, none when both are zero", () -> {
            eq(null, RootBias.of(0, 0), "no bias");
            RootBias b = RootBias.of(25, 60);
            Position pos = pos("4k3/8/8/3p4/4P3/8/8/R3K3 w - - 0 1");
            eq(25, b.bonus(pos, Move.fromUci("a1a2")), "rook move");
            eq(60, b.bonus(pos, Move.fromUci("e4d5")), "pawn takes pawn");
            eq(0, b.bonus(pos, Move.fromUci("e1e2")), "king move");
            eq(60, RootBias.of(0, 60).bonus(pos, Move.fromUci("e4d5")), "pawn bonus alone");
            eq(0, RootBias.of(0, 60).bonus(pos, Move.fromUci("a1a2")), "rook bonus off");
            // en passant counts as taking a pawn
            Position ep = pos("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 1");
            eq(60, b.bonus(ep, Move.fromUci("e5d6")), "en passant takes a pawn");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
