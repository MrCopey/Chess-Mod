package com.yourname.chess;

import com.yourname.chess.bots.BotMemory;
import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.bots.Speedrun;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.Clutch;
import com.yourname.chess.engine.bot.MovePolicy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/** Tests for Dream's Clutch (a harder search when close to being checkmated) and Speedrun mode. */
public final class ClutchSpeedrunTests {
    private static int passed, failed;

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

    /** White king g1 behind f2 g2 h2; Black rook a8 threatens Ra1# if White passes. White to move. */
    static final String BACK_RANK = "r5k1/8/8/8/8/8/5PPP/6K1 w - - 0 1";
    /** Same without the rook: no danger. */
    static final String SAFE = "6k1/8/8/8/8/8/5PPP/6K1 w - - 0 1";
    /** White king g1 in check from the rook on a1 with exactly one legal move (Kh2). */
    static final String ONE_MOVE = "6k1/8/8/8/8/8/5PP1/r5K1 w - - 0 1";
    /** White king e1 in check with four ways out: not "close to mate". */
    static final String ROOMY = "4r1k1/8/8/8/8/8/8/4K3 w - - 0 1";

    public static void main(String[] args) {
        run("inDanger: a mate-in-one threat counts", () -> yes(Clutch.inDanger(Position.fromFen(BACK_RANK)), "back rank"));
        run("inDanger: no threat, no danger", () -> yes(!Clutch.inDanger(Position.fromFen(SAFE)), "safe"));
        run("inDanger: in check with one legal move counts, with four does not", () -> {
            Position one = Position.fromFen(ONE_MOVE);
            yes(one.inCheck() && one.legalMoves().size() == 1, "fixture");
            yes(Clutch.inDanger(one), "one move");
            Position roomy = Position.fromFen(ROOMY);
            yes(roomy.inCheck() && roomy.legalMoves().size() > 2, "fixture 2");
            yes(!Clutch.inDanger(roomy), "roomy");
        });
        run("inDanger: the start position and a mated position are not danger", () -> {
            yes(!Clutch.inDanger(Position.start()), "start");
            Position mated = Position.fromFen("6k1/8/8/8/8/8/5PPP/r5K1 w - - 0 1");
            yes(mated.isCheckmate() && !Clutch.inDanger(mated), "mated");
        });
        run("fires: needs danger and a roll", () -> {
            Position d = Position.fromFen(BACK_RANK);
            yes(Clutch.fires(d, 1.0, new Random(1)), "danger, chance 1");
            yes(!Clutch.fires(d, 0.0, new Random(1)), "chance 0");
            yes(!Clutch.fires(Position.fromFen(SAFE), 1.0, new Random(1)), "no danger");
            int hits = 0;
            Random r = new Random(7);
            for (int i = 0; i < 2000; i++) if (Clutch.fires(d, 0.5, r)) hits++;
            yes(hits > 850 && hits < 1150, "about half: " + hits);
        });
        run("survives: a luft move does, walking into the corner does not", () -> {
            Position d = Position.fromFen(BACK_RANK);
            yes(Clutch.survives(d, Move.fromUci("h2h3")), "h3");
            yes(Clutch.survives(d, Move.fromUci("g2g3")), "g3");
            yes(!Clutch.survives(d, Move.fromUci("g1h1")), "Kh1 still loses to Ra1#");
        });
        run("hunters: counts enemy pieces except pawns and king, at least 1", () -> {
            yes(Clutch.hunters(Position.start()) == 7, "start: Q R R B B N N = 7");
            yes(Clutch.hunters(Position.fromFen(SAFE)) == 1, "none left counts as 1");
            yes(Clutch.hunters(Position.fromFen(BACK_RANK)) == 1, "one rook");
        });
        run("ChessBot: clutch fires in danger, answers with one search at the maximum level, once", () -> {
            ChessBot bot = new ChessBot(BotLevel.forElo(2400), new Random(3), 0.05).withClutch(1.0);
            yes(!bot.enginePolicyOnly(), "must replay the position to look for danger");
            Position d = Position.fromFen(BACK_RANK);
            MovePolicy.Choice c = bot.decide(d, List.of("a8a8"));
            yes(c instanceof MovePolicy.Choice.EngineAtElo e && e.elo() == BotLevel.MAX_ELO, "2800 search");
            yes(bot.takeClutch(), "flag set");
            yes(!bot.takeClutch(), "flag read once");
        });
        run("ChessBot: no clutch outside danger, flag cleared by the next decision", () -> {
            ChessBot bot = new ChessBot(BotLevel.forElo(2400), new Random(3), 0.05).withClutch(1.0);
            bot.decide(Position.fromFen(BACK_RANK), List.of("a8a8"));
            MovePolicy.Choice c = bot.decide(Position.fromFen(SAFE), List.of("a8a8"));
            yes(c instanceof MovePolicy.Choice.Engine, "plain engine");
            yes(!bot.takeClutch(), "stale flag cleared");
            ChessBot plain = new ChessBot(BotLevel.forElo(2400), new Random(3), 0.05);
            yes(plain.enginePolicyOnly(), "bots without clutch are unchanged");
            yes(plain.decide(Position.fromFen(BACK_RANK), List.of("a8a8")) instanceof MovePolicy.Choice.Engine, "no clutch");
        });
        run("ChessBot: the clutch search plays a legal move that gets out of the threat", () -> {
            ChessBot bot = new ChessBot(BotLevel.forElo(2400), new Random(11), 0.05).withClutch(1.0);
            Position d = Position.fromFen(BACK_RANK);
            for (int i = 0; i < 5; i++) {
                Move m = bot.chooseMoveFor(d, List.of("a8a8"), 5000);
                yes(m != null && d.legalMoves().contains(m), "legal");
                yes(bot.takeClutch(), "clutched");
                yes(Clutch.survives(d, m), "survived with " + m.toUci());
            }
        });
        run("clutch never plays an illegal move over many random danger positions", () -> {
            Random r = new Random(21);
            ChessBot bot = new ChessBot(BotLevel.forElo(2400), r, 0.02).withClutch(1.0);
            int clutches = 0;
            for (int g = 0; g < 25; g++) {
                Position p = Position.start();
                for (int ply = 0; ply < 60 && !p.legalMoves().isEmpty(); ply++) {
                    List<Move> legal = p.legalMoves();
                    Move m;
                    if (ply % 2 == 0) {
                        m = bot.chooseMoveFor(p, List.of("a2a3"), 1000);
                        if (bot.takeClutch()) clutches++;
                    } else {
                        m = legal.get(r.nextInt(legal.size()));
                    }
                    yes(m != null && legal.contains(m), "legal at ply " + ply);
                    p = p.play(m);
                }
            }
            System.out.println("       (clutch fired " + clutches + " times in 25 games)");
        });
        run("speedrun: starts at -300 cp, stays on until above -100, does not flicker", () -> {
            yes(!Speedrun.active(false, -299), "not yet");
            yes(Speedrun.active(false, -300), "start");
            yes(Speedrun.active(false, -100000), "mated soon");
            yes(Speedrun.active(true, -150), "stays on between -300 and -100");
            yes(Speedrun.active(true, -101), "still on");
            yes(!Speedrun.active(true, -100), "off at -100");
            yes(!Speedrun.active(true, 250), "off when winning");
        });
        run("speedrun: the delay only gets shorter, never longer than normal, 0 stays 0", () -> {
            int prev = Integer.MAX_VALUE;
            for (int n = 0; n < 8; n++) {
                int d = Speedrun.delayTicks(20, n);
                yes(d <= prev && d >= 1 && d <= 20, "n=" + n + " d=" + d);
                prev = d;
            }
            yes(Speedrun.delayTicks(20, 0) < 20, "first speedrun move is already faster");
            yes(Speedrun.delayTicks(20, 99) == 1, "floor");
            yes(Speedrun.delayTicks(6, 0) == 6, "never longer than the normal delay");
            yes(Speedrun.delayTicks(0, 3) == 0, "a bot short of time keeps its 0");
        });
        run("speedrun: timer text", () -> {
            yes(Speedrun.timer(0).equals("0:00") && Speedrun.timer(9_999).equals("0:09"), "seconds");
            yes(Speedrun.timer(61_000).equals("1:01") && Speedrun.timer(600_000).equals("10:00"), "minutes");
            yes(Speedrun.timer(-5).equals("0:00"), "negative");
        });
        run("memory reset clears speedrun", () -> {
            BotMemory m = new BotMemory();
            m.speedrun = true;
            m.speedrunMoves = 4;
            m.speedrunStartMs = 99;
            m.reset();
            yes(!m.speedrun && m.speedrunMoves == 0 && m.speedrunStartMs == 0, "reset");
        });
        run("dream profile: Manhunt Escape, Clutch and Speedrun; others have neither", () -> {
            try {
                BotProfile d = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/dream.json")));
                yes(d.has("manhuntEscape") && d.has("clutch") && d.has("speedrun"), "abilities");
                yes(d.clutchChance() == 0.5, "chance " + d.clutchChance());
                BotProfile x = BotProfile.parse("{\"id\":\"x\"}");
                yes(!x.has("clutch") && !x.has("speedrun"), "others do not");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
