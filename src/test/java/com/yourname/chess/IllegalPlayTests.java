package com.yourname.chess;

import com.yourname.chess.bots.Abilities;
import com.yourname.chess.bots.BotMemory;
import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.bots.Commentator;
import com.yourname.chess.bots.GameEvent;
import com.yourname.chess.bots.MoveFacts;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.Analyzer;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.IllegalPlay;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.Overlay;
import com.yourname.chess.match.TurnException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Tests for Marloww's Illegal moves (every turn an illegal move with a piece other than the king, the king moves normally):
 * the rules in {@code Position.canPlayIllegal}, the history entry, replay, the decision code and the profile.
 */
public final class IllegalPlayTests {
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

    static Move randomLegal(Game g, Random r) {
        List<Move> legal = g.legalMoves();
        return legal.get(r.nextInt(legal.size()));
    }

    public static void main(String[] args) {
        run("uci: I:a1a5 round trip, other formats unchanged", () -> {
            Move m = Move.fromUci("I:a1a5");
            yes(m.isIllegal() && m.from() == sq("a1") && m.to() == sq("a5") && m.promotion() == null, "parsed");
            yes(m.toUci().equals("I:a1a5") && m.equals(Move.illegal(sq("a1"), sq("a5"))), "text");
            yes(!m.equals(new Move(sq("a1"), sq("a5"), null)), "differs from a normal move");
            yes(!m.isTeleport() && !m.isDrop() && !m.isExplosion() && !m.isPass(), "only illegal");
            Move t = Move.fromUci("T:g1e6");
            yes(t.isTeleport() && !t.isIllegal() && Move.fromUci("e2e4").equals(new Move(sq("e2"), sq("e4"), null)), "others unchanged");
            yes(Move.fromUci("X:e5").isExplosion() && Move.fromUci("P@e3").isDrop() && Move.fromUci("0000").isPass(), "others");
        });
        run("canPlayIllegal: jumps, wrong directions and own pieces are allowed", () -> {
            Position p = Position.start();
            yes(p.canPlayIllegal(sq("a1"), sq("a5")), "rook jumps over its own pawn");
            yes(p.canPlayIllegal(sq("a1"), sq("a2")), "rook takes its own pawn");
            yes(p.canPlayIllegal(sq("g1"), sq("g5")), "knight moves straight");
            yes(p.canPlayIllegal(sq("c1"), sq("c4")), "bishop moves straight");
            yes(p.canPlayIllegal(sq("d1"), sq("g7")), "queen takes a pawn the wrong way");
            yes(p.canPlayIllegal(sq("e2"), sq("e5")), "pawn marches three squares");
            yes(p.canPlayIllegal(sq("d1"), sq("d2")), "queen takes its own pawn");
        });
        run("canPlayIllegal: legal moves, kings, wrong side and same square are refused", () -> {
            Position p = Position.start();
            yes(!p.canPlayIllegal(sq("g1"), sq("f3")), "a legal move is not an illegal move");
            yes(!p.canPlayIllegal(sq("e2"), sq("e4")), "a legal pawn move");
            yes(!p.canPlayIllegal(sq("e1"), sq("e4")), "the king never plays illegally");
            yes(!p.canPlayIllegal(sq("a1"), sq("e1")), "never onto its own king");
            yes(!p.canPlayIllegal(sq("g8"), sq("f6")), "not the opponent's piece");
            yes(!p.canPlayIllegal(sq("a3"), sq("a4")), "empty source");
            yes(!p.canPlayIllegal(sq("a1"), sq("a1")), "same square");
            yes(!p.canPlayIllegal(-1, 5) && !p.canPlayIllegal(5, 64), "off the board");
        });
        run("an illegal move never takes a king", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/8/8/R3K3 w - - 0 1");
            yes(!p.canPlayIllegal(sq("a1"), sq("e8")), "the enemy king cannot be taken");
            yes(p.canPlayIllegal(sq("a1"), sq("b5")), "other squares are fine");
            Position q = Position.fromFen("4k3/8/8/8/8/8/8/4K2R w - - 0 1");
            for (int to = 0; to < 64; to++) {
                if (q.canPlayIllegal(sq("h1"), to)) yes(to != sq("e8") && to != sq("e1"), "never onto a king");
            }
        });
        run("a pawn may not land on a back rank", () -> {
            Position p = Position.fromFen("k7/8/8/8/8/8/4P3/4K3 w - - 0 1");
            yes(p.canPlayIllegal(sq("e2"), sq("c7")), "rank 7 is fine");
            yes(!p.canPlayIllegal(sq("e2"), sq("e8")) && !p.canPlayIllegal(sq("e2"), sq("h8")), "rank 8");
            yes(!p.canPlayIllegal(sq("e2"), sq("a1")) && !p.canPlayIllegal(sq("e2"), sq("h1")), "rank 1");
        });
        run("an illegal move may not leave his own king in check, but may block or take the checker", () -> {
            Position p = Position.fromFen("4r1k1/8/8/8/8/8/R7/4K3 w - - 0 1"); // the e8 rook checks e1
            yes(!p.canPlayIllegal(sq("a2"), sq("a5")), "does not help");
            yes(p.canPlayIllegal(sq("a2"), sq("e4")), "blocks");
            yes(p.canPlayIllegal(sq("a2"), sq("e8")), "takes the checker");
            Position pin = Position.fromFen("4r1k1/8/8/8/8/8/4B3/4K3 w - - 0 1"); // bishop pinned on the e-file
            yes(!pin.canPlayIllegal(sq("e2"), sq("a6")), "unpinning is not allowed");
            yes(pin.canPlayIllegal(sq("e2"), sq("e4")), "staying on the pin line is fine");
        });
        run("an illegal move may give check and checkmate, but never stalemate or a dead draw", () -> {
            Position check = Position.fromFen("4k3/8/8/8/8/8/R7/4K3 w - - 0 1");
            yes(check.canPlayIllegal(sq("a2"), sq("h8")), "an illegal check is allowed (rook h8 checks along the eighth rank)");
            Position mate = Position.fromFen("7k/8/5K2/8/8/8/8/2Q5 w - - 0 1");
            yes(mate.canPlayIllegal(sq("c1"), sq("g7")), "an illegal checkmate is allowed: he has to earn it");
            Position stale = Position.fromFen("7k/8/8/8/8/8/8/K1Q5 w - - 0 1");
            yes(!stale.canPlayIllegal(sq("c1"), sq("g6")), "never a stalemate");
            Position dead = Position.fromFen("k7/8/8/8/8/8/6p1/K1N5 w - - 0 1");
            yes(!dead.canPlayIllegal(sq("c1"), sq("g2")), "taking the last pawn would leave K+N v K");
            yes(dead.canPlayIllegal(sq("c1"), sq("h5")), "other moves are fine");
        });
        run("illegal move changes only what it should", () -> {
            Position p = Position.fromFen("r3k2r/8/8/8/4P3/8/8/R3K2R w KQkq - 5 10");
            Position a = p.play(Move.illegal(sq("a1"), sq("b3")));
            yes(a.toFen().equals("r3k2r/8/8/8/4P3/1R6/8/4K2R b Kkq - 0 10"), a.toFen()); // lost queenside right
            Position b = p.play(Move.illegal(sq("h1"), sq("a8")));
            yes(b.toFen().equals("R3k2r/8/8/8/4P3/8/8/R3K3 b Qk - 0 10"), b.toFen()); // h1 rook moved, a8 rook taken
            Position ep = Position.fromFen("4k3/8/8/8/4Pp2/8/8/4K2R b - e3 0 1");
            yes(ep.play(Move.illegal(sq("f4"), sq("f6"))).enPassantSquare() < 0, "en passant right is gone");
        });
        run("an illegal move is never among the legal moves", () -> {
            Position p = Position.start();
            for (Move m : p.legalMoves()) yes(!m.isIllegal(), "not generated as a move");
            yes(!p.legalMoves().contains(Move.illegal(sq("a1"), sq("a5"))), "not a legal move");
        });
        run("Game.illegalMove: turn passes, history keeps I:a1a2, captured own pawn recorded, replay is identical", () -> {
            Game g = new Game();
            MoveRecord rec = g.illegalMove(sq("a1"), sq("a2"));
            yes(g.turn() == Color.BLACK, "black to move");
            yes(rec.san().equals("I:a1a2") && g.historyUci().get(0).equals("I:a1a2"), "history");
            yes(rec.piece() == PieceType.ROOK && rec.captured() != null && rec.captured().color() == Color.WHITE
                    && rec.captured().type() == PieceType.PAWN, "took its own pawn");
            g.play(sq("e7"), sq("e5"), null);
            g.illegalMove(sq("b1"), sq("b5"));
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(r.position().toFen().equals(g.position().toFen()), "same position");
            yes(r.historyUci().equals(g.historyUci()), "same history");
            yes(r.status() == g.status(), "same status");
        });
        run("Game.illegalMove: refuses legal moves, kings and typed moves cannot play illegally", () -> {
            Game g = new Game();
            yes(threw(() -> g.illegalMove(sq("g1"), sq("f3")), IllegalMoveException.class), "a legal move");
            yes(threw(() -> g.illegalMove(sq("e1"), sq("e4")), IllegalMoveException.class), "the king");
            yes(threw(() -> g.play(sq("a1"), sq("a5"), null), IllegalMoveException.class), "typed moves stay legal");
            yes(g.history().isEmpty(), "nothing happened");
        });
        run("an illegal checkmate ends the game for real", () -> {
            Game g = new Game("7k/8/5K2/8/8/8/8/2Q5 w - - 0 1");
            MoveRecord rec = g.illegalMove(sq("c1"), sq("g7"));
            yes(rec.check(), "it gives check");
            yes(g.isOver() && g.status() == Game.Status.CHECKMATE && g.winner() == Color.WHITE, "white wins by checkmate");
            yes(IllegalPlay.decide(g, Color.BLACK, 1.0, 1.0, new Random(1)).isEmpty(), "nothing after the game ends");
        });
        run("decide: whose turn, king chance, best chance", () -> {
            Game g = new Game("4k3/8/8/8/8/8/P7/4K3 w - - 0 1");
            yes(IllegalPlay.decide(g, Color.BLACK, 1.0, 1.0, new Random(1)).isEmpty(), "not black's turn");
            for (int i = 0; i < 20; i++) {
                Move k = IllegalPlay.decide(g, Color.WHITE, 1.0, 0.5, new Random(i)).orElseThrow();
                yes(!k.isIllegal() && g.position().legalMoves().contains(k)
                        && g.position().pieceAt(k.from()).type() == PieceType.KING, "king chance 1: a legal king move");
                Move m = IllegalPlay.decide(g, Color.WHITE, 0.0, 0.5, new Random(i)).orElseThrow();
                yes(m.isIllegal() && g.position().canPlayIllegal(m.from(), m.to()), "king chance 0: an allowed illegal move");
                yes(g.position().pieceAt(m.from()).type() != PieceType.KING, "never the king");
            }
            Game start = new Game(); // the king cannot move at the start, so even king chance 1 gives an illegal move
            yes(IllegalPlay.decide(start, Color.WHITE, 1.0, 0.5, new Random(2)).orElseThrow().isIllegal(), "no king move to play");
        });
        run("choose: best chance 1 takes the best looking candidate (a free queen beats most things)", () -> {
            Position p = Position.fromFen("4k3/8/8/3q4/8/8/8/R3K2R w - - 0 1");
            int taken = 0;
            for (int i = 0; i < 40; i++) {
                Move m = IllegalPlay.choose(p, 1.0, new Random(i)).orElseThrow();
                if (m.to() == sq("d5")) taken++;
            }
            yes(taken > 0, "sometimes he sees the queen among his candidates");
            for (int i = 0; i < 40; i++) {
                Move m = IllegalPlay.choose(p, 1.0, new Random(100 + i)).orElseThrow();
                yes(p.canPlayIllegal(m.from(), m.to()), "always allowed");
            }
        });
        run("random games: only illegal moves and king moves, never a king taken, replays and bot layer survive", () -> {
            Random r = new Random(7);
            int illegal = 0, kingMoves = 0, ownTakes = 0, fallbacks = 0, mates = 0;
            for (int n = 0; n < 60; n++) {
                Game g = new Game();
                Color marloww = n % 2 == 0 ? Color.WHITE : Color.BLACK;
                for (int ply = 0; ply < 140 && !g.isOver(); ply++) {
                    if (g.turn() == marloww) {
                        var d = IllegalPlay.decide(g, marloww, 0.2, 0.4, r);
                        if (d.isPresent() && d.get().isIllegal()) {
                            MoveRecord rec = g.illegalMove(d.get().from(), d.get().to());
                            illegal++;
                            if (rec.captured() != null && rec.captured().color() == marloww) ownTakes++;
                            yes(rec.captured() == null || rec.captured().type() != PieceType.KING, "no king was taken");
                            yes(g.status() != Game.Status.STALEMATE && g.status() != Game.Status.DRAW_INSUFFICIENT_MATERIAL,
                                    "an illegal move never ends in a stalemate or dead draw");
                        } else if (d.isPresent()) {
                            Move m = d.get();
                            yes(g.position().pieceAt(m.from()).type() == PieceType.KING, "a normal move is only ever a king move");
                            g.play(m.from(), m.to(), m.promotion());
                            kingMoves++;
                        } else {
                            Move m = randomLegal(g, r); // the fallback: never expected, but the match must not get stuck
                            g.play(m.from(), m.to(), m.promotion());
                            fallbacks++;
                        }
                    } else {
                        Move m = randomLegal(g, r);
                        g.play(m.from(), m.to(), m.promotion());
                    }
                    yes(g.position().kingSquare(Color.WHITE) >= 0 && g.position().kingSquare(Color.BLACK) >= 0, "both kings are still there");
                }
                if (g.status() == Game.Status.CHECKMATE && g.winner() == marloww) mates++;
                Game rep = Game.replay(g.startFen(), g.historyUci());
                yes(rep.position().toFen().equals(g.position().toFen()), "replay equal");
                yes(rep.status() == g.status(), "same status");
                Position q = Position.fromFen(g.startFen());
                for (String u : g.historyUci()) q = q.play(Move.fromUci(u)); // the bot layer replays like this
                yes(q.toFen().equals(g.position().toFen()), "plain replay equal");
                ChessBot.hashesOf(g.startFen(), g.historyUci()); // must not throw
            }
            yes(illegal > 200, "he really plays illegal moves: " + illegal);
            yes(kingMoves > 20, "and sometimes moves his king: " + kingMoves);
            yes(ownTakes > 10, "and takes his own pieces: " + ownTakes);
            System.out.println("       (illegal " + illegal + ", king moves " + kingMoves + ", own takes " + ownTakes
                    + ", fallbacks " + fallbacks + ", Marloww mates " + mates + ")");
        });
        run("engine bots reply legally and the judging code copes after illegal moves", () -> {
            Random r = new Random(11);
            for (int n = 0; n < 6; n++) {
                Game g = new Game();
                ChessBot bot = new ChessBot(BotLevel.forElo(1200), new Random(n));
                for (int ply = 0; ply < 24 && !g.isOver(); ply++) {
                    if (g.turn() == Color.WHITE) {
                        var d = IllegalPlay.decide(g, Color.WHITE, 0.2, 0.4, r);
                        if (d.isEmpty()) break;
                        Move m = d.get();
                        if (m.isIllegal()) g.illegalMove(m.from(), m.to());
                        else g.play(m.from(), m.to(), m.promotion());
                    } else {
                        Position before = g.position();
                        Move reply = bot.chooseMoveFor(before, g.historyUci(), 60);
                        yes(before.legalMoves().contains(reply), "the bot replies legally");
                        Analyzer.Result res = Analyzer.analyse(before, reply, 20000, 4); // as BotService.judge does
                        MoveRecord rec = g.play(reply.from(), reply.to(), reply.promotion());
                        MoveFacts.build(g.startFen(), g.historyUci(), rec, Color.WHITE, res);
                    }
                }
            }
        });
        run("overlay marks an illegal move's squares", () -> {
            Game g = new Game();
            g.illegalMove(sq("a1"), sq("a5"));
            var plan = Overlay.plan(g, null);
            yes(plan.get(sq("a5")) == Overlay.Mark.LAST_TO && plan.get(sq("a1")) == Overlay.Mark.LAST_FROM, "overlay");
        });
        run("match: an illegal move uses the turn and the clock, typed moves cannot play it", () -> {
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            yes(threw(() -> m.playUci(w, "I:a1a5"), TurnException.class), "typed illegal move refused");
            yes(threw(() -> m.illegalMove(b, sq("a8"), sq("a4"), 0), TurnException.class), "wrong player");
            m.illegalMove(w, sq("a1"), sq("a5"), 1000);
            yes(m.game().turn() == Color.BLACK && m.currentTurn().get().player().equals(b), "black's turn");
            m.play(b, sq("e7"), sq("e6"), null, 2000);
            yes(m.game().historyUci().get(0).equals("I:a1a5"), "recorded");
        });
        run("marloww profile loads with Illegal moves and no search", () -> {
            try {
                BotProfile p = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/marloww.json")));
                yes(p.id().equals("marloww") && p.elo() == 800, "marloww");
                yes(p.has(Abilities.ILLEGAL_MOVES), "has the ability");
                yes(p.illegalKingChance() == 0.2 && p.illegalBestChance() == 0.4, "numbers");
                yes(!p.calculates(), "he prepares nothing on the player's turn");
                yes(!BotProfile.parse("{\"id\":\"x\"}").has(Abilities.ILLEGAL_MOVES), "others do not have it");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        run("roster: Marloww is found by name with his profile and dialogue, and all 22 bots have a profile", () -> {
            var roster = BotLayerTests.roster();
            for (String n : new String[]{"marloww", "Marloww"}) yes(roster.find(n).isPresent(), n);
            var e = roster.get("marloww").orElseThrow();
            yes(e.profile().has(Abilities.ILLEGAL_MOVES) && e.profile().name().equals("Marloww"), "profile");
            yes(e.dialogue() != null, "dialogue");
            yes(roster.ids().size() == 22 && roster.get("chatgpt").isPresent(), "22 bots with a profile: " + roster.ids().size());
        });

        run("dialogue: his own capture, a queen and a quiet pawn capture are reacted to from the record alone", () -> {
            var e = BotLayerTests.roster().get("marloww").orElseThrow();
            Game g = new Game();
            MoveRecord own = g.illegalMove(sq("a1"), sq("a2")); // takes his own pawn
            var s1 = Commentator.reactIllegal(e.profile(), e.dialogue(), new BotMemory(), own, Color.WHITE, new Random(1));
            yes(s1.isPresent() && s1.get().event() == GameEvent.CAPTURING_HIS_OWN_PIECE && s1.get().line() != null, "own piece line");
            yes(Commentator.reactIllegal(e.profile(), e.dialogue(), new BotMemory(), own, Color.BLACK, new Random(1)).isEmpty(),
                    "only the mover speaks");
            BotMemory muted = new BotMemory();
            muted.muted = true;
            yes(Commentator.reactIllegal(e.profile(), e.dialogue(), muted, own, Color.WHITE, new Random(1)).isEmpty(), "muted");

            Game q = new Game("4k3/8/8/3q4/8/8/8/R3K2R w - - 0 1");
            MoveRecord takeQueen = q.illegalMove(sq("a1"), sq("d5")); // a1 to d5 is not a rook move
            var s2 = Commentator.reactIllegal(e.profile(), e.dialogue(), new BotMemory(), takeQueen, Color.WHITE, new Random(2));
            yes(s2.isPresent() && s2.get().event() == GameEvent.CAPTURING_A_QUEEN, "queen line");

            Game q2 = new Game("4k3/8/8/8/8/8/8/R3K2R w - - 0 1");
            MoveRecord quiet = q2.illegalMove(sq("a1"), sq("b5")); // takes nothing
            yes(Commentator.reactIllegal(e.profile(), e.dialogue(), new BotMemory(), quiet, Color.WHITE, new Random(3)).isEmpty(),
                    "no capture, nothing to say");
            Game p = new Game("4k3/8/8/3p4/8/8/8/R3K2R w - - 0 1");
            MoveRecord takePawn = p.illegalMove(sq("a1"), sq("d5"));
            BotMemory spoke = new BotMemory();
            spoke.movesSeen = 5;
            spoke.lastSpokeAt = 5; // he spoke this very move: the quiet rule applies to a pawn
            yes(Commentator.reactIllegal(e.profile(), e.dialogue(), spoke, takePawn, Color.WHITE, new Random(4)).isEmpty(), "quiet rule");
            Game n = new Game();
            MoveRecord normal = n.play(sq("e2"), sq("e4"), null);
            yes(Commentator.reactIllegal(e.profile(), e.dialogue(), new BotMemory(), normal, Color.WHITE, new Random(5)).isEmpty(),
                    "a normal move is the ordinary commentary's business");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
