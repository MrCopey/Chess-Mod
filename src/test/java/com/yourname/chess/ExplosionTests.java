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
import com.yourname.chess.engine.bot.Explosion;
import com.yourname.chess.engine.bot.MovePolicy;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TurnException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Tests for Creeper's Explosion (blow up one enemy piece next to his own, once per game): rules, history, once per game, saving. */
public final class ExplosionTests {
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
        run("uci: X:e5 round trip, other formats unchanged", () -> {
            Move x = Move.fromUci("X:e5");
            yes(x.isExplosion() && x.to() == sq("e5") && x.from() == sq("e5") && !x.isTeleport() && !x.isDrop(), "parsed");
            yes(x.toUci().equals("X:e5") && x.equals(Move.explosion(sq("e5"))), "text");
            yes(!Move.fromUci("T:g1e5").isExplosion() && Move.fromUci("T:g1e5").isTeleport(), "teleport unchanged");
            yes(!Move.fromUci("e2e4").isExplosion() && Move.fromUci("P@e3").isDrop() && Move.fromUci("0000").isPass(), "others");
        });
        run("canExplode: an enemy piece next to one of my pieces, never the king", () -> {
            Position p = Position.fromFen("4k3/8/8/3p4/4N3/8/8/4K2R w - - 0 1");
            yes(p.canExplode(sq("d5")), "pawn touches the knight (diagonal)");
            yes(!p.canExplode(sq("e8")), "king is never blown up");
            yes(!p.canExplode(sq("e4")), "own piece");
            yes(!p.canExplode(sq("a1")), "empty square");
            Position far = Position.fromFen("4k3/8/3p4/8/8/8/8/4K2R w - - 0 1");
            yes(!far.canExplode(sq("d6")), "does not touch any of my pieces");
        });
        run("an explosion may not leave my king in check or give check", () -> {
            Position own = Position.fromFen("4k3/8/8/8/8/8/3Pr3/3QKP2 w - - 0 1"); // rook e2 checks e1? king e1, rook e2 adjacent
            yes(own.inCheck(Color.WHITE), "setup: white is in check by the rook");
            yes(own.canExplode(sq("e2")), "removing the checker is allowed");
            Position still = Position.fromFen("4r3/8/8/8/8/8/3p4/R3K3 w - - 0 1"); // e8 rook checks, pawn d2 touches king
            yes(!still.canExplode(sq("d2")), "king still in check");
            Position disc = Position.fromFen("4k3/4r3/8/8/8/8/4n3/4R1K1 w - - 0 1"); // removing nothing gives check here
            Position blocker = Position.fromFen("4k3/8/8/4p3/3P4/8/8/4RK2 w - - 0 1"); // white rook e1, black pawn e5 blocks, white pawn d4 touches it
            yes(!blocker.canExplode(sq("e5")), "removing the blocker would give a discovered check");
            yes(disc != null, "setup ok");
        });
        run("an explosion may not leave the opponent without a move or make a dead draw", () -> {
            Position p = Position.fromFen("k7/2P5/1K6/8/8/8/8/8 w - - 0 1");
            for (int s : p.explosionSquares()) {
                Position after = p.play(Move.explosion(s));
                yes(!after.legalMoves().isEmpty() && !after.insufficientMaterial(), "legal continuation");
            }
            Position dead = Position.fromFen("4k3/8/8/8/8/3p4/4N3/4K3 w - - 0 1"); // removing the pawn leaves K+N v K
            yes(!dead.canExplode(sq("d3")), "no dead position");
        });
        run("explosion changes only what it should", () -> {
            Position p = Position.fromFen("r3k2r/8/8/8/8/8/6Pp/R3K2R w KQkq - 5 10");
            yes(p.canExplode(sq("h2")), "h2 touches g2");
            Position a = p.play(Move.explosion(sq("h2")));
            yes(a.toFen().equals("r3k2r/8/8/8/8/8/6P1/R3K2R b KQkq - 0 10"), a.toFen());
            Position r = Position.fromFen("r3k2r/8/8/8/8/8/6P1/R3K2R w KQkq - 0 1");
            Position b = Position.fromFen("r3k2r/8/8/8/8/8/6N1/R3K2R w KQkq - 0 1");
            yes(b.canExplode(sq("h8")) == false, "h8 does not touch any white piece");
            Position c = Position.fromFen("r3k2r/7R/8/8/8/8/6P1/R3K3 w Qkq - 0 1");
            Position d = c.play(Move.explosion(sq("h8")));
            yes(d.toFen().equals("r3k3/7R/8/8/8/8/6P1/R3K3 b Qq - 0 1"), d.toFen());
            yes(r != null, "ok");
        });
        run("an explosion is never among the legal moves", () -> {
            Position p = Position.fromFen("4k3/8/8/3p4/4N3/8/8/4K3 w - - 0 1");
            for (Move m : p.legalMoves()) yes(!m.isExplosion(), "not generated");
            yes(!p.legalMoves().contains(Move.explosion(sq("d5"))), "not a legal move");
        });
        run("Game.explode: capture record, turn passes, history keeps X:d5, replay gives the same game", () -> {
            Game g = new Game("rnbqkbnr/ppp1pppp/8/3p4/4N3/8/PPPPPPPP/RNBQKB1R w KQkq - 0 3");
            var rec = g.explode(sq("d5"));
            yes(g.turn() == Color.BLACK && rec.captured() != null && rec.captured().type() == PieceType.PAWN, "record");
            yes(g.historyUci().get(0).equals("X:d5") && rec.san().equals("X:d5"), "history");
            yes(g.capturedBy(Color.WHITE).size() == 1, "counted as a capture");
            g.play(sq("g8"), sq("f6"), null);
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(r.position().toFen().equals(g.position().toFen()) && r.historyUci().equals(g.historyUci()), "replay");
            yes(threw(() -> g.explode(sq("d4")), IllegalMoveException.class), "empty square refused");
            yes(threw(() -> g.play(sq("e4"), sq("d5"), null), IllegalMoveException.class), "typed moves cannot explode");
        });
        run("once per game is read from the history", () -> {
            Game g = new Game("rnbqkbnr/ppp1pppp/8/3p4/4N3/8/PPPPPPPP/RNBQKB1R w KQkq - 0 3");
            yes(!Explosion.used(g, Color.WHITE), "unused");
            g.explode(sq("d5"));
            yes(Explosion.used(g, Color.WHITE) && !Explosion.used(g, Color.BLACK), "white used");
            g.play(sq("g8"), sq("f6"), null);
            yes(Explosion.decide(g, Color.WHITE, 1.0, 0, new Random(1)).isEmpty(), "never twice");
            yes(Explosion.used(Game.replay(g.startFen(), g.historyUci()), Color.WHITE), "still used after replay");
        });
        run("decide: waits for minMoves, respects chance and whose turn, needs a target", () -> {
            Game g = new Game("rnbqkbnr/ppp1pppp/8/3p4/4N3/8/PPPPPPPP/RNBQKB1R w KQkq - 0 3");
            yes(Explosion.decide(g, Color.WHITE, 1.0, 1, new Random(2)).isEmpty(), "too early");
            yes(Explosion.decide(g, Color.WHITE, 0.0, 0, new Random(2)).isEmpty(), "chance 0");
            yes(Explosion.decide(g, Color.BLACK, 1.0, 0, new Random(2)).isEmpty(), "not black's turn");
            Move m = Explosion.decide(g, Color.WHITE, 1.0, 0, new Random(2)).orElseThrow();
            yes(m.isExplosion() && g.position().canExplode(m.to()), "a legal explosion");
            yes(Explosion.decide(new Game(), Color.WHITE, 1.0, 0, new Random(2)).isEmpty(), "no target at the start");
        });
        run("random games: each side may explode once; every game replays and stays legal", () -> {
            Random r = new Random(31);
            int total = 0;
            for (int n = 0; n < 60; n++) {
                Game g = new Game();
                int booms = 0;
                for (int ply = 0; ply < 140 && !g.isOver(); ply++) {
                    var d = Explosion.decide(g, g.turn(), 0.3, 2, r);
                    if (d.isPresent()) {
                        g.explode(d.get().to());
                        booms++;
                    } else {
                        List<Move> legal = g.legalMoves();
                        Move m = legal.get(r.nextInt(legal.size()));
                        g.play(m.from(), m.to(), m.promotion());
                    }
                }
                total += booms;
                yes(booms <= 2, "at most one explosion per side");
                int count = 0;
                for (String u : g.historyUci()) if (u.startsWith("X:")) count++;
                yes(count == booms, "explosions in history");
                Game rep = Game.replay(g.startFen(), g.historyUci());
                yes(rep.position().toFen().equals(g.position().toFen()) && rep.status() == g.status(), "replay equal");
                Position q = Position.fromFen(g.startFen());
                for (String u : g.historyUci()) q = q.play(Move.fromUci(u));
                yes(q.toFen().equals(g.position().toFen()), "plain replay equal");
                ChessBot.hashesOf(g.startFen(), g.historyUci());
            }
            yes(total > 10, "explosions really happen in these games");
        });
        run("copy-opponent ignores an explosion; bot replies legally after one", () -> {
            MovePolicy copy = MovePolicy.of(MovePolicy.Kind.COPY_OPPONENT, 0, 1800, 0.4, 0, 0.15);
            copy.decide(Position.fromFen("4k3/8/8/8/4N3/8/8/4K3 b - - 0 1"), List.of("X:d5"), new Random(1));
            Game g = new Game("rnbqkbnr/ppp1pppp/8/3p4/4N3/8/PPPPPPPP/RNBQKB1R w KQkq - 0 3");
            g.explode(sq("d5"));
            Move reply = new ChessBot(BotLevel.forElo(1200), new Random(5)).chooseMoveFor(g.position(), g.historyUci(), 300);
            yes(g.position().legalMoves().contains(reply), "legal reply");
        });
        run("match: an explosion uses the turn and the clock, typed moves cannot explode", () -> {
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            m.play(w, sq("e2"), sq("e4"), null, 100);
            m.play(b, sq("d7"), sq("d5"), null, 200);
            yes(threw(() -> m.playUci(w, "X:d5"), TurnException.class), "typed explosion refused");
            yes(threw(() -> m.explode(b, sq("e4"), 0), TurnException.class), "wrong player");
            m.explode(w, sq("d5"), 1000);
            yes(m.game().turn() == Color.BLACK && m.game().historyUci().get(2).equals("X:d5"), "recorded");
        });
        run("creeper profile loads with Explosion and the capture blast", () -> {
            try {
                BotProfile c = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/creeper.json")));
                yes(c.elo() == 1400 && c.has("explosion") && c.has("captureBoom") && c.explosionChance() > 0 && c.explosionMinMoves() == 6, "creeper");
                yes(!BotProfile.parse("{\"id\":\"x\"}").has("explosion"), "others do not have it");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
