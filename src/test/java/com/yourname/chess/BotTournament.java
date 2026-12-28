package com.yourname.chess;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Round-robin between bot levels to check that higher levels really beat lower ones.
 * Usage: java -cp out com.yourname.chess.BotTournament [gamesPerPair] [timeScale] [elo elo elo ...]
 * Results are relative strength only; this says nothing about human Elo.
 */
public final class BotTournament {
    private static final int MAX_PLIES = 220;

    public static void main(String[] args) throws Exception {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : 6;
        double scale = args.length > 1 ? Double.parseDouble(args[1]) : 0.25;
        List<Integer> elos = new ArrayList<>();
        for (int i = 2; i < args.length; i++) elos.add(Integer.parseInt(args[i]));
        if (elos.isEmpty()) elos = List.of(400, 800, 1200, 1600, 2000);

        final List<Integer> levels = List.copyOf(elos);
        int n = levels.size();
        double[][] score = new double[n][n];
        int[][] played = new int[n][n];
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Runtime.getRuntime().availableProcessors()));
        List<Future<double[]>> futures = new ArrayList<>();
        List<int[]> keys = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                for (int g = 0; g < games; g++) {
                    final int a = i, b = j, gi = g;
                    keys.add(new int[]{a, b});
                    futures.add(pool.submit(() -> {
                        boolean aWhite = gi % 2 == 0;
                        double r = play(levels.get(a), levels.get(b), aWhite, scale, 1000L * a + 100L * b + gi);
                        return new double[]{r};
                    }));
                }
            }
        }
        for (int k = 0; k < futures.size(); k++) {
            double r = futures.get(k).get()[0]; // score for the first (a) player
            int a = keys.get(k)[0], b = keys.get(k)[1];
            score[a][b] += r;
            score[b][a] += 1 - r;
            played[a][b]++;
            played[b][a]++;
        }
        pool.shutdown();

        System.out.println("Score of ROW level against COLUMN level (games per pair: " + games + ", timeScale " + scale + ")");
        System.out.printf("%8s", "");
        for (int e : levels) System.out.printf("%8d", e);
        System.out.println("   total");
        double[] totals = new double[n];
        for (int i = 0; i < n; i++) {
            System.out.printf("%8d", levels.get(i));
            for (int j = 0; j < n; j++) {
                if (i == j) System.out.printf("%8s", "-");
                else {
                    System.out.printf("%8.1f", score[i][j]);
                    totals[i] += score[i][j];
                }
            }
            System.out.printf("   %.1f%n", totals[i]);
        }

        // Bradley-Terry style rating fit, anchored so the weakest level is 0.
        double[] rating = new double[n];
        for (int iter = 0; iter < 5000; iter++) {
            for (int i = 0; i < n; i++) {
                double expected = 0, actual = 0;
                for (int j = 0; j < n; j++) {
                    if (i == j || played[i][j] == 0) continue;
                    double p = 1.0 / (1.0 + Math.pow(10, (rating[j] - rating[i]) / 400.0));
                    // Keep scores off 0/1 so a clean sweep does not send the rating to infinity.
                    double s = (score[i][j] + 0.5) / (played[i][j] + 1.0);
                    expected += p * played[i][j];
                    actual += s * played[i][j];
                }
                if (expected > 0) rating[i] += 8.0 * (actual - expected) / Math.max(1, n - 1);
            }
        }
        double base = rating[0];
        System.out.println("\nFitted rating gaps (anchored at the lowest level):");
        for (int i = 0; i < n; i++) System.out.printf("  level %d: %+.0f%n", levels.get(i), rating[i] - base);
    }

    /** Returns the score (1 win, 0.5 draw, 0 loss) of level {@code eloA}. */
    static double play(int eloA, int eloB, boolean aWhite, double scale, long seed) {
        ChessBot a = new ChessBot(BotLevel.forElo(eloA), new Random(seed * 2 + 1), scale);
        ChessBot b = new ChessBot(BotLevel.forElo(eloB), new Random(seed * 2 + 2), scale);
        Game game = new Game();
        for (int ply = 0; ply < MAX_PLIES && !game.isOver(); ply++) {
            boolean aToMove = (game.turn() == Color.WHITE) == aWhite;
            Move m = (aToMove ? a : b).chooseMove(game.position());
            game.play(m.from(), m.to(), m.promotion());
        }
        if (game.isOver()) {
            if (game.winner() == null) return 0.5;
            return (game.winner() == Color.WHITE) == aWhite ? 1.0 : 0.0;
        }
        // Unfinished: adjudicate by material (3+ points up wins).
        int diff = 0;
        int[] val = {1, 3, 3, 5, 9, 0};
        for (int sq = 0; sq < 64; sq++) {
            Piece p = game.position().pieceAt(sq);
            if (p == null) continue;
            diff += (p.color() == Color.WHITE ? 1 : -1) * val[p.type().ordinal()];
        }
        if (Math.abs(diff) < 3) return 0.5;
        boolean whiteAhead = diff > 0;
        return whiteAhead == aWhite ? 1.0 : 0.0;
    }
}
