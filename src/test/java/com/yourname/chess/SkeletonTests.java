package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.engine.bot.RootBias;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

/** Tests for Skeleton: the long-range style bias and the profile. (The arrow effect is Minecraft-side.) */
public final class SkeletonTests {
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

    static int bonus(RootBias b, String fen, String uci) {
        return b.bonus(Position.fromFen(fen), Move.fromUci(uci));
    }

    public static void main(String[] args) {
        RootBias r = RootBias.ranged(30);
        run("long rook move on an open file: +30 for range, +30 for the file", () ->
                yes(bonus(r, "4k3/8/8/8/8/8/8/R3K3 w - - 0 1", "a1a6") == 60, "a1a6"));
        run("short rook move (2 squares) on an open file: only the file bonus", () ->
                yes(bonus(r, "4k3/8/8/8/8/8/8/R3K3 w - - 0 1", "a1a3") == 30, "a1a3"));
        run("rook move to a file that still has a pawn: range bonus only", () ->
                yes(bonus(r, "4k3/8/8/8/8/8/3P4/R3K3 w - - 0 1", "a1d1") == 30, "a1d1 (pawn on d2 closes the file)"));
        run("a pawn on the file (either colour) closes it", () -> {
            yes(bonus(r, "4k3/p7/8/8/8/8/8/R3K3 w - - 0 1", "a1a4") == 30, "black pawn on a7: range only");
        });
        run("long bishop move: +30; one-step bishop move: 0", () -> {
            yes(bonus(r, "4k3/8/8/8/8/8/8/2B1K3 w - - 0 1", "c1g5") == 30, "c1g5");
            yes(bonus(r, "4k3/8/8/8/8/8/8/2B1K3 w - - 0 1", "c1d2") == 0, "c1d2");
        });
        run("pawn and king moves get nothing", () -> {
            yes(bonus(r, "4k3/8/8/8/8/8/4P3/4K3 w - - 0 1", "e2e4") == 0, "pawn");
            yes(bonus(r, "4k3/8/8/8/8/8/4P3/4K3 w - - 0 1", "e1d1") == 0, "king");
        });
        run("keeping its distance: landing next to an enemy piece costs 15, next to a pawn or king does not", () -> {
            // white knight b1 -> c3, black knight on d4 touches c3
            yes(bonus(r, "4k3/8/8/8/3n4/8/8/1N2K3 w - - 0 1", "b1c3") == -15, "next to a knight");
            // black pawn on d4 only: no penalty
            yes(bonus(r, "4k3/8/8/8/3p4/8/8/1N2K3 w - - 0 1", "b1c3") == 0, "next to a pawn");
        });
        run("of(): all zero means no bias, the old 2-argument form is unchanged", () -> {
            yes(RootBias.of(0, 0, 0) == null && RootBias.of(0, 0) == null, "null");
            RootBias old = RootBias.of(25, 0);
            yes(old.bonus(Position.fromFen("4k3/8/8/8/8/8/8/R3K3 w - - 0 1"), Move.fromUci("a1a6")) == 25, "rook bonus only");
            RootBias both = RootBias.of(25, 0, 30);
            yes(both.bonus(Position.fromFen("4k3/8/8/8/8/8/8/R3K3 w - - 0 1"), Move.fromUci("a1a6")) == 25 + 60, "rook + ranged");
        });
        run("a Skeleton-style bot only plays legal moves over several games", () -> {
            Random rnd = new Random(5);
            ChessBot bot = new ChessBot(BotLevel.forElo(1900), rnd, 0.03).withBias(RootBias.of(0, 0, 30));
            for (int g = 0; g < 6; g++) {
                Position p = Position.start();
                for (int ply = 0; ply < 40 && !p.legalMoves().isEmpty(); ply++) {
                    List<Move> legal = p.legalMoves();
                    Move m = ply % 2 == 0 ? bot.chooseMoveFor(p, List.of("a2a3"), 1000) : legal.get(rnd.nextInt(legal.size()));
                    yes(m != null && legal.contains(m), "legal at ply " + ply);
                    p = p.play(m);
                }
            }
        });
        run("skeleton profile: Elo 1900, engine policy, ranged style, arrow and sniper", () -> {
            try {
                BotProfile s = BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/skeleton.json")));
                yes(s.elo() == 1900 && s.rangedBonusCp() == 30, "elo/style");
                yes(s.has("arrowShot") && s.has("sniper") && s.sniperChance() == 0.5, "abilities");
                yes(s.calculates(), "engine policy: it calculates and prepares replies like any engine bot");
                BotProfile x = BotProfile.parse("{\"id\":\"x\"}");
                yes(x.rangedBonusCp() == 0 && !x.has("arrowShot"), "others unchanged");
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
