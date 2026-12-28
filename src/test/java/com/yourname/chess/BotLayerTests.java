package com.yourname.chess;

import com.yourname.chess.bots.*;
import com.yourname.chess.engine.*;
import com.yourname.chess.engine.bot.Analyzer;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Tests for the shared bot layer (roster, dialogue, move judging, commentary, stalemate sequence). */
public final class BotLayerTests {
    private static int passed, failed;

    static void run(String name, Runnable r) {
        try {
            r.run();
            passed++;
            System.out.println("  ok   " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL " + name + ": " + t);
        }
    }

    static void yes(boolean c, String m) {
        if (!c) throw new AssertionError(m);
    }

    static void eq(Object a, Object b, String m) {
        if (!Objects.equals(a, b)) throw new AssertionError(m + ": expected " + a + " but got " + b);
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

    static Analyzer.Result res(Move best, int bestCp, int second, int playedCp) {
        return new Analyzer.Result(best, bestCp, second, playedCp, 30, 0);
    }

    public static void main(String[] args) {
        run("roster loads Evil Levy and finds him by several names", () -> {
            BotRoster r = roster();
            for (String n : new String[]{"evil_levy", "Evil Levy", "levy"}) yes(r.find(n).isPresent(), n);
            BotProfile p = r.get("evil_levy").get().profile();
            eq(2500, p.elo(), "elo");
            yes(p.has(Abilities.LIGHTNING) && p.has(Abilities.LASER) && p.has(Abilities.STALEMATE_WRATH), "abilities");
            yes(p.rookBonusCp() > 0, "rook style");
            yes(r.get("evil_levy").get().dialogue().has(GameEvent.MOVING_OR_SACRIFICING_THE_ROOK), "rook lines");
        });
        run("dialogue never repeats a line twice in a row", () -> {
            Dialogue d = roster().get("evil_levy").get().dialogue();
            Random rnd = new Random(1);
            String last = null;
            for (int i = 0; i < 500; i++) {
                String l = d.pick(GameEvent.CHECK, rnd);
                yes(!l.equals(last), "repeat");
                last = l;
            }
        });
        run("sacrifice detection", () -> {
            // Knight to a square guarded by a pawn and by nothing of ours: gives up 3.
            Position p = Position.fromFen("4k3/8/2p5/8/8/2N5/8/4K3 w - - 0 1");
            eq(3, MoveClassifier.sacrificeValue(p, Move.fromUci("c3b5")), "knight hangs to the c6 pawn");
        });
        run("defended trade is not a sacrifice", () -> {
            Position p = Position.fromFen("4k3/8/8/3p4/4P3/8/8/4K3 w - - 0 1");
            eq(0, MoveClassifier.sacrificeValue(p, Move.fromUci("e4d5")), "pawn takes pawn");
        });
        run("quality: brilliant needs a sacrifice, blunder and missed win need real losses", () -> {
            Position quiet = Position.start();
            Move e4 = Move.fromUci("e2e4");
            yes(MoveClassifier.classify(quiet, e4, res(e4, 30, 25, 30), 20) != MoveClassifier.Quality.BRILLIANT, "quiet move");
            Position sac = Position.fromFen("4k3/8/2p5/8/8/2N5/8/4K3 w - - 0 1");
            Move nb5 = Move.fromUci("c3b5");
            eq(MoveClassifier.Quality.BRILLIANT, MoveClassifier.classify(sac, nb5, res(nb5, 100, -300, 95), 20), "sac that is best");
            yes(MoveClassifier.classify(sac, nb5, res(Move.fromUci("e1e2"), 100, 90, -400), 20) == MoveClassifier.Quality.BLUNDER, "blunder");
            eq(MoveClassifier.Quality.MISSED_WIN, MoveClassifier.classify(quiet, e4, res(Move.fromUci("d2d4"), 900, 0, 20), 20), "missed win");
            eq(MoveClassifier.Quality.BOOK, MoveClassifier.classify(quiet, e4, res(Move.fromUci("d2d4"), 30, 25, 20), 1), "book");
        });
        run("analyzer: finds mate, flags a missed mate", () -> {
            Position p = Position.fromFen("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1");
            Move mate = Move.fromUci("a1a8");
            Analyzer.Result a = Analyzer.analyse(p, mate, 40000, 6);
            yes(a.best().equals(mate), "best is the mate");
            yes(a.mateIn() == 1, "mate in 1");
            Move dull = Move.fromUci("e1e2");
            Analyzer.Result b = Analyzer.analyse(p, dull, 40000, 6);
            eq(MoveClassifier.Quality.MISSED_WIN, MoveClassifier.classify(p, dull, b, 30), "dull move misses the mate");
        });
        run("analyzer: hanging the queen is a blunder", () -> {
            Position p = Position.fromFen("4k3/8/8/3p4/8/8/3Q4/4K3 w - - 0 1");
            Move bad = Move.fromUci("d2d4"); // queen en prise to the d5 pawn? d4 is attacked by nothing; use e3-style hang
            Position p2 = Position.fromFen("4k3/8/2p5/8/8/8/3Q4/4K3 w - - 0 1");
            Move hang = Move.fromUci("d2d5"); // c6 pawn takes the queen
            Analyzer.Result a = Analyzer.analyse(p2, hang, 40000, 6);
            eq(MoveClassifier.Quality.BLUNDER, MoveClassifier.classify(p2, hang, a, 30), "queen hung");
        });
        run("facts: checkmate, captured piece and repetition come from the real game", () -> {
            Game g = new Game();
            for (String m : "e2e4 e7e5 d1h5 b8c6 f1c4 g8f6 h5f7".split(" ")) g.play(Move.fromUci(m).from(), Move.fromUci(m).to(), Move.fromUci(m).promotion());
            MoveRecord last = g.lastMove().get();
            MoveFacts f = MoveFacts.build(g.startFen(), g.historyUci(), last, Color.WHITE, null);
            yes(f.checkmate() && f.byBot() && f.captured() == PieceType.PAWN && f.check(), "scholar's mate facts");
            // Knight shuffle repeats the position.
            Game h = new Game();
            for (String m : "g1f3 g8f6 f3g1 f6g8 g1f3 g8f6 f3g1".split(" ")) h.play(Move.fromUci(m).from(), Move.fromUci(m).to(), null);
            MoveFacts r = MoveFacts.build(h.startFen(), h.historyUci(), h.lastMove().get(), Color.BLACK, null);
            yes(r.repeated() && !r.byBot(), "repetition");
        });
        run("commentary: only real events, right piece, brilliant only when classified", () -> {
            BotRoster.Entry e = roster().get("evil_levy").get();
            Random rnd = new Random(7);
            // Bot (white) captures a queen: always speaks, from the queen category.
            Game g = new Game("4k3/8/8/3q4/8/8/8/3QK3 w - - 0 1");
            g.play(Move.fromUci("d1d5").from(), Move.fromUci("d1d5").to(), null);
            MoveFacts f = MoveFacts.build(g.startFen(), g.historyUci(), g.lastMove().get(), Color.WHITE, null);
            Commentator.Spoken s = Commentator.react(e.profile(), e.dialogue(), new BotMemory(), f, rnd).orElseThrow();
            eq(GameEvent.CAPTURING_A_QUEEN, s.event(), "queen capture");
            // An unanalysed opponent move can never produce brilliant / mistake / missed-win lines.
            Game h = new Game();
            h.play(Move.fromUci("e2e4").from(), Move.fromUci("e2e4").to(), null);
            MoveFacts quiet = MoveFacts.build(h.startFen(), h.historyUci(), h.lastMove().get(), Color.BLACK, null);
            for (int i = 0; i < 300; i++) {
                Optional<Commentator.Spoken> o = Commentator.react(e.profile(), e.dialogue(), new BotMemory(), quiet, new Random(i));
                o.ifPresent(x -> yes(x.event() != GameEvent.BRILLIANT_MOVE && x.event() != GameEvent.MISSED_WIN
                        && x.event() != GameEvent.INACCURACY_MISTAKE_OR_BLUNDER && x.event() != GameEvent.CHECKMATE, "wrong event " + x.event()));
            }
            // Muted (stalemate sequence): says nothing, not even for a queen capture.
            BotMemory mute = new BotMemory();
            mute.muted = true;
            yes(Commentator.react(e.profile(), e.dialogue(), mute, f, rnd).isEmpty(), "muted");
        });
        run("commentary: winner says checkmate, loser says checkmated", () -> {
            Game g = new Game();
            for (String u : new String[] {"f2f3", "e7e5", "g2g4", "d8h4"}) g.play(Move.fromUci(u).from(), Move.fromUci(u).to(), null);
            for (String id : roster().ids()) {
                BotRoster.Entry e = roster().get(id).get();
                if (id.equals("warden")) continue; // only has "..." lines, none for the end of a game
                for (Color bot : new Color[] {Color.BLACK, Color.WHITE}) {
                    MoveFacts f = MoveFacts.build(g.startFen(), g.historyUci(), g.lastMove().get(), bot, null);
                    GameEvent want = bot == Color.BLACK ? GameEvent.CHECKMATE : GameEvent.CHECKMATED;
                    eq(want, Commentator.react(e.profile(), e.dialogue(), new BotMemory(), f, new Random(1)).orElseThrow().event(), id);
                }
            }
        });
        run("dialogue: every bot has lines for running out of time and for winning on time", () -> {
            for (String id : roster().ids()) {
                if (id.equals("warden")) continue; // only has "..." lines
                BotRoster.Entry e = roster().get(id).get();
                yes(e.dialogue().pick(GameEvent.TIMEOUT, new Random(1)) != null, id + " timeout");
                yes(e.dialogue().pick(GameEvent.TIMEOUT_WON, new Random(1)) != null, id + " timeout_won");
            }
        });
        run("commentary: opponent blunder gets the mistake category", () -> {
            BotRoster.Entry e = roster().get("evil_levy").get();
            Position p2 = Position.fromFen("4k3/8/2p5/8/8/8/3Q4/4K3 w - - 0 1");
            Game g = new Game(p2.toFen());
            Move hang = Move.fromUci("d2d5");
            Analyzer.Result a = Analyzer.analyse(p2, hang, 40000, 6);
            g.play(hang.from(), hang.to(), null);
            MoveFacts f = MoveFacts.build(g.startFen(), g.historyUci(), g.lastMove().get(), Color.BLACK, a);
            eq(MoveClassifier.Quality.BLUNDER, f.quality(), "quality");
            int hits = 0;
            for (int i = 0; i < 200; i++) {
                Optional<Commentator.Spoken> o = Commentator.react(e.profile(), e.dialogue(), new BotMemory(), f, new Random(i));
                if (o.isPresent() && o.get().event() == GameEvent.INACCURACY_MISTAKE_OR_BLUNDER) hits++;
            }
            yes(hits > 40, "should often mock a blunder, got " + hits);
        });
        run("stalemate sequence: silence, every piece once, then each player, then the kick", () -> {
            Position p = Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1");
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            List<Wrath.Step> steps = Wrath.plan(p, List.of(a, b));
            eq(Wrath.Kind.CHAT, steps.get(0).kind(), "first");
            eq("...", steps.get(0).text(), "silent chat");
            long pieces = steps.stream().filter(s -> s.kind() == Wrath.Kind.LASER_PIECE).count();
            eq(3L, pieces, "three pieces on the board");
            Set<Integer> sq = new HashSet<>();
            steps.stream().filter(s -> s.kind() == Wrath.Kind.LASER_PIECE).forEach(s -> sq.add(s.square()));
            eq(3, sq.size(), "each piece once");
            int lastPiece = steps.stream().filter(s -> s.kind() == Wrath.Kind.LASER_PIECE).mapToInt(Wrath.Step::tick).max().getAsInt();
            int firstPlayer = steps.stream().filter(s -> s.kind() == Wrath.Kind.LASER_PLAYER).mapToInt(Wrath.Step::tick).min().getAsInt();
            yes(firstPlayer > lastPiece, "players after pieces");
            for (UUID u : List.of(a, b)) {
                int laser = steps.stream().filter(s -> s.kind() == Wrath.Kind.LASER_PLAYER && u.equals(s.player())).mapToInt(Wrath.Step::tick).findFirst().getAsInt();
                int kick = steps.stream().filter(s -> s.kind() == Wrath.Kind.KICK && u.equals(s.player())).mapToInt(Wrath.Step::tick).findFirst().getAsInt();
                yes(kick > laser, "kick after laser");
            }
            yes(steps.stream().filter(s -> s.kind() == Wrath.Kind.LASER_PIECE).mapToInt(Wrath.Step::tick).min().getAsInt() >= Wrath.SILENCE_TICKS, "silence first");
        });
        run("2500 bot with rook bias plays legal moves and still mates", () -> {
            BotProfile pr = roster().get("evil_levy").get().profile();
            ChessBot bot = new ChessBot(BotLevel.forElo(pr.elo()), new Random(3), 0.05)
                    .withBias((pos, m) -> pos.pieceAt(m.from()).type() == PieceType.ROOK ? pr.rookBonusCp() : 0);
            Position p = Position.fromFen("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1");
            Move m = bot.chooseMove(p);
            yes(p.play(m).isCheckmate(), "mate in one with bias on");
            for (String fen : new String[]{Position.START_FEN, "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1"}) {
                Position q = Position.fromFen(fen);
                yes(q.legalMoves().contains(bot.chooseMove(q)), "legal " + fen);
            }
        });
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
