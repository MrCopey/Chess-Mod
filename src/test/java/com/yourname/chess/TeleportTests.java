package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.MovePolicy;
import com.yourname.chess.engine.bot.Teleport;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.Overlay;
import com.yourname.chess.match.TurnException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Tests for Enderman's Teleport (one piece jumps to an empty square once per game): rules, history, once per game, saving. */
public final class TeleportTests {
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
        run("uci: T:e2e6 round trip, other formats unchanged", () -> {
            Move t = Move.fromUci("T:g1e6");
            yes(t.isTeleport() && t.from() == sq("g1") && t.to() == sq("e6") && t.promotion() == null, "parsed");
            yes(t.toUci().equals("T:g1e6") && t.equals(Move.teleport(sq("g1"), sq("e6"))), "text");
            yes(!t.equals(new Move(sq("g1"), sq("e6"), null)), "differs from a normal move");
            yes(!Move.fromUci("e2e4").isTeleport() && Move.fromUci("P@e3").isDrop() && Move.fromUci("0000").isPass(), "others");
        });
        run("canTeleport: own non-king piece to an empty square", () -> {
            Position p = Position.start();
            yes(p.canTeleport(sq("g1"), sq("e5")), "knight g1-e5");
            yes(p.canTeleport(sq("a1"), sq("a4")), "rook jumps over its own pawn");
            yes(p.canTeleport(sq("d1"), sq("h5")), "queen");
            yes(!p.canTeleport(sq("e1"), sq("e4")), "not the king");
            yes(!p.canTeleport(sq("g1"), sq("e2")), "not onto a piece");
            yes(!p.canTeleport(sq("g1"), sq("g8")), "not onto an enemy piece");
            yes(!p.canTeleport(sq("g8"), sq("e5")), "not the opponent's piece");
            yes(!p.canTeleport(sq("e4"), sq("e5")), "empty source");
            yes(!p.canTeleport(sq("g1"), sq("g1")), "same square");
        });
        run("a pawn may not teleport onto a back rank", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/8/P7/4K3 w - - 0 1");
            yes(p.canTeleport(sq("a2"), sq("c7")), "rank 7 is fine");
            yes(!p.canTeleport(sq("a2"), sq("c8")) && !p.canTeleport(sq("a2"), sq("c1")), "back ranks");
        });
        run("a teleport may not leave the king in check, but may block a check", () -> {
            Position p = Position.fromFen("4r1k1/8/8/8/8/8/R7/4K3 w - - 0 1"); // e8 rook checks e1
            yes(!p.canTeleport(sq("a2"), sq("a5")), "does not help");
            yes(p.canTeleport(sq("a2"), sq("e4")), "blocks");
            Position pin = Position.fromFen("4r1k1/8/8/8/8/8/4B3/4K3 w - - 0 1"); // bishop pinned on the e-file
            yes(!pin.canTeleport(sq("e2"), sq("a6")), "unpinning is not allowed");
        });
        run("a teleport may not give check", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/8/N6P/4K3 w - - 0 1");
            yes(!p.canTeleport(sq("a2"), sq("d6")) && !p.canTeleport(sq("a2"), sq("f6")), "knight checks");
            yes(p.canTeleport(sq("a2"), sq("a6")), "quiet");
            Position q = Position.fromFen("4k3/8/8/8/8/8/R7/4K3 w - - 0 1");
            yes(!q.canTeleport(sq("a2"), sq("h8")) && q.canTeleport(sq("a2"), sq("h1")), "h8 checks along the eighth rank, h1 does not");
        });
        run("a teleport may not leave the opponent without a move or end in a dead draw", () -> {
            Position stale = Position.fromFen("k7/8/2Q5/8/8/8/R7/4K3 w - - 0 1");
            for (Move m : stale.teleportMoves()) {
                Position after = stale.play(m);
                yes(!after.legalMoves().isEmpty() && !after.inCheck(Color.BLACK), "never stalemate or check");
            }
            Position bb = Position.fromFen("4k3/8/8/8/8/8/8/2B1KB2 w - - 0 1"); // light + dark bishops
            for (Move m : bb.teleportMoves()) yes(!bb.play(m).insufficientMaterial(), "no dead position made by a teleport");
        });
        run("teleport changes only what it should", () -> {
            Position p = Position.fromFen("r3k2r/8/8/8/4P3/8/8/R3K2R w KQkq - 5 10");
            Position a = p.play(Move.teleport(sq("a1"), sq("a4")));
            yes(a.toFen().equals("r3k2r/8/8/8/R3P3/8/8/4K2R b Kkq - 0 10"), a.toFen()); // lost queenside right
            Position b = a.play(Move.teleport(sq("a8"), sq("a5")));
            yes(b.toFen().equals("4k2r/8/8/r7/R3P3/8/8/4K2R w Kk - 0 11"), b.toFen());
            Position ep = Position.fromFen("4k3/8/8/8/4Pp2/8/8/4K2R b - e3 0 1");
            yes(ep.play(Move.teleport(sq("f4"), sq("f6"))).enPassantSquare() < 0, "en passant right is gone");
        });
        run("a teleport is never among the legal moves", () -> {
            Position p = Position.start();
            for (Move m : p.legalMoves()) yes(!m.isTeleport(), "not generated as a move");
            yes(!p.legalMoves().contains(Move.teleport(sq("g1"), sq("e5"))), "not a legal move");
        });
        run("Game.teleport: turn passes, history keeps T:g1e5, replay gives the same game", () -> {
            Game g = new Game();
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("e7"), sq("e5"), null);
            g.teleport(sq("g1"), sq("c4"));
            yes(g.turn() == Color.BLACK, "black to move");
            yes(g.historyUci().get(2).equals("T:g1c4") && g.lastMove().get().san().equals("T:g1c4"), "history");
            yes(g.lastMove().get().piece() == PieceType.KNIGHT && g.lastMove().get().captured() == null, "record");
            g.play(sq("g8"), sq("f6"), null);
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(r.position().toFen().equals(g.position().toFen()), "same position");
            yes(r.historyUci().equals(g.historyUci()), "same history");
            yes(threw(() -> g.teleport(sq("a1"), sq("a2")), IllegalMoveException.class), "occupied refused");
            yes(threw(() -> g.play(sq("g1"), sq("e5"), null), IllegalMoveException.class), "typed moves cannot teleport");
        });
        run("once per game is read from the history", () -> {
            Game g = new Game();
            yes(!Teleport.used(g, Color.WHITE), "unused");
            g.teleport(sq("g1"), sq("c4"));
            yes(Teleport.used(g, Color.WHITE) && !Teleport.used(g, Color.BLACK), "white used");
            g.play(sq("e7"), sq("e5"), null);
            yes(Teleport.decide(g, Color.WHITE, 1.0, 0, new Random(1)).isEmpty(), "never twice");
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(Teleport.used(r, Color.WHITE), "still used after replay");
        });
        run("decide: waits for minMoves, respects chance and whose turn", () -> {
            Game g = new Game();
            yes(Teleport.decide(g, Color.WHITE, 1.0, 1, new Random(2)).isEmpty(), "too early");
            yes(Teleport.decide(g, Color.WHITE, 0.0, 0, new Random(2)).isEmpty(), "chance 0");
            yes(Teleport.decide(g, Color.BLACK, 1.0, 0, new Random(2)).isEmpty(), "not black's turn");
            Move m = Teleport.decide(g, Color.WHITE, 1.0, 0, new Random(2)).orElseThrow();
            yes(m.isTeleport() && g.position().canTeleport(m.from(), m.to()), "a legal teleport");
        });
        run("choose: never lands on a hanging square", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/n7/8/R3K3 w - - 0 1");
            Random r = new Random(3);
            for (int i = 0; i < 100; i++) {
                Move m = Teleport.choose(p, r).map(x -> x).orElse(null);
                if (m == null) continue;
                Position after = p.play(m);
                yes(!after.isAttacked(m.to(), Color.BLACK) || after.isAttacked(m.to(), Color.WHITE),
                        "hanging piece on " + Squares.name(m.to()));
            }
        });
        run("random games: each side may teleport once; every game replays and stays legal", () -> {
            Random r = new Random(21);
            for (int n = 0; n < 40; n++) {
                Game g = new Game();
                int tele = 0;
                for (int ply = 0; ply < 120 && !g.isOver(); ply++) {
                    var d = Teleport.decide(g, g.turn(), 0.25, 2, r);
                    if (d.isPresent()) {
                        g.teleport(d.get().from(), d.get().to());
                        tele++;
                    } else {
                        List<Move> legal = g.legalMoves();
                        Move m = legal.get(r.nextInt(legal.size()));
                        g.play(m.from(), m.to(), m.promotion());
                    }
                }
                yes(tele <= 2, "at most one teleport per side");
                int count = 0;
                for (String u : g.historyUci()) if (u.startsWith("T:")) count++;
                yes(count == tele, "teleports in history");
                Game rep = Game.replay(g.startFen(), g.historyUci());
                yes(rep.position().toFen().equals(g.position().toFen()), "replay equal");
                yes(rep.status() == g.status(), "same status");
                Position q = Position.fromFen(g.startFen());
                for (String u : g.historyUci()) q = q.play(Move.fromUci(u)); // the bot layer replays like this
                yes(q.toFen().equals(g.position().toFen()), "plain replay equal");
                ChessBot.hashesOf(g.startFen(), g.historyUci()); // must not throw
            }
        });
        run("copy-opponent ignores a teleport; overlay marks it; bot thinks after one", () -> {
            Position p = Position.fromFen("4k3/8/8/8/2N5/8/8/4K3 b - - 0 1");
            MovePolicy copy = MovePolicy.of(MovePolicy.Kind.COPY_OPPONENT, 0, 1800, 0.4, 0, 0.15);
            copy.decide(p, List.of("T:g1c4"), new Random(1)); // no exception
            Game g = new Game();
            g.teleport(sq("g1"), sq("c4"));
            var plan = Overlay.plan(g, null);
            yes(plan.get(sq("c4")) == Overlay.Mark.LAST_TO && plan.get(sq("g1")) == Overlay.Mark.LAST_FROM, "overlay");
            Move reply = new ChessBot(BotLevel.forElo(1200), new Random(5)).chooseMoveFor(g.position(), g.historyUci(), 300);
            yes(g.position().legalMoves().contains(reply), "bot replies legally after a teleport");
        });
        run("match: a teleport uses the turn and the clock, typed moves cannot teleport", () -> {
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            yes(threw(() -> m.playUci(w, "T:g1e5"), TurnException.class), "typed teleport refused");
            yes(threw(() -> m.teleport(b, sq("g8"), sq("e4"), 0), TurnException.class), "wrong player");
            m.teleport(w, sq("g1"), sq("e5"), 1000);
            yes(m.game().turn() == Color.BLACK && m.currentTurn().get().player().equals(b), "black's turn");
            m.play(b, sq("e7"), sq("e6"), null, 2000);
            yes(m.game().historyUci().get(0).equals("T:g1e5"), "recorded");
        });
        run("enderman profile loads with Teleport", () -> {
            try {
                BotProfile e = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/enderman.json")));
                yes(e.elo() == 1800 && e.has("teleport") && e.teleportChance() > 0 && e.teleportMinMoves() == 8, "enderman");
                yes(!BotProfile.parse("{\"id\":\"x\"}").has("teleport"), "others do not have it");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
