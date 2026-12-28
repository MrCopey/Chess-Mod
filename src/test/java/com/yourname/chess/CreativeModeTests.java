package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.CreativeMode;
import com.yourname.chess.engine.bot.MovePolicy;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TurnException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Tests for Notch's Creative Mode (placing one extra pawn): the drop rules, history, once per game, saving. */
public final class CreativeModeTests {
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

    static int sq(String s) {
        return Squares.parse(s);
    }

    static boolean threw(Runnable r, Class<? extends Throwable> t) {
        try {
            r.run();
            return false;
        } catch (Throwable e) {
            return t.isInstance(e);
        }
    }

    public static void main(String[] args) {
        run("drop uci: P@e3 round trip, ordinary moves unchanged", () -> {
            Move d = Move.fromUci("P@e3");
            yes(d.isDrop() && d.to() == sq("e3") && d.promotion() == PieceType.PAWN, "parsed");
            yes(d.toUci().equals("P@e3"), "text");
            yes(!Move.fromUci("e2e4").isDrop() && Move.fromUci("e7e8q").promotion() == PieceType.QUEEN, "normal");
        });
        run("canDrop: own half, empty squares, pawns only", () -> {
            Position p = Position.start();
            yes(p.canDrop(PieceType.PAWN, sq("e3")), "e3");
            yes(p.canDrop(PieceType.PAWN, sq("a4")), "a4");
            yes(!p.canDrop(PieceType.PAWN, sq("e2")), "occupied");
            yes(!p.canDrop(PieceType.PAWN, sq("e5")), "enemy half");
            yes(!p.canDrop(PieceType.PAWN, sq("e1")) && !p.canDrop(PieceType.PAWN, sq("e8")), "back ranks");
            yes(!p.canDrop(PieceType.QUEEN, sq("e3")), "only pawns");
            Position b = p.play(Move.fromUci("e2e4"));
            yes(b.canDrop(PieceType.PAWN, sq("e6")) && !b.canDrop(PieceType.PAWN, sq("e4")), "black half");
            yes(!b.canDrop(PieceType.PAWN, sq("e3")), "black cannot use white half");
        });
        run("drop changes only what it should", () -> {
            Position p = Position.fromFen("r3k2r/8/8/8/4P3/8/8/R3K2R w KQkq - 5 10");
            Position a = p.play(Move.drop(PieceType.PAWN, sq("d3")));
            yes(a.toFen().equals("r3k2r/8/8/8/4P3/3P4/8/R3K2R b KQkq - 0 10"), a.toFen());
            Position b = a.play(Move.drop(PieceType.PAWN, sq("d6")));
            yes(b.toFen().equals("r3k2r/8/3p4/8/4P3/3P4/8/R3K2R w KQkq - 0 11"), b.toFen());
        });
        run("drop may block a check but not leave the king in check", () -> {
            Position p = Position.fromFen("4r1k1/8/8/8/8/8/8/4K3 w - - 0 1"); // white king e1 checked by rook e8
            yes(!p.canDrop(PieceType.PAWN, sq("a3")), "does not help");
            yes(p.canDrop(PieceType.PAWN, sq("e3")) && p.canDrop(PieceType.PAWN, sq("e2")), "blocks");
        });
        run("drop may not give check", () -> {
            Position p = Position.fromFen("8/8/8/4k3/8/8/8/4K3 w - - 0 1");
            yes(!p.canDrop(PieceType.PAWN, sq("d4")) && !p.canDrop(PieceType.PAWN, sq("f4")), "gives check");
            yes(p.canDrop(PieceType.PAWN, sq("a3")), "quiet");
        });
        run("Game.drop: turn passes, history keeps P@e3, replay gives the same game", () -> {
            Game g = new Game();
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("e7"), sq("e5"), null);
            g.drop(PieceType.PAWN, sq("d3"));
            yes(g.turn() == Color.BLACK, "black to move");
            yes(g.historyUci().get(2).equals("P@d3") && g.lastMove().get().san().equals("P@d3"), "history");
            g.play(sq("g8"), sq("f6"), null);
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(r.position().toFen().equals(g.position().toFen()), "same position");
            yes(r.historyUci().equals(g.historyUci()), "same history");
            yes(threw(() -> g.drop(PieceType.PAWN, sq("e4")), IllegalMoveException.class), "occupied refused");
            yes(threw(() -> g.play(-1, sq("e3"), null), IllegalMoveException.class), "not a chess move");
        });
        run("once per game is read from the history", () -> {
            Game g = new Game();
            yes(!CreativeMode.used(g, Color.WHITE), "unused");
            g.drop(PieceType.PAWN, sq("d3"));
            yes(CreativeMode.used(g, Color.WHITE) && !CreativeMode.used(g, Color.BLACK), "white used");
            g.play(sq("e7"), sq("e5"), null);
            yes(CreativeMode.decide(g, Color.WHITE, 1.0, 0, new Random(1)).isEmpty(), "never twice");
            Game r = Game.replay(g.startFen(), g.historyUci()); // after a restart
            yes(CreativeMode.used(r, Color.WHITE), "still used after replay");
        });
        run("decide: waits for minMoves, respects chance and whose turn", () -> {
            Game g = new Game();
            yes(CreativeMode.decide(g, Color.WHITE, 1.0, 1, new Random(2)).isEmpty(), "too early");
            yes(CreativeMode.decide(g, Color.WHITE, 0.0, 0, new Random(2)).isEmpty(), "chance 0");
            yes(CreativeMode.decide(g, Color.BLACK, 1.0, 0, new Random(2)).isEmpty(), "not black's turn");
            Move m = CreativeMode.decide(g, Color.WHITE, 1.0, 0, new Random(2)).orElseThrow();
            yes(m.isDrop() && g.position().canDrop(PieceType.PAWN, m.to()), "a legal drop");
        });
        run("choose: never leaves the pawn hanging", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/n7/8/4K3 w - - 0 1"); // black knight a3 hits b1 c2 c4 b5
            Random r = new Random(3);
            for (int i = 0; i < 100; i++) {
                int to = CreativeMode.choose(p, r).orElseThrow().to();
                boolean hit = p.play(Move.drop(PieceType.PAWN, to)).isAttacked(to, Color.BLACK);
                boolean defended = p.play(Move.drop(PieceType.PAWN, to)).isAttacked(to, Color.WHITE);
                yes(!hit || defended, "hanging pawn on " + Squares.name(to));
            }
        });
        run("random games: each side may drop once; every game replays and stays legal", () -> {
            Random r = new Random(11);
            for (int n = 0; n < 60; n++) {
                Game g = new Game();
                int drops = 0;
                for (int ply = 0; ply < 120 && !g.isOver(); ply++) {
                    Color me = g.turn();
                    var d = CreativeMode.decide(g, me, 0.2, 2, r);
                    if (d.isPresent()) {
                        g.drop(PieceType.PAWN, d.get().to());
                        drops++;
                    } else {
                        List<Move> legal = g.legalMoves();
                        Move m = legal.get(r.nextInt(legal.size()));
                        g.play(m.from(), m.to(), m.promotion());
                    }
                }
                yes(drops <= 2, "at most one drop per side");
                int count = 0;
                for (String u : g.historyUci()) if (u.contains("@")) count++;
                yes(count == drops, "drops in history");
                Game rep = Game.replay(g.startFen(), g.historyUci());
                yes(rep.position().toFen().equals(g.position().toFen()), "replay equal");
                yes(rep.status() == g.status(), "same status");
                Position q = Position.fromFen(g.startFen());
                for (String u : g.historyUci()) q = q.play(Move.fromUci(u)); // the bot layer replays like this
                yes(q.toFen().equals(g.position().toFen()), "plain replay equal");
                ChessBot.hashesOf(g.startFen(), g.historyUci()); // must not throw
            }
        });
        run("copy-opponent ignores a dropped pawn instead of crashing", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/3P4/8/4K3 b - - 0 1");
            MovePolicy copy = MovePolicy.of(MovePolicy.Kind.COPY_OPPONENT, 0, 1800, 0.4, 0, 0.15);
            copy.decide(p, List.of("P@d3"), new Random(1)); // no exception
        });
        run("match: a drop uses the turn and the clock, typed moves cannot drop", () -> {
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            yes(threw(() -> m.playUci(w, "P@e3"), TurnException.class), "typed drop refused");
            yes(threw(() -> m.drop(b, PieceType.PAWN, sq("e6"), 0), TurnException.class), "wrong player");
            m.drop(w, PieceType.PAWN, sq("e3"), 1000);
            yes(m.game().turn() == Color.BLACK && m.currentTurn().get().player().equals(b), "black's turn");
            m.play(b, sq("e7"), sq("e5"), null, 2000);
            yes(m.game().historyUci().get(0).equals("P@e3"), "recorded");
        });
        run("notch profile loads with Creative Mode", () -> {
            try {
                BotProfile n = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/notch.json")));
                yes(n.elo() == 2400 && n.has("creativeMode") && n.creativeChance() > 0 && n.creativeMinMoves() == 6, "notch");
                yes(!BotProfile.parse("{\"id\":\"x\"}").has("creativeMode"), "others do not have it");
            } catch (java.io.IOException e) {
                throw new RuntimeException(e);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
