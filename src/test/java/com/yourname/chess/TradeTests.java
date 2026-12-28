package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.Trade;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TurnException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

/** Tests for the Villager's Trading (the player may accept a trade offer; pieces of both sides leave the board): rules, history, offers, profile. */
public final class TradeTests {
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

    static Position fen(String f) {
        return Position.fromFen(f);
    }

    static Move trade(String give, String own1, String own2) {
        return Move.trade(sq(give), own1 == null ? -1 : sq(own1), own2 == null ? -1 : sq(own2));
    }

    // white (the trader) has a pawn a2 and a bishop e2; black has a pawn a7 and a rook d5; both kings far apart
    static final String BASE = "4k3/p7/8/3r4/8/8/P3B3/4K3 w - - 0 1";

    public static void main(String[] args) {
        run("uci: R:d5, R:d5e7, R:d5e7f7 round trip, other formats unchanged", () -> {
            Move none = Move.fromUci("R:d5");
            yes(none.isTrade() && none.from() == sq("d5") && none.to() == sq("d5") && none.extra() == -1 && none.tradeOwn().isEmpty(), "none");
            Move one = Move.fromUci("R:d5e7");
            yes(one.from() == sq("d5") && one.to() == sq("e7") && one.extra() == -1 && one.tradeOwn().equals(List.of(sq("e7"))), "one");
            Move two = Move.fromUci("R:d5e7f7");
            yes(two.extra() == sq("f7") && two.tradeOwn().equals(List.of(sq("e7"), sq("f7"))), "two");
            for (String u : new String[]{"R:d5", "R:d5e7", "R:d5e7f7"}) yes(Move.fromUci(u).toUci().equals(u), "round trip " + u);
            yes(Move.fromUci(u("R:d5e7")).equals(trade("d5", "e7", null)), "factory equals parse");
            yes(!one.isExplosion() && !one.isTeleport() && !one.isDrop() && !one.isIllegal() && !one.isSummon() && !one.isPass(), "only trade");
            yes(!Move.fromUci("e2e4").isTrade() && !Move.fromUci("X:e5").isTrade() && Move.fromUci("S:Q@e5").isSummon(), "others unchanged");
            yes(Move.fromUci("e2e4").extra() == -1, "ordinary move has no extra");
        });
        run("canTrade: allowed trades, none / one / two pieces", () -> {
            Position p = fen("4k3/pp6/8/3r4/8/8/PP2B3/4K3 w - - 0 1");
            yes(p.canTrade(trade("d5", null, null)), "for nothing");
            yes(p.canTrade(trade("d5", "e2", null)), "rook for bishop");
            yes(p.canTrade(trade("d5", "a2", "b2")), "rook for two pawns");
            yes(p.canTrade(trade("a7", "e2", null)), "pawn for bishop");
        });
        run("canTrade: never a king, never the mover's own piece as the given one, never an enemy piece as his own", () -> {
            Position p = fen(BASE);
            yes(!p.canTrade(trade("e8", null, null)), "enemy king");
            yes(!p.canTrade(trade("e2", null, null)), "given piece must be the opponent's");
            yes(!p.canTrade(trade("d5", "e1", null)), "own king");
            yes(!p.canTrade(trade("d5", "a7", null)), "an enemy piece is not his to give");
            yes(!p.canTrade(trade("d5", "c3", null)), "empty square");
            yes(!p.canTrade(trade("a1", null, null)), "empty given square");
            yes(!p.canTrade(trade("d5", "e2", "e2")), "the same piece twice");
            yes(!p.canTrade(new Move(sq("d5"), sq("d5"), null, false, false, false, false, true, sq("e2"))), "a second piece needs a first");
            yes(!p.canTrade(Move.fromUci("e2e4")), "not a trade");
            yes(!p.canTrade(null), "null");
        });
        run("canTrade: his own king must not be left in check, and a trade may not give check", () -> {
            Position pin = fen("4r2k/p7/8/8/8/8/P3B3/4K3 w - - 0 1"); // the bishop on e2 shields his king from the rook on e8
            yes(!pin.canTrade(trade("a7", "e2", null)), "would expose his own king");
            yes(pin.canTrade(trade("a7", "a2", null)), "another piece is fine");
            Position disc = fen("4k3/p7/8/8/4b3/8/P7/4R1K1 w - - 0 1"); // the bishop on e4 blocks his rook from the black king
            yes(!disc.canTrade(trade("e4", null, null)), "removing the blocker gives check");
            yes(disc.canTrade(trade("a7", null, null)), "removing a pawn does not");
        });
        run("canTrade: a trade may take the checker away (the king is not in check afterwards)", () -> {
            Position p = fen("k7/8/8/8/8/8/P7/r3K3 w - - 0 1");
            yes(p.inCheck(Color.WHITE), "set-up: he is in check");
            yes(p.canTrade(trade("a1", null, null)), "the checker is the given piece");
            Position q = fen("k7/p7/8/8/8/8/P7/r3K3 w - - 0 1");
            yes(!q.canTrade(trade("a7", null, null)), "the check stays: not allowed");
        });
        run("canTrade: never leaves the opponent without a move (no stalemate) or a dead draw", () -> {
            Position stale = fen("7k/5Q2/6p1/8/8/8/8/K7 w - - 0 1");
            yes(!stale.canTrade(trade("g6", null, null)), "would be a stalemate");
            Position bare = fen("4k3/8/8/3r4/8/8/4B3/4K3 w - - 0 1");
            yes(!bare.canTrade(trade("d5", "e2", null)), "king against king");
        });
        run("canTrade: castling rights of the removed squares go", () -> {
            Position p = fen("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
            Position after = p.play(trade("a8", "h1", null));
            String c = after.toFen().split(" ")[2];
            yes(c.equals("Qk"), "rights " + c);
            yes(after.turn() == Color.BLACK && after.pieceAt(sq("a8")) == null && after.pieceAt(sq("h1")) == null
                    && after.pieceAt(sq("h8")) != null && after.pieceAt(sq("a1")) != null, "board");
        });
        run("a trade is not a legal move, and typed commands cannot trade", () -> {
            Position p = fen(BASE);
            for (Move m : p.legalMoves()) yes(!m.isTrade(), "not generated");
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            m.play(w, sq("e2"), sq("e4"), null, 100);
            m.play(b, sq("d7"), sq("d5"), null, 200);
            yes(threw(() -> m.playUci(w, "R:d5"), TurnException.class), "typed trade refused");
            yes(threw(() -> m.trade(b, Move.trade(sq("d5"), -1, -1), 0), TurnException.class), "wrong player");
            yes(threw(() -> m.trade(w, Move.trade(sq("e1"), -1, -1), 0), IllegalMoveException.class), "an illegal trade is refused by the game");
            m.trade(w, Move.trade(sq("d5"), sq("a2"), -1), 1000);
            yes(m.game().turn() == Color.BLACK && m.game().historyUci().get(2).equals("R:d5a2"), "recorded, turn passed");
        });
        run("Game.trade: history, captured piece, replay and repetition memory", () -> {
            Game g = new Game(BASE);
            MoveRecord rec = g.trade(trade("d5", "e2", null));
            yes(g.historyUci().equals(List.of("R:d5e2")) && rec.move().isTrade() && rec.captured() != null
                    && rec.captured().type().name().equals("ROOK") && rec.mover() == Color.WHITE, "record");
            yes(g.turn() == Color.BLACK && g.position().pieceAt(sq("d5")) == null && g.position().pieceAt(sq("e2")) == null, "position");
            Game again = Game.replay(g.startFen(), g.historyUci());
            yes(again.position().toFen().equals(g.position().toFen()) && again.historyUci().equals(g.historyUci()), "replay");
            yes(threw(() -> new Game(BASE).trade(trade("e8", null, null)), IllegalMoveException.class), "refused");
            Game over = new Game(BASE);
            over.resign(Color.BLACK);
            yes(threw(() -> over.trade(trade("d5", null, null)), IllegalMoveException.class), "not after the game ended");
        });
        run("offer: every offer is allowed by the rules and can be worded; all three kinds appear", () -> {
            Random rnd = new Random(7);
            int none = 0, one = 0, two = 0;
            for (int g = 0; g < 40; g++) {
                Game game = new Game();
                for (int ply = 0; ply < 60 && !game.isOver(); ply++) {
                    if (ply % 2 == 0 && ply > 6) {
                        Optional<Move> o = Trade.offer(game.position(), rnd);
                        if (o.isPresent()) {
                            Move m = o.get();
                            yes(game.position().canTrade(m), "allowed " + m.toUci());
                            String text = Trade.describe(game.position(), m);
                            yes(text.startsWith("your ") && text.contains(" for "), "text " + text);
                            yes(Trade.done(game.position(), m).endsWith("left the board.") || Trade.done(game.position(), m).endsWith("for nothing."), "done text");
                            int n = m.tradeOwn().size();
                            if (n == 0) none++;
                            else if (n == 1) one++;
                            else two++;
                        }
                    }
                    List<Move> legal = game.legalMoves();
                    Move mv = legal.get(rnd.nextInt(legal.size()));
                    game.play(mv.from(), mv.to(), mv.promotion());
                }
            }
            yes(none > 0 && one > 0 && two > 0, "kinds none=" + none + " one=" + one + " two=" + two);
            yes(one > none && one > two, "one piece is the usual offer");
        });
        run("describe and done: exact words", () -> {
            Position p = fen("4k3/pp6/8/3r4/8/8/PP2B3/4K3 w - - 0 1");
            yes(Trade.describe(p, trade("d5", "e2", null)).equals("your rook on d5 for his bishop on e2"), Trade.describe(p, trade("d5", "e2", null)));
            yes(Trade.describe(p, trade("d5", "a2", "b2")).equals("your rook on d5 for his pawn on a2 and his pawn on b2"), "two");
            yes(Trade.describe(p, trade("a7", null, null)).equals("your pawn on a7 for absolutely nothing"), "nothing");
            yes(Trade.done(p, trade("d5", "e2", null)).equals("The player's rook on d5 and his bishop on e2 left the board."), Trade.done(p, trade("d5", "e2", null)));
            yes(Trade.done(p, trade("a7", null, null)).equals("The player's pawn on a7 left the board for nothing."), "done nothing");
        });
        run("decide: waits for minMoves, chance 0 never, chance 1 offers, only on his turn", () -> {
            Game g = new Game();
            Random rnd = new Random(3);
            yes(Trade.decide(g, Color.WHITE, 1.0, 4, rnd).isEmpty(), "too early");
            yes(Trade.decide(g, Color.BLACK, 1.0, 0, rnd).isEmpty(), "not his turn");
            for (String u : new String[]{"e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6", "d2d3", "f8c5"}) {
                Move m = Move.fromUci(u);
                g.play(m.from(), m.to(), m.promotion());
            }
            yes(Trade.decide(g, Color.WHITE, 0.0, 4, rnd).isEmpty(), "chance 0");
            Optional<Move> o = Trade.decide(g, Color.WHITE, 1.0, 4, rnd);
            yes(o.isPresent() && g.position().canTrade(o.get()), "offers a valid trade");
            int hits = 0;
            for (int i = 0; i < 2000; i++) if (Trade.decide(g, Color.WHITE, 0.12, 4, rnd).isPresent()) hits++;
            yes(hits > 150 && hits < 330, "about 12%: " + hits);
        });
        run("whole games: accepted trades keep both kings, replay equal, only valid positions", () -> {
            Random rnd = new Random(11);
            int trades = 0;
            for (int g = 0; g < 80; g++) {
                Game game = new Game();
                for (int ply = 0; ply < 120 && !game.isOver(); ply++) {
                    if (game.turn() == Color.WHITE) {
                        Optional<Move> o = Trade.decide(game, Color.WHITE, 0.3, 2, rnd);
                        if (o.isPresent() && rnd.nextBoolean()) { // the player says yes half of the time
                            game.trade(o.get());
                            trades++;
                            continue;
                        }
                    }
                    List<Move> legal = game.legalMoves();
                    if (legal.isEmpty()) break;
                    Move mv = legal.get(rnd.nextInt(legal.size()));
                    game.play(mv.from(), mv.to(), mv.promotion());
                }
                Position pos = game.position();
                int kings = 0;
                for (int s = 0; s < 64; s++) if (pos.pieceAt(s) != null && pos.pieceAt(s).type().name().equals("KING")) kings++;
                yes(kings == 2, "both kings alive");
                Game again = Game.replay(game.startFen(), game.historyUci());
                yes(again.position().toFen().equals(pos.toFen()), "replay equal");
                yes(game.status() != Game.Status.STALEMATE || !game.history().isEmpty(), "sane");
            }
            yes(trades > 100, "trades happened: " + trades);
        });
        run("a trade never ends the game by itself", () -> {
            Random rnd = new Random(5);
            for (int g = 0; g < 60; g++) {
                Game game = new Game();
                for (int ply = 0; ply < 100 && !game.isOver(); ply++) {
                    if (game.turn() == Color.WHITE) {
                        Optional<Move> o = Trade.decide(game, Color.WHITE, 0.5, 0, rnd);
                        if (o.isPresent()) {
                            game.trade(o.get());
                            yes(!game.isOver(), "no end by trade");
                            continue;
                        }
                    }
                    List<Move> legal = game.legalMoves();
                    if (legal.isEmpty()) break;
                    Move mv = legal.get(rnd.nextInt(legal.size()));
                    game.play(mv.from(), mv.to(), mv.promotion());
                }
            }
        });
        run("villager profile: trading ability, defaults, others do not have it", () -> {
            try {
                BotProfile v = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/villager.json")));
                yes(v.elo() == 1000 && v.has("trading") && v.tradeChance() > 0 && v.tradeChance() < 0.5 && v.tradeMinMoves() == 4, "villager");
                yes(v.pawnCaptureBonusCp() == 60, "still loves pawns");
                BotProfile x = BotProfile.parse("{\"id\":\"x\"}");
                yes(!x.has("trading") && x.tradeChance() == Trade.DEFAULT_CHANCE, "defaults");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }

    private static String u(String s) {
        return s;
    }
}
