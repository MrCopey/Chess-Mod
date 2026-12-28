package com.yourname.chess;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.match.Premoves;
import com.yourname.chess.match.Premoves.Decision;
import com.yourname.chess.match.Premoves.Queued;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Tests for the pure part of premoves: the queue, the board as it will be, the target squares and playing the first one. */
public final class PremoveTests {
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

    static Set<Integer> squares(String... names) {
        Set<Integer> s = new java.util.HashSet<>();
        for (String n : names) s.add(sq(n));
        return s;
    }

    static Piece[] vb(Game g, List<Queued> q) {
        return Premoves.virtualBoard(g.position(), q);
    }

    public static void main(String[] args) {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();

        run("queue keeps order and pops the oldest first", () -> {
            Premoves p = new Premoves();
            p.add(1, a, sq("e2"), sq("e4"));
            p.add(1, a, sq("g1"), sq("f3"));
            yes(p.queue(1, a).size() == 2, "two queued");
            yes(p.pop(1, a).equals(new Queued(sq("e2"), sq("e4"))), "first in, first out");
            yes(p.pop(1, a).equals(new Queued(sq("g1"), sq("f3"))), "second");
            yes(p.pop(1, a) == null && p.isEmpty(), "empty afterwards, no leftover key");
        });

        run("queues are per player and per room, and clear cancels only the right one", () -> {
            Premoves p = new Premoves();
            p.add(1, a, 8, 16);
            p.add(1, b, 48, 40);
            p.add(2, a, 9, 17);
            yes(p.clear(1, a), "had premoves");
            yes(!p.clear(1, a), "nothing left to clear");
            yes(p.queue(1, b).size() == 1 && p.queue(2, a).size() == 1, "others untouched");
            p.clearPlayer(a);
            yes(p.queue(2, a).isEmpty() && p.queue(1, b).size() == 1, "clearPlayer");
            p.clearRoom(1);
            yes(p.isEmpty(), "clearRoom");
        });

        run("the returned queue is a copy", () -> {
            Premoves p = new Premoves();
            p.add(1, a, 8, 16);
            p.queue(1, a).clear();
            yes(p.queue(1, a).size() == 1, "still queued");
        });

        run("virtual board shows queued moves, in order", () -> {
            Game g = new Game();
            Piece[] v = vb(g, List.of(new Queued(sq("e2"), sq("e4")), new Queued(sq("e4"), sq("e5"))));
            yes(v[sq("e2")] == null && v[sq("e4")] == null, "pawn left e2 and e4");
            yes(v[sq("e5")] != null && v[sq("e5")].type() == PieceType.PAWN, "pawn is on e5");
            yes(g.position().pieceAt(sq("e2")) != null, "the real position is untouched");
        });

        run("virtual board moves the rook when castling is queued, and queens a pawn on the last rank", () -> {
            Game g = new Game("r3k2r/8/8/8/8/8/p7/R3K2R w KQkq - 0 1");
            Piece[] v = vb(g, List.of(new Queued(sq("e1"), sq("g1"))));
            yes(v[sq("g1")].type() == PieceType.KING && v[sq("f1")].type() == PieceType.ROOK && v[sq("h1")] == null, "kingside castle");
            Piece[] q = vb(g, List.of(new Queued(sq("a2"), sq("a1"))));
            yes(q[sq("a1")].type() == PieceType.QUEEN && q[sq("a1")].color() == Color.BLACK, "black pawn queens");
        });

        run("pawn targets: one or two forward, diagonals, nothing onto own pieces", () -> {
            Game g = new Game();
            yes(Premoves.targets(vb(g, List.of()), Color.WHITE, sq("e2")).equals(squares("e3", "e4", "d3", "f3")), "e2 pawn");
            yes(Premoves.targets(vb(g, List.of()), Color.BLACK, sq("e7")).equals(squares("e6", "e5", "d6", "f6")), "e7 pawn goes down");
            Piece[] v = vb(g, List.of(new Queued(sq("e2"), sq("e3"))));
            yes(Premoves.targets(v, Color.WHITE, sq("e3")).equals(squares("e4", "d4", "f4")), "after e3 only one step");
        });

        run("a pawn cannot be pushed into a piece in front of it", () -> {
            Game g = new Game("4k3/8/8/8/4p3/4P3/8/4K3 w - - 0 1");
            Set<Integer> t = Premoves.targets(vb(g, List.of()), Color.WHITE, sq("e3"));
            yes(!t.contains(sq("e4")), "blocked straight ahead");
            yes(t.contains(sq("d4")) && t.contains(sq("f4")), "diagonals stay");
        });

        run("knight, bishop, rook, queen, king patterns ignore blockers but not own pieces", () -> {
            Game g = new Game();
            Piece[] v = vb(g, List.of());
            yes(Premoves.targets(v, Color.WHITE, sq("b1")).equals(squares("a3", "c3")), "knight b1 (d2 is own)");
            Set<Integer> rook = Premoves.targets(v, Color.WHITE, sq("a1"));
            yes(!rook.contains(sq("a2")) && !rook.contains(sq("b1")), "own pawn and knight squares are never targets");
        });

        run("sliders go past blockers (pattern only)", () -> {
            Game g = new Game("4k3/8/8/8/8/8/8/R3K3 w - - 0 1");
            Set<Integer> t = Premoves.targets(vb(g, List.of()), Color.WHITE, sq("a1"));
            yes(t.contains(sq("b1")) && t.contains(sq("c1")) && t.contains(sq("d1")), "along the rank up to own king");
            yes(t.contains(sq("a8")), "whole file");
            Game g2 = new Game("4k3/8/8/8/8/2P5/8/B3K3 w - - 0 1");
            Set<Integer> bi = Premoves.targets(vb(g2, List.of()), Color.WHITE, sq("a1"));
            yes(bi.contains(sq("b2")) && !bi.contains(sq("c3")) , "own pawn on c3 is not a target");
        });

        run("king targets include castling squares from the home square", () -> {
            Game g = new Game("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
            Set<Integer> t = Premoves.targets(vb(g, List.of()), Color.WHITE, sq("e1"));
            yes(t.contains(sq("g1")) && t.contains(sq("c1")) && t.contains(sq("d1")) && t.contains(sq("e2")), "king and castle squares");
            Set<Integer> bt = Premoves.targets(vb(g, List.of()), Color.BLACK, sq("e8"));
            yes(bt.contains(sq("g8")) && bt.contains(sq("c8")), "black castle squares");
        });

        run("targets are empty for an empty square or the opponent's piece", () -> {
            Game g = new Game();
            yes(Premoves.targets(vb(g, List.of()), Color.WHITE, sq("e4")).isEmpty(), "empty");
            yes(Premoves.targets(vb(g, List.of()), Color.WHITE, sq("e7")).isEmpty(), "opponent's pawn");
        });

        run("a legal first premove is played when the turn comes", () -> {
            Game g = new Game();
            g.play(sq("e2"), sq("e4"), null);
            Decision d = Premoves.next(g, List.of(new Queued(sq("e7"), sq("e5"))));
            yes(!d.cancel() && d.move().from() == sq("e7") && d.move().to() == sq("e5"), "plays e7e5");
        });

        run("an illegal premove cancels everything", () -> {
            Game g = new Game();
            g.play(sq("e2"), sq("e4"), null);
            Decision d = Premoves.next(g, List.of(new Queued(sq("e7"), sq("e3")), new Queued(sq("g8"), sq("f6"))));
            yes(d.cancel() && d.move() == null, "e7e3 is not legal, so cancel");
        });

        run("a premove that is blocked by what the opponent did is cancelled", () -> {
            Game g = new Game();
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("e7"), sq("e5"), null);
            yes(Premoves.next(g, List.of(new Queued(sq("e4"), sq("e5")))).cancel(), "pawn is blocked");
        });

        run("a premove that leaves the king in check is cancelled", () -> {
            Game g2 = new Game("4k3/8/8/8/8/8/8/4K2r w - - 0 1");
            yes(Premoves.next(g2, List.of(new Queued(sq("e1"), sq("f1")))).cancel(), "f1 is attacked by the rook on h1");
            yes(!Premoves.next(g2, List.of(new Queued(sq("e1"), sq("d2")))).cancel(), "d2 is not attacked");
        });

        run("a pawn premoved to the last rank promotes to a queen", () -> {
            Game g = new Game("8/P7/8/8/8/8/8/k6K w - - 0 1");
            Decision d = Premoves.next(g, List.of(new Queued(sq("a7"), sq("a8"))));
            yes(!d.cancel() && d.move().promotion() == PieceType.QUEEN, "auto queen");
            Move m = d.move();
            g.play(m.from(), m.to(), m.promotion());
            yes(g.position().pieceAt(sq("a8")).type() == PieceType.QUEEN, "queen on a8");
        });

        run("castling can be premoved and is checked when played", () -> {
            Game g = new Game("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
            Decision d = Premoves.next(g, List.of(new Queued(sq("e1"), sq("g1"))));
            yes(!d.cancel(), "castling is legal here");
            Game blocked = new Game("r3k2r/8/8/8/8/8/8/R3K1NR w KQkq - 0 1");
            yes(Premoves.next(blocked, List.of(new Queued(sq("e1"), sq("g1")))).cancel(), "a knight in the way: cancel");
        });

        run("next never changes the queue or the game (own turn untouched)", () -> {
            Game g = new Game();
            List<Queued> q = List.of(new Queued(sq("e2"), sq("e4")));
            Premoves.next(g, q);
            yes(g.history().isEmpty() && q.size() == 1, "nothing played, nothing removed");
        });

        run("an empty queue or a finished game cancels", () -> {
            yes(Premoves.next(new Game(), List.of()).cancel(), "empty queue");
            Game g = new Game();
            g.resign(Color.WHITE);
            yes(Premoves.next(g, List.of(new Queued(sq("e7"), sq("e5")))).cancel(), "game over");
        });

        run("the premove overlay marks the selection, its targets and the queue, and keeps the public marks", () -> {
            Game g = new Game();
            g.play(sq("e2"), sq("e4"), null);
            java.util.Map<Integer, com.yourname.chess.match.Overlay.Mark> m = com.yourname.chess.match.Overlay.planPremove(
                    g, sq("g8"), squares("f6", "h6"), squares("e7", "e5"));
            yes(m.get(sq("g8")) == com.yourname.chess.match.Overlay.Mark.SELECTED, "selected");
            yes(m.get(sq("f6")) == com.yourname.chess.match.Overlay.Mark.MOVE, "target");
            yes(m.get(sq("e7")) == com.yourname.chess.match.Overlay.Mark.PREMOVE && m.get(sq("e5")) == com.yourname.chess.match.Overlay.Mark.PREMOVE, "queued");
            yes(m.get(sq("e4")) == com.yourname.chess.match.Overlay.Mark.LAST_TO, "last move still shown");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
