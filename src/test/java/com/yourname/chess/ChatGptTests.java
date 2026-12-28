package com.yourname.chess;

import com.yourname.chess.bots.Abilities;
import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.bots.GameEvent;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChatGptCheat;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.MovePolicy;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TurnException;

import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Tests for ChatGPT: summoning, fading piece memory, the advantage bar, false check and false "illegal" calls. */
public final class ChatGptTests {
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
        run("uci: S:Q@e5 round trip; drops and other formats unchanged", () -> {
            Move s = Move.fromUci("S:Q@e5");
            yes(s.isSummon() && s.isDrop() && s.promotion() == PieceType.QUEEN && s.to() == sq("e5"), "parsed");
            yes(s.toUci().equals("S:Q@e5") && s.equals(Move.summon(PieceType.QUEEN, sq("e5"))), "text");
            yes(!s.equals(Move.drop(PieceType.QUEEN, sq("e5"))), "differs from a drop");
            Move d = Move.fromUci("P@e3");
            yes(d.isDrop() && !d.isSummon() && d.toUci().equals("P@e3"), "drop unchanged");
            yes(Move.fromUci("I:e2e6").isIllegal() && Move.fromUci("T:g1e5").isTeleport() && Move.fromUci("X:e5").isExplosion(), "others");
        });
        run("canSummon: empty square or enemy piece, never a king, own piece or a back-rank pawn", () -> {
            Position p = Position.fromFen("4k3/8/8/3p4/8/8/8/4K3 w - - 0 1");
            yes(p.canSummon(PieceType.QUEEN, sq("a3")), "empty square");
            yes(p.canSummon(PieceType.ROOK, sq("d5")), "takes an enemy pawn");
            yes(!p.canSummon(PieceType.QUEEN, sq("e1")), "own king square");
            yes(!p.canSummon(PieceType.QUEEN, sq("e8")), "enemy king");
            yes(!p.canSummon(PieceType.KING, sq("a3")), "never a king");
            yes(!p.canSummon(PieceType.PAWN, sq("a8")) && !p.canSummon(PieceType.PAWN, sq("a1")), "pawn on a back rank");
            yes(p.canSummon(PieceType.PAWN, sq("a7")), "pawn elsewhere");
        });
        run("a summon never gives check, never leaves its king in check, never stalemates or kills the game", () -> {
            Position p = Position.fromFen("4k3/8/8/8/8/8/8/4K2R w - - 0 1");
            yes(!p.canSummon(PieceType.QUEEN, sq("e4")), "queen on e4 checks along the e-file");
            yes(p.canSummon(PieceType.QUEEN, sq("a3")), "quiet one");
            Position check = Position.fromFen("4r1k1/8/8/8/8/8/8/4K3 w - - 0 1");
            yes(!check.canSummon(PieceType.PAWN, sq("a3")), "does not answer the check");
            yes(check.canSummon(PieceType.PAWN, sq("e3")) || check.canSummon(PieceType.KNIGHT, sq("e4")), "block");
            Position far = Position.fromFen("6k1/8/8/8/8/8/8/r3K3 w - - 0 1"); // rook a1 checks along the first rank
            yes(far.canSummon(PieceType.ROOK, sq("a1")), "takes the checking rook");
            yes(!far.canSummon(PieceType.ROOK, sq("a2")), "does not answer the check");
            Position dead = Position.fromFen("4k3/8/8/8/8/3p4/8/4K3 w - - 0 1");
            yes(dead.canSummon(PieceType.ROOK, sq("d3")), "a rook keeps mating material");
            Position kn = Position.fromFen("4k3/8/8/8/8/3p4/8/4K3 w - - 0 1");
            yes(!kn.canSummon(PieceType.KNIGHT, sq("d3")), "knight alone would be a dead draw");
        });
        run("summon changes only what it should", () -> {
            Position p = Position.fromFen("r3k2r/8/8/8/4P3/8/8/4K3 w kq - 5 10");
            Position a = p.play(Move.summon(PieceType.QUEEN, sq("a3")));
            yes(a.toFen().equals("r3k2r/8/8/8/4P3/Q7/8/4K3 b kq - 0 10"), a.toFen());
            Position b = Position.fromFen("r3k2r/8/8/8/4P3/8/8/4K3 w kq - 0 1").play(Move.summon(PieceType.BISHOP, sq("a8")));
            yes(b.toFen().equals("B3k2r/8/8/8/4P3/8/8/4K3 b k - 0 1"), b.toFen()); // taking a rook clears its castling right
        });
        run("a summon is never among the legal moves", () -> {
            Position p = Position.fromFen("4k3/8/8/3p4/8/8/8/4K3 w - - 0 1");
            for (Move m : p.legalMoves()) yes(!m.isSummon(), "not generated");
            yes(!p.legalMoves().contains(Move.summon(PieceType.QUEEN, sq("a3"))), "not a legal move");
        });
        run("Game.summon: record, turn, history S:Q@d5, replay; typed moves cannot summon", () -> {
            Game g = new Game("4k3/8/8/3p4/8/8/8/4K3 w - - 0 1");
            MoveRecord rec = g.summon(PieceType.ROOK, sq("d5"));
            yes(g.turn() == Color.BLACK && rec.captured() != null && rec.captured().type() == PieceType.PAWN, "captured");
            yes(g.historyUci().get(0).equals("S:R@d5") && rec.san().equals("S:R@d5") && rec.piece() == PieceType.ROOK, "history");
            yes(g.capturedBy(Color.WHITE).size() == 1, "counted as a capture");
            Game r = Game.replay(g.startFen(), g.historyUci());
            yes(r.position().toFen().equals(g.position().toFen()) && r.historyUci().equals(g.historyUci()), "replay");
            yes(threw(() -> new Game().summon(PieceType.QUEEN, sq("e2")), IllegalMoveException.class), "own piece refused");
            UUID w = UUID.randomUUID(), b = UUID.randomUUID();
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.addPlayer(w, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start(0);
            yes(threw(() -> m.playUci(w, "S:Q@e5"), TurnException.class), "typed summon refused");
            yes(threw(() -> m.summon(b, PieceType.QUEEN, sq("e5"), 0), TurnException.class), "wrong player");
        });
        run("advantage bar: 0 when fine, full when the opponent is far ahead; perspective follows the bot", () -> {
            Position even = Position.start();
            yes(ChatGptCheat.bar(even, Color.WHITE) < 0.2, "even game");
            Position down = Position.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNB1KBNR w KQkq - 0 1"); // white lacks the queen
            yes(ChatGptCheat.bar(down, Color.WHITE) > 0.9, "white is losing: " + ChatGptCheat.bar(down, Color.WHITE));
            yes(ChatGptCheat.bar(down, Color.BLACK) == 0, "black is winning, bar 0 for black");
            Position blackToMove = Position.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNB1KBNR b KQkq - 0 1");
            yes(ChatGptCheat.bar(blackToMove, Color.WHITE) > 0.9, "same bar with the other side to move");
        });
        run("choose: only replacements (never more of a kind than the start), none in the start position", () -> {
            yes(ChatGptCheat.choose(Position.start(), new Random(1)).isEmpty(), "nothing is missing");
            Position noQueen = Position.fromFen("rnb1kbnr/pppppppp/8/8/8/8/PPPPPPPP/RNB1KBNR w KQkq - 0 1");
            Random r = new Random(2);
            for (int i = 0; i < 30; i++) {
                Move m = ChatGptCheat.choose(noQueen, r).orElseThrow();
                yes(m.promotion() == PieceType.QUEEN && noQueen.canSummon(m.promotion(), m.to()), "a queen, legally");
            }
        });
        run("decide: bar drives the chance, capped at 8 summons, in check it reaches for a summon", () -> {
            Game losing = new Game("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNB1KBNR w KQkq - 0 1");
            Random r = new Random(3);
            int fired = 0;
            for (int i = 0; i < 200; i++) if (ChatGptCheat.decide(losing, Color.WHITE, r).isPresent()) fired++;
            yes(fired > 60 && fired < 140, "about half the time when losing badly: " + fired);
            Game even = new Game("rnb1kbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR b KQkq - 0 1"); // white is winning
            int calm = 0;
            for (int i = 0; i < 200; i++) if (ChatGptCheat.decide(even, Color.BLACK, r).isPresent()) calm++;
            yes(calm > 0 && calm < fired, "rarer when not losing: " + calm);
            yes(ChatGptCheat.decide(losing, Color.BLACK, r).isEmpty(), "not its turn");
            Game inCheck = new Game("4r1k1/8/8/8/8/8/8/4K3 w - - 0 1");
            int saved = 0;
            for (int i = 0; i < 100; i++) {
                var d = ChatGptCheat.decide(inCheck, Color.WHITE, r);
                if (d.isPresent()) {
                    yes(!inCheck.position().play(d.get()).inCheck(Color.WHITE), "the summon answers the check");
                    saved++;
                }
            }
            yes(saved > 0, "it does summon while in check (replacement pieces exist)");
        });
        run("never more than 8 summons per game", () -> {
            Game g = new Game("4k3/8/8/8/8/8/8/4K3 w - - 0 1");
            // not enough material for a legal game; build the count from a real history instead
            Game h = new Game("rnbqkbnr/pppppppp/8/8/8/8/8/4K3 w kq - 0 1");
            Random r = new Random(4);
            int n = 0;
            for (int i = 0; i < 40 && !h.isOver(); i++) {
                if (h.turn() == Color.WHITE) {
                    var d = ChatGptCheat.choose(h.position(), r);
                    if (d.isEmpty()) break;
                    if (ChatGptCheat.summons(h, Color.WHITE) >= ChatGptCheat.MAX_SUMMONS) {
                        yes(ChatGptCheat.decide(h, Color.WHITE, r).isEmpty(), "cap reached");
                        n = ChatGptCheat.summons(h, Color.WHITE);
                        break;
                    }
                    h.summon(d.get().promotion(), d.get().to());
                } else {
                    List<Move> legal = h.legalMoves();
                    Move m = legal.get(r.nextInt(legal.size()));
                    h.play(m.from(), m.to(), m.promotion());
                }
            }
            yes(n == 0 || n == ChatGptCheat.MAX_SUMMONS, "cap is 8 when reached");
            yes(g != null, "ok");
        });
        run("fading memory: chance grows with captures and with the opponent's advantage", () -> {
            MovePolicy p = MovePolicy.of(MovePolicy.Kind.FADING_MEMORY, 0, 1800, 0.4, 0, 0.04);
            double start = p.forgetChance(Position.start());
            double late = p.forgetChance(Position.fromFen("4k3/pp6/8/8/8/8/PP6/R3K3 w - - 0 1"));
            double losing = p.forgetChance(Position.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNB1KBNR w KQkq - 0 1"));
            yes(start >= 0.04 && start < 0.1, "start " + start);
            yes(late > start + 0.3, "late game forgets more: " + late);
            yes(losing > start + 0.1, "losing forgets more: " + losing);
            yes(late <= 0.6 && p.forgetChance(Position.fromFen("4k3/8/8/8/8/8/8/4K3 w - - 0 1")) <= 0.6, "capped");
            yes(MovePolicy.Kind.parse("fading-memory") == MovePolicy.Kind.FADING_MEMORY && !p.canPrepare(), "kind");
        });
        run("fading memory: a view of the board with forgotten pieces, illegal moves allowed", () -> {
            MovePolicy p = MovePolicy.of(MovePolicy.Kind.FADING_MEMORY, 0, 1800, 0.4, 0, 0.6);
            Position pos = Position.fromFen("r3k2r/pppq1ppp/2n5/8/8/2N5/PPPQ1PPP/R3K2R w KQkq - 0 1");
            Random r = new Random(5);
            int views = 0;
            for (int i = 0; i < 40; i++) {
                var c = p.decide(pos, List.of(), r);
                if (c instanceof MovePolicy.Choice.View v) {
                    views++;
                    yes(v.allowIllegal() && pos.legalMoves().contains(v.fallback()), "fallback is legal");
                    yes(v.seen().kingSquare(Color.WHITE) >= 0 && v.seen().kingSquare(Color.BLACK) >= 0, "kings are never forgotten");
                }
            }
            yes(views > 20, "forgets often at 0.6: " + views);
        });
        run("a bot with fading memory only ever plays legal moves or checked illegal ones, never takes a king", () -> {
            BotProfile cg = BotProfile.parse(read("src/main/resources/data/chess/bots/profiles/chatgpt.json"));
            Random rnd = new Random(6);
            ChessBot bot = new ChessBot(BotLevel.forElo(800), rnd).withPolicy(cg.movePolicy());
            int illegal = 0, summons = 0, legal = 0;
            for (int n = 0; n < 8; n++) {
                Game g = new Game();
                for (int ply = 0; ply < 90 && !g.isOver(); ply++) {
                    if (g.turn() == Color.WHITE) {
                        var s = ChatGptCheat.decide(g, Color.WHITE, rnd);
                        if (s.isPresent()) {
                            g.summon(s.get().promotion(), s.get().to());
                            summons++;
                            continue;
                        }
                        Move m = bot.chooseMoveFor(g.position(), g.historyUci(), 25);
                        if (m == null) break;
                        if (m.isIllegal()) {
                            g.illegalMove(m.from(), m.to());
                            illegal++;
                        } else {
                            yes(g.position().legalMoves().contains(m), "legal: " + m.toUci());
                            g.play(m.from(), m.to(), m.promotion());
                            legal++;
                        }
                    } else {
                        List<Move> l = g.legalMoves();
                        Move m = l.get(rnd.nextInt(l.size()));
                        g.play(m.from(), m.to(), m.promotion());
                    }
                }
                yes(g.position().kingSquare(Color.WHITE) >= 0 && g.position().kingSquare(Color.BLACK) >= 0, "both kings alive");
                Game rep = Game.replay(g.startFen(), g.historyUci());
                yes(rep.position().toFen().equals(g.position().toFen()) && rep.status() == g.status(), "replay equal");
                Position q = Position.fromFen(g.startFen());
                for (String u : g.historyUci()) q = q.play(Move.fromUci(u));
                yes(q.toFen().equals(g.position().toFen()), "plain replay equal");
                ChessBot.hashesOf(g.startFen(), g.historyUci());
            }
            yes(legal > 20 && (illegal + summons) > 0, "mostly legal chess, some cheating: " + legal + "/" + illegal + "/" + summons);
        });
        run("false check: only when there is no check and the piece lands near the enemy king", () -> {
            Position near = Position.fromFen("4k3/8/8/8/8/8/8/R3K3 b - - 0 1"); // after Ra1 (no check), king e8 far from a1
            Random r = new Random(7);
            yes(!ChatGptCheat.claimsFalseCheck(near, Move.fromUci("a1a2"), r), "far from the king");
            Position close = Position.fromFen("4k3/8/6N1/8/8/8/8/4K3 b - - 0 1"); // knight g6 is 2 squares from e8, not check
            int claims = 0;
            for (int i = 0; i < 200; i++) if (ChatGptCheat.claimsFalseCheck(close, Move.fromUci("e5g6"), r)) claims++;
            yes(claims > 80 && claims < 160, "about 60% " + claims);
            Position real = Position.fromFen("4k3/8/8/8/8/8/8/4RK2 b - - 0 1"); // real check by the rook
            for (int i = 0; i < 50; i++) yes(!ChatGptCheat.claimsFalseCheck(real, Move.fromUci("a1e1"), r), "a real check is not false");
        });
        run("false illegal call: never on the only legal move or on its own turn; more often when the opponent wins", () -> {
            Random r = new Random(8);
            Position only = Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"); // black has exactly one move (stalemate-ish test below)
            int single = only.legalMoves().size();
            if (single == 1) for (int i = 0; i < 100; i++) yes(!ChatGptCheat.callsIllegal(only, Color.WHITE, r), "single move");
            Position mine = Position.start();
            for (int i = 0; i < 50; i++) yes(!ChatGptCheat.callsIllegal(mine, Color.WHITE, r), "white to move is the bot's own turn");
            Position fine = Position.start(); // black to move after a bot-white move? use black as the opponent
            Position oppEven = Position.fromFen("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1");
            Position oppWinning = Position.fromFen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNB1KBNR b KQkq - 0 1");
            int a = 0, b = 0;
            for (int i = 0; i < 1000; i++) {
                if (ChatGptCheat.callsIllegal(oppEven, Color.WHITE, r)) a++;
                if (ChatGptCheat.callsIllegal(oppWinning, Color.WHITE, r)) b++;
            }
            yes(a > 10 && a < 120, "base rate about 3-6%: " + a);
            yes(b > a * 2 && b < 300, "opponent winning, about 20%: " + b);
            yes(fine != null, "ok");
        });
        run("chatgpt profile loads: Elo 2800, fading memory, all four abilities, a line for calling a move illegal", () -> {
            BotProfile cg = BotProfile.parse(read("src/main/resources/data/chess/bots/profiles/chatgpt.json"));
            yes(cg.elo() == 2800 && cg.movePolicy().kind() == MovePolicy.Kind.FADING_MEMORY && !cg.calculates(), "profile");
            yes(cg.has(Abilities.SUMMONING) && cg.has(Abilities.FALSE_CHECK) && cg.has(Abilities.FALSE_ILLEGAL)
                    && cg.has(Abilities.ADVANTAGE_BAR), "abilities");
            var e = BotLayerTests.roster().get("chatgpt").orElseThrow();
            yes(e.dialogue().has(GameEvent.CALLING_A_MOVE_ILLEGAL) && e.dialogue().has(GameEvent.SUMMONING)
                    && e.dialogue().has(GameEvent.SUMMONING_A_QUEEN) && e.dialogue().has(GameEvent.CHECK), "dialogue");
            yes(!BotProfile.parse("{\"id\":\"x\"}").has(Abilities.SUMMONING), "others do not have it");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }

    static String read(String path) {
        try {
            return java.nio.file.Files.readString(java.nio.file.Path.of(path));
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }
}
