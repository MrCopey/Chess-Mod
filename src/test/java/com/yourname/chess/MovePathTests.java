package com.yourname.chess;

import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.match.MovePath;

import java.util.List;
import java.util.Optional;
import java.util.Random;

/** Tests for the pure part of the move animation: which moves fly, which jump, what changes on arrival, how long it takes. */
public final class MovePathTests {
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

    static Piece[] board(Game g) {
        Piece[] a = new Piece[64];
        for (int i = 0; i < 64; i++) a[i] = g.position().pieceAt(i);
        return a;
    }

    /** Plays {@code from}{@code to} on the game and returns the plan made from the board before the move. */
    static Optional<MovePath.Plan> planFor(Game g, String from, String to, PieceType promo) {
        Piece[] before = board(g);
        MoveRecord rec = g.play(sq(from), sq(to), promo);
        return MovePath.plan(rec.move(), rec.castling(), rec.enPassant(), before);
    }

    public static void main(String[] args) {
        run("a pawn push is one straight lane", () -> {
            Game g = new Game();
            MovePath.Plan p = planFor(g, "e2", "e4", null).orElseThrow();
            yes(p.lanes().size() == 1, "one lane");
            MovePath.Lane l = p.lanes().get(0);
            yes(l.from() == sq("e2") && l.to() == sq("e4") && !l.jump() && l.clearOnArrival().length == 0, "straight, no clears");
        });

        run("a knight jumps", () -> {
            Game g = new Game();
            MovePath.Lane l = planFor(g, "g1", "f3", null).orElseThrow().lanes().get(0);
            yes(l.jump() && l.mover().type() == PieceType.KNIGHT, "knight jumps");
        });

        run("a capture clears the captured piece on arrival", () -> {
            Game g = new Game("rnbqkbnr/ppp1pppp/8/3p4/4P3/8/PPPP1PPP/RNBQKBNR w KQkq d6 0 2");
            MovePath.Plan p = planFor(g, "e4", "d5", null).orElseThrow();
            MovePath.Lane l = p.lanes().get(0);
            yes(l.clearOnArrival().length == 1 && l.clearOnArrival()[0] == sq("d5"), "d5 cleared");
        });

        run("en passant clears the passed pawn", () -> {
            Game g = new Game("rnbqkbnr/ppp1pppp/8/8/3pP3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 3");
            MovePath.Plan p = planFor(g, "d4", "e3", null).orElseThrow();
            int[] c = p.lanes().get(0).clearOnArrival();
            yes(c.length == 1 && c[0] == sq("e4"), "e4 pawn cleared");
        });

        run("promotion lands as the new piece", () -> {
            Game g = new Game("8/P6k/8/8/8/8/8/K7 w - - 0 1");
            MovePath.Lane l = planFor(g, "a7", "a8", PieceType.QUEEN).orElseThrow().lanes().get(0);
            yes(l.mover().type() == PieceType.PAWN && l.landing().type() == PieceType.QUEEN, "pawn becomes queen");
        });

        run("castling kingside: king flies, rook jumps", () -> {
            Game g = new Game("r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1");
            MovePath.Plan p = planFor(g, "e1", "g1", null).orElseThrow();
            yes(p.lanes().size() == 2, "two lanes");
            MovePath.Lane king = p.lanes().get(0), rook = p.lanes().get(1);
            yes(king.mover().type() == PieceType.KING && !king.jump() && king.to() == sq("g1"), "king");
            yes(rook.mover().type() == PieceType.ROOK && rook.jump() && rook.from() == sq("h1") && rook.to() == sq("f1"), "rook");
        });

        run("castling queenside: rook a1 to d1", () -> {
            Game g = new Game("r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1");
            MovePath.Plan p = planFor(g, "e1", "c1", null).orElseThrow();
            MovePath.Lane rook = p.lanes().get(1);
            yes(rook.from() == sq("a1") && rook.to() == sq("d1"), "rook squares");
        });

        run("black castling uses rank 8", () -> {
            Game g = new Game("r3k2r/pppppppp/8/8/8/8/PPPPPPPP/R3K2R b KQkq - 0 1");
            MovePath.Plan p = planFor(g, "e8", "g8", null).orElseThrow();
            yes(p.lanes().get(1).from() == sq("h8") && p.lanes().get(1).to() == sq("f8"), "rook h8 to f8");
        });

        run("ability moves get no plan", () -> {
            Piece[] b = board(new Game());
            yes(MovePath.plan(new Move(sq("e2"), sq("e5"), null, true), false, false, b).isEmpty(), "teleport");
            yes(MovePath.plan(new Move(sq("e2"), sq("e5"), null, false, false, true), false, false, b).isEmpty(), "illegal");
            yes(MovePath.plan(new Move(sq("e2"), sq("e2"), null, false, true), false, false, b).isEmpty(), "explosion");
            yes(MovePath.plan(Move.PASS, false, false, b).isEmpty(), "pass");
            yes(MovePath.plan(new Move(Move.DROP, sq("e4"), PieceType.PAWN), false, false, b).isEmpty(), "drop");
            yes(MovePath.plan(Move.trade(sq("e7"), sq("e2"), -1), false, false, b).isEmpty(), "trade");
            yes(MovePath.plan(new Move(sq("e4"), sq("e5"), null), false, false, b).isEmpty(), "no piece on the start square");
        });

        run("whole random games: every plain move's plan explains the board exactly", () -> {
            Random rnd = new Random(7);
            int moves = 0, jumps = 0, castles = 0, ep = 0, promos = 0, captures = 0;
            for (int game = 0; game < 120; game++) {
                Game g = new Game();
                for (int ply = 0; ply < 160 && !g.isOver(); ply++) {
                    List<Move> legal = g.position().legalMoves();
                    Move m = legal.get(rnd.nextInt(legal.size()));
                    Piece[] before = board(g);
                    MoveRecord rec = g.play(m.from(), m.to(), m.promotion());
                    Piece[] after = board(g);
                    Optional<MovePath.Plan> plan = MovePath.plan(rec.move(), rec.castling(), rec.enPassant(), before);
                    yes(plan.isPresent(), "every legal move has a plan: " + rec.san());
                    yes(plan.get().explains(before, after), "plan result equals the real board after " + rec.san());
                    moves++;
                    if (rec.castling()) castles++;
                    if (rec.enPassant()) ep++;
                    if (m.promotion() != null) promos++;
                    if (rec.captured() != null) captures++;
                    for (MovePath.Lane l : plan.get().lanes()) {
                        if (l.jump()) jumps++;
                        yes(l.from() != l.to(), "moves somewhere");
                        yes(l.jump() == (l.mover().type() == PieceType.KNIGHT || (rec.castling() && l.mover().type() == PieceType.ROOK)),
                                "only knights and castling rooks jump");
                    }
                }
            }
            yes(moves > 5000 && jumps > 300 && captures > 300, "enough variety: " + moves + " moves " + jumps + " jumps " + captures + " captures");
            System.out.println("       (" + moves + " moves, " + jumps + " jumps, " + captures + " captures, " + castles + " castles, "
                    + ep + " en passant, " + promos + " promotions)");
        });

        run("flight time: grows with distance, jumps are slower, always whole position updates and inside the limits", () -> {
            for (int d = 1; d <= 7; d++) {
                int straight = MovePath.flightTicks(d, false);
                int jump = MovePath.flightTicks(d, true);
                yes(straight % MovePath.KEY_TICKS == 0 && jump % MovePath.KEY_TICKS == 0, "multiple of the key interval");
                yes(straight >= MovePath.MIN_TICKS && straight <= MovePath.MAX_TICKS + MovePath.KEY_TICKS, "straight in range " + straight);
                yes(jump >= straight, "a jump is never faster");
                if (d > 1) yes(straight >= MovePath.flightTicks(d - 1, false), "longer takes at least as long");
            }
            yes(MovePath.flightTicks(7, false) <= 20, "the longest slide is under about a second");
            yes(MovePath.flightTicks(1, false) >= 5, "one square is not instant");
        });

        run("progress and offset: start at 0, end exactly on the target, never go backwards", () -> {
            int frames = 6;
            double prev = 0;
            for (int f = 1; f <= frames; f++) {
                double p = MovePath.progress(f, frames);
                yes(p >= prev, "monotonic");
                prev = p;
            }
            yes(MovePath.progress(frames, frames) == 1.0, "ends at 1");
            double[] end = MovePath.offset(18, -27, true, 6, frames, frames);
            yes(Math.abs(end[0] - 18) < 1e-9 && Math.abs(end[2] + 27) < 1e-9 && Math.abs(end[1]) < 1e-9, "lands exactly, back at floor height");
            double[] mid = MovePath.offset(18, 0, true, 6, 3, 6);
            yes(Math.abs(mid[1] - 6) < 1e-9, "full peak in the middle: " + mid[1]);
            double[] flat = MovePath.offset(18, 0, false, 6, 3, 6);
            yes(flat[1] == 0, "a straight flight stays at floor height");
        });

        run("jump peak clears the tallest piece and has a minimum", () -> {
            yes(MovePath.jumpPeak(0) == MovePath.MIN_JUMP_PEAK, "minimum");
            for (int h = 1; h <= 20; h++) {
                int peak = MovePath.jumpPeak(h);
                // at 30 % and 70 % of the way (where the neighbouring squares are) the arc is still above the blocker
                yes(MovePath.lift(0.3, peak) >= h + 1 - 1e-9, "clears a piece " + h + " tall at 30 %: " + MovePath.lift(0.3, peak));
                yes(MovePath.lift(0.7, peak) >= h + 1 - 1e-9, "clears a piece " + h + " tall at 70 %");
            }
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
