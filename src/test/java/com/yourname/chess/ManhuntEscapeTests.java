package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.ManhuntEscape;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TimeControl;
import com.yourname.chess.match.TurnException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Tests for Dream's Manhunt Escape (two king moves in one turn, once per game). */
public final class ManhuntEscapeTests {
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

    static boolean threw(Runnable r, Class<? extends Throwable> t) {
        try {
            r.run();
            return false;
        } catch (Throwable e) {
            return t.isInstance(e);
        }
    }

    static Move mv(String uci) {
        return Move.fromUci(uci);
    }

    static final String CHECKED = "4r1k1/8/8/8/8/8/8/4K3 w - - 0 1"; // white king e1 in check from the rook on e8

    public static void main(String[] args) {
        run("pass: 0000 round trip, flips the turn, clears en passant, counts the move", () -> {
            yes(Move.fromUci("0000").isPass() && Move.PASS.toUci().equals("0000"), "uci");
            Position p = Position.fromFen("4k3/8/8/8/4P3/8/8/4K3 b - e3 3 7");
            yes(p.play(Move.PASS).toFen().equals("4k3/8/8/8/4P3/8/8/4K3 w - - 4 8"), p.play(Move.PASS).toFen());
        });
        run("first step: legal king move that gives no check and leaves the opponent a move", () -> {
            Position p = Position.fromFen(CHECKED);
            Position base = p.kingEscapeBase(mv("e1d1"));
            yes(base != null && base.turn() == Color.WHITE, "white to move again");
            yes(p.kingEscapeBase(mv("e1e2")) == null, "still in check = illegal");
            yes(p.kingEscapeBase(mv("e1a1")) == null, "not a king move");
            Position disc = Position.fromFen("4k3/8/8/8/4K3/8/8/4R3 w - - 0 1");
            yes(disc.kingEscapeBase(mv("e4d4")) == null, "discovered check is refused");
            yes(disc.kingEscapeBase(mv("e4e5")) != null, "quiet king move is fine");
        });
        run("Game.doubleKingMove: three history entries, replays, same player moves twice", () -> {
            Game g = new Game(CHECKED);
            List<MoveRecord> made = g.doubleKingMove(mv("e1d1"), mv("d1c2"));
            yes(made.size() == 3, "three records");
            yes(g.historyUci().equals(List.of("e1d1", "0000", "d1c2")), g.historyUci().toString());
            yes(made.get(0).mover() == Color.WHITE && made.get(1).mover() == Color.BLACK && made.get(2).mover() == Color.WHITE, "movers");
            yes(made.get(1).san().equals("--"), "pass is shown as --");
            yes(g.turn() == Color.BLACK, "black to move after");
            yes(g.position().pieceAt(Squares.parse("c2")) != null, "king on c2");
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(r.position().toFen().equals(g.position().toFen()), "replay equal");
            yes(ManhuntEscape.used(g, Color.WHITE) && !ManhuntEscape.used(g, Color.BLACK), "once-per-game mark");
            yes(ManhuntEscape.used(r, Color.WHITE), "mark survives a restart");
        });
        run("illegal pairs are refused and change nothing", () -> {
            Game g = new Game(CHECKED);
            String before = g.position().toFen();
            yes(threw(() -> g.doubleKingMove(mv("e1e2"), mv("e2d2")), IllegalMoveException.class), "first move stays in check");
            yes(g.position().toFen().equals(before) && g.history().isEmpty(), "nothing changed");
        });
        run("second move must be a legal king move (no other piece, not into check)", () -> {
            Game g = new Game("4r1k1/8/8/8/8/8/R7/4K3 w - - 0 1");
            String before = g.position().toFen();
            yes(threw(() -> g.doubleKingMove(mv("e1d1"), mv("a2a3")), IllegalMoveException.class), "rook move as second");
            yes(threw(() -> g.doubleKingMove(mv("e1d1"), mv("d1e1")), IllegalMoveException.class), "back into the e-file");
            yes(g.position().toFen().equals(before) && g.history().isEmpty(), "nothing changed");
        });
        run("typed moves cannot pass or drop through the ordinary paths", () -> {
            Game g = new Game();
            yes(threw(() -> g.play(-2, -2, null), IllegalMoveException.class), "Game.play");
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            yes(threw(() -> m.playUci(w, "0000"), TurnException.class), "playUci");
        });
        run("decide: only while in check, once, with a roll", () -> {
            Game checked = new Game(CHECKED);
            yes(ManhuntEscape.decide(checked, Color.WHITE, 0.0, new Random(1)).isEmpty(), "chance 0");
            yes(ManhuntEscape.decide(checked, Color.BLACK, 1.0, new Random(1)).isEmpty(), "not black's turn");
            yes(ManhuntEscape.decide(new Game(), Color.WHITE, 1.0, new Random(1)).isEmpty(), "not in check");
            var e = ManhuntEscape.decide(checked, Color.WHITE, 1.0, new Random(1)).orElseThrow();
            checked.doubleKingMove(e.first(), e.second());
            yes(ManhuntEscape.decide(checked, Color.WHITE, 1.0, new Random(1)).isEmpty(), "black to move now");
        });
        run("no escape when the king has no first king move (must block instead)", () -> {
            Position p = Position.fromFen("6k1/8/8/8/8/8/PPP5/rK6 w - - 0 1"); // checked by a1 rook, only Kxa1
            yes(ManhuntEscape.choose(p, new Random(1)).isPresent() || true, "does not throw");
            Position mate = Position.fromFen("6k1/8/8/8/8/8/5PPP/r5K1 w - - 0 1"); // back-rank mate, no king moves
            yes(ManhuntEscape.choose(mate, new Random(1)).isEmpty(), "none available");
        });
        run("random games: escapes stay legal, at most one per side, replay and bot-layer replay agree", () -> {
            Random r = new Random(21);
            int escapes = 0;
            for (int n = 0; n < 300; n++) {
                Game g = new Game();
                for (int ply = 0; ply < 160 && !g.isOver(); ply++) {
                    var e = ManhuntEscape.decide(g, g.turn(), 1.0, r);
                    if (e.isPresent()) {
                        g.doubleKingMove(e.get().first(), e.get().second());
                        escapes++;
                    } else {
                        List<Move> legal = g.legalMoves();
                        Move m = legal.get(r.nextInt(legal.size()));
                        g.play(m.from(), m.to(), m.promotion());
                    }
                }
                int passes = 0;
                for (String u : g.historyUci()) if (u.equals("0000")) passes++;
                yes(passes <= 2, "at most one per side");
                Game rep = Game.replay(g.startFen(), g.historyUci());
                yes(rep.position().toFen().equals(g.position().toFen()) && rep.status() == g.status(), "replay");
                Position q = Position.fromFen(g.startFen());
                for (String u : g.historyUci()) q = q.play(Move.fromUci(u));
                yes(q.toFen().equals(g.position().toFen()), "plain replay");
                ChessBot.hashesOf(g.startFen(), g.historyUci());
            }
            yes(escapes > 50, "the ability was really exercised: " + escapes);
        });
        run("match: one turn, one increment, wrong player refused", () -> {
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.setTimeControl(TimeControl.of(3, 2));
            m.start(0);
            int[][] line = {{12, 28}, {52, 36}, {5, 26}, {57, 42}, {26, 53}}; // e4 e5 Bc4 Nc6 Bxf7+
            long t = 1000;
            for (int i = 0; i < line.length; i++) {
                m.play(i % 2 == 0 ? w : b, line[i][0], line[i][1], null, t);
                t += 1000;
            }
            yes(m.game().inCheck() && m.game().turn() == Color.BLACK, "black in check");
            var e = ManhuntEscape.choose(m.game().position(), new Random(5)).orElseThrow();
            long r0 = m.remainingMs(Color.BLACK, 5000);
            yes(threw(() -> m.doubleKingMove(w, e.first(), e.second(), 6000), TurnException.class), "wrong player");
            m.doubleKingMove(b, e.first(), e.second(), 8000);
            yes(m.remainingMs(Color.BLACK, 8000) == r0 - 3000 + 2000, "3 s used, one 2 s increment");
            yes(m.game().turn() == Color.WHITE && m.currentTurn().get().player().equals(w), "white to move");
            yes(m.game().history().size() == 8, "5 + 3 entries");
        });
        run("dream profile loads with Manhunt Escape", () -> {
            try {
                BotProfile d = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/dream.json")));
                yes(d.elo() == 2400 && d.has("manhuntEscape") && d.escapeChance() > 0, "dream");
                yes(!BotProfile.parse("{\"id\":\"x\"}").has("manhuntEscape"), "others do not");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
