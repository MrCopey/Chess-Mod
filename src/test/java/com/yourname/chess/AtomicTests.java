package com.yourname.chess;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.GameMode;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.Pgn;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.variant.Atomic;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.GameRecord;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Tests for Atomic chess (captures explode). Pure Java. */
public final class AtomicTests {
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

    static Game game(String fen) {
        return new Game(fen, GameMode.ATOMIC);
    }

    static List<String> ucis(List<Move> moves) {
        List<String> out = new ArrayList<>();
        for (Move m : moves) out.add(m.toUci());
        java.util.Collections.sort(out);
        return out;
    }

    static boolean empty(Game g, String... squares) {
        for (String s : squares) if (g.position().pieceAt(sq(s)) != null) return false;
        return true;
    }

    static boolean has(Game g, String square, Color c, PieceType t) {
        Piece p = g.position().pieceAt(sq(square));
        return p != null && p.color() == c && p.type() == t;
    }

    static long perft(Position p, int depth) {
        if (depth == 0) return 1;
        List<Move> moves = Atomic.legalMoves(p);
        if (depth == 1) return moves.size();
        long n = 0;
        for (Move m : moves) n += perft(Atomic.play(p, m), depth - 1);
        return n;
    }

    // ---------------------------------------------------------------- an independent oracle for the fuzzing

    /** The Atomic rules written out a second, slower way, straight from the definition. */
    static Set<String> oracle(Position p) {
        Set<String> out = new HashSet<>();
        Color me = p.turn();
        if (p.kingSquare(me) < 0 || p.kingSquare(me.opposite()) < 0) return out;
        for (Move m : p.pseudoLegalMoves()) {
            Piece mover = p.pieceAt(m.from());
            boolean capture = p.capturedPiece(m) != null;
            Piece[] b = new Piece[64];
            for (int i = 0; i < 64; i++) b[i] = p.pieceAt(i);
            Move played = m;
            if (capture) {
                if (mover.type() == PieceType.KING) continue;
                if (m.promotion() != null) {
                    if (m.promotion() != PieceType.QUEEN) continue;
                    played = new Move(m.from(), m.to(), null);
                }
                int cf = Squares.file(m.to()), cr = Squares.rank(m.to());
                if (p.isEnPassant(m)) b[Squares.of(cf, Squares.rank(m.from()))] = null;
                b[m.from()] = null;
                b[m.to()] = null;
                for (int f = cf - 1; f <= cf + 1; f++) {
                    for (int r = cr - 1; r <= cr + 1; r++) {
                        if (!Squares.onBoard(f, r)) continue;
                        Piece n = b[Squares.of(f, r)];
                        if (n != null && n.type() != PieceType.PAWN) b[Squares.of(f, r)] = null;
                    }
                }
            } else {
                Position after = p.play(m);
                for (int i = 0; i < 64; i++) b[i] = after.pieceAt(i);
            }
            int myKing = -1, theirKing = -1;
            for (int i = 0; i < 64; i++) {
                if (b[i] == null || b[i].type() != PieceType.KING) continue;
                if (b[i].color() == me) myKing = i;
                else theirKing = i;
            }
            if (myKing < 0) continue;
            if (theirKing >= 0) {
                boolean touching = Math.abs(Squares.file(myKing) - Squares.file(theirKing)) <= 1
                        && Math.abs(Squares.rank(myKing) - Squares.rank(theirKing)) <= 1;
                if (!touching && attacked(b, myKing, me.opposite())) continue;
            }
            out.add(played.toUci());
        }
        return out;
    }

    /** Is {@code target} attacked by a piece of {@code by} on this raw board (own implementation, not Position's). */
    static boolean attacked(Piece[] b, int target, Color by) {
        int tf = Squares.file(target), tr = Squares.rank(target);
        for (int i = 0; i < 64; i++) {
            Piece pc = b[i];
            if (pc == null || pc.color() != by) continue;
            int f = Squares.file(i), r = Squares.rank(i);
            int df = tf - f, dr = tr - r;
            switch (pc.type()) {
                case PAWN -> {
                    if (Math.abs(df) == 1 && dr == (by == Color.WHITE ? 1 : -1)) return true;
                }
                case KNIGHT -> {
                    if ((Math.abs(df) == 1 && Math.abs(dr) == 2) || (Math.abs(df) == 2 && Math.abs(dr) == 1)) return true;
                }
                case KING -> {
                    if (Math.max(Math.abs(df), Math.abs(dr)) == 1) return true;
                }
                default -> {
                    boolean diag = Math.abs(df) == Math.abs(dr) && df != 0;
                    boolean line = (df == 0) != (dr == 0);
                    boolean ok = switch (pc.type()) {
                        case BISHOP -> diag;
                        case ROOK -> line;
                        default -> diag || line;
                    };
                    if (!ok) break;
                    int sf = Integer.signum(df), sr = Integer.signum(dr);
                    int cf = f + sf, cr = r + sr;
                    boolean blocked = false;
                    while (cf != tf || cr != tr) {
                        if (b[Squares.of(cf, cr)] != null) {
                            blocked = true;
                            break;
                        }
                        cf += sf;
                        cr += sr;
                    }
                    if (!blocked) return true;
                }
            }
        }
        return false;
    }

    public static void main(String[] args) {
        run("Atomic is a selectable mode, saved by id, and has no bots", () -> {
            yes(GameMode.fromId("atomic") == GameMode.ATOMIC, "id");
            yes(!GameMode.ATOMIC.allowsBots(), "no bots");
            yes(GameMode.GIVEAWAY.nextSelectable() == GameMode.ATOMIC, "cycle: giveaway -> atomic");
            yes(GameMode.ATOMIC.nextSelectable() == GameMode.CRAZYHOUSE, "cycle: atomic -> crazy house");
        });

        run("start position has the 20 ordinary moves", () -> {
            Game g = new Game(GameMode.ATOMIC);
            yes(g.legalMoves().size() == 20, "got " + g.legalMoves().size());
        });

        run("a capture blows up the capturer, the captured piece and every non-pawn neighbour, but not pawns", () -> {
            Game g = game("4k3/8/2n1b3/2pp4/8/8/8/3QK3 w - - 0 1");
            g.play(sq("d1"), sq("d5"), null);
            yes(empty(g, "d5", "d1", "c6", "e6"), "queen, victim, knight and bishop are gone");
            yes(has(g, "c5", Color.BLACK, PieceType.PAWN), "the neighbouring pawn survives");
            yes(has(g, "e1", Color.WHITE, PieceType.KING) && has(g, "e8", Color.BLACK, PieceType.KING), "kings untouched");
            yes(!g.isOver(), "game goes on");
            yes(g.lastBlast().contains(sq("d5")) && g.lastBlast().contains(sq("c6")) && g.lastBlast().contains(sq("e6"))
                    && !g.lastBlast().contains(sq("c5")), "lastBlast lists the emptied squares: " + g.lastBlast());
        });

        run("pieces of both colours next to the blast go, including the mover's own", () -> {
            Game h = game("4k3/8/8/2np4/3NB3/8/8/4K3 w - - 0 1");
            h.play(sq("e4"), sq("d5"), null); // Bxd5: the blast on d5 removes the black knight c5 and the white knight d4
            yes(empty(h, "d5", "e4", "c5", "d4"), "both knights, the bishop and the victim are gone");
        });

        run("the capturing pawn explodes too, and a pawn that is captured goes", () -> {
            Game g = game("4k3/8/2n5/3p4/4P3/8/8/4K3 w - - 0 1");
            g.play(sq("e4"), sq("d5"), null);
            yes(empty(g, "e4", "d5", "c6"), "pawn, victim and the knight next to it are gone");
        });

        run("a king can never capture", () -> {
            Game g = game("4k3/8/8/8/8/8/4p3/4K3 w - - 0 1");
            yes(!ucis(g.legalMoves()).contains("e1e2"), "Kxe2 is not allowed: " + ucis(g.legalMoves()));
        });

        run("a move that would blow up your own king is illegal", () -> {
            Game g = game("4k3/8/8/8/8/8/3p4/3QK3 w - - 0 1");
            yes(!ucis(g.legalMoves()).contains("d1d2"), "Qxd2 would explode Ke1: " + ucis(g.legalMoves()));
        });

        run("blowing up the enemy king wins, even when you are in check", () -> {
            Game g = game("7k/6p1/8/4r3/8/8/8/4K1R1 w - - 0 1");
            yes(Atomic.inCheck(g.position(), Color.WHITE), "white is in check from the rook on e5");
            yes(ucis(g.legalMoves()).contains("g1g7"), "Rxg7 is legal: " + ucis(g.legalMoves()));
            var rec = g.play(sq("g1"), sq("g7"), null);
            yes(g.status() == Game.Status.KING_EXPLODED, "status " + g.status());
            yes(g.winner() == Color.WHITE, "white wins");
            yes(rec.san().equals("Rxg7#"), "san " + rec.san());
            yes(Pgn.result(g).equals("1-0"), "pgn result");
        });

        run("a capture that blows up both kings is illegal", () -> {
            Game g = game("8/8/8/8/8/2k1K3/3p4/3Q4 w - - 0 1");
            // Qxd2 explodes d2's neighbours: c3 (black king) and e3 (white king): illegal because it removes the mover's own king.
            yes(!ucis(g.legalMoves()).contains("d1d2"), "not allowed: " + ucis(g.legalMoves()));
        });

        run("kings may touch, and while they touch neither is in check", () -> {
            Game g = game("8/8/8/8/3kK3/8/8/3R4 b - - 0 1");
            yes(!g.inCheck() && !g.showsCheck(), "no check while the kings touch (the rook on d1 does not count)");
            Game step = game("8/p7/8/8/8/3k4/8/4K3 w - - 0 1");
            yes(ucis(step.legalMoves()).contains("e1e2"), "a king may step next to the enemy king");
        });

        run("check, checkmate and stalemate still work", () -> {
            Game g = new Game(GameMode.ATOMIC);
            g.play(sq("f2"), sq("f3"), null);
            g.play(sq("e7"), sq("e5"), null);
            g.play(sq("g2"), sq("g4"), null);
            var rec = g.play(sq("d8"), sq("h4"), null);
            yes(rec.check() && rec.san().equals("Qh4#"), "fool's mate san " + rec.san());
            yes(g.status() == Game.Status.CHECKMATE && g.winner() == Color.BLACK, "mate " + g.status());
            Game s = game("k7/8/1Q6/8/8/8/8/7K b - - 0 1"); // (a king next to the enemy king would be safe in Atomic, so keep them apart)
            yes(s.status() == Game.Status.STALEMATE, "stalemate " + s.status());
        });

        run("en passant: the blast is centred where the pawn lands and the victim goes too", () -> {
            Game g = game("8/2n1b3/8/3pP3/8/8/8/K6k w - d6 0 1");
            yes(ucis(g.legalMoves()).contains("e5d6"), "e.p. is legal");
            g.play(sq("e5"), sq("d6"), null);
            yes(empty(g, "d5", "d6", "e5", "c7", "e7"), "pawn, victim, knight c7 and bishop e7 are gone");
        });

        run("a pawn that captures on the last rank is one move, never promotes, and explodes", () -> {
            Game g = game("1n5k/P7/8/8/8/8/8/K7 w - - 0 1");
            int toB8 = 0;
            for (Move m : g.legalMoves()) if (m.from() == sq("a7") && m.to() == sq("b8")) toB8++;
            yes(toB8 == 1, "one capture move, got " + toB8);
            yes(!g.needsPromotion(sq("a7"), sq("b8")), "no promotion choice");
            yes(g.needsPromotion(sq("a7"), sq("a8")), "a plain push still promotes");
            g.play(sq("a7"), sq("b8"), null);
            yes(empty(g, "a7", "b8"), "pawn and knight are gone");
        });

        run("castling rights vanish when a rook or king is blown up", () -> {
            Game g = game("4k1q1/8/8/8/8/8/6P1/4K2R b K - 0 1");
            g.play(sq("g8"), sq("g2"), null);
            yes(empty(g, "h1", "g2", "g8"), "queen, pawn and the rook on h1 are gone");
            yes((g.position().castlingRights() & Position.WK) == 0, "white can no longer castle");
        });

        run("only two bare kings are a dead draw; running out of time loses otherwise", () -> {
            yes(game("k7/8/8/8/8/8/8/K7 w - - 0 1").status() == Game.Status.DRAW_INSUFFICIENT_MATERIAL, "bare kings");
            yes(game("k7/8/8/8/8/8/8/KN6 w - - 0 1").status() == Game.Status.ONGOING, "king and knight go on");
            Game t = game("k7/8/8/8/8/8/8/KN6 w - - 0 1");
            t.timeout(Color.BLACK);
            yes(t.status() == Game.Status.TIMEOUT && t.winner() == Color.WHITE, "flag loses: " + t.status());
        });

        run("PGN, record and match keep the Atomic mode", () -> {
            Game g = game("7k/6p1/8/4r3/8/8/8/4K1R1 w - - 0 1");
            g.play(sq("g1"), sq("g7"), null);
            String pgn = Pgn.of(g, "A", "B", "T", "T", LocalDate.of(2026, 12, 19));
            yes(pgn.contains("[Variant \"Atomic\"]"), "variant tag");
            GameRecord r = new GameRecord();
            r.startFen = g.startFen();
            r.mode = "atomic";
            r.moves = g.historyUci();
            r.status = "KING_EXPLODED";
            r.winner = "WHITE";
            yes(r.replay().status() == Game.Status.KING_EXPLODED, "replays to the same ending");
            yes(r.resultText().contains("blown up"), r.resultText());
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            m.setMode(GameMode.ATOMIC);
            m.reset();
            yes(m.mode() == GameMode.ATOMIC && m.game().mode() == GameMode.ATOMIC, "reset keeps atomic");
        });

        run("perft of the start position matches the published atomic numbers", () -> {
            Position p = Position.start();
            long[] want = {20, 400, 8902, 197326, 4864979};
            for (int d = 1; d <= 5; d++) {
                long got = perft(p, d);
                yes(got == want[d - 1], "depth " + d + ": " + got + " (expected " + want[d - 1] + ")");
            }
        });

        run("random whole games: engine agrees with an independent rule check, replay gives the same game", () -> {
            Random rnd = new Random(20261220);
            int games = 1200, plies = 0, exploded = 0, mates = 0, draws = 0, cut = 0, captures = 0, kingsTouching = 0;
            for (int n = 0; n < games; n++) {
                Game g = new Game(GameMode.ATOMIC);
                int guard = 0;
                while (!g.isOver() && guard++ < 300) {
                    Position p = g.position();
                    Set<String> want = oracle(p);
                    Set<String> got = new HashSet<>(ucis(g.legalMoves()));
                    yes(got.equals(want), "legal moves differ at " + p.toFen() + "\n engine only: " + minus(got, want)
                            + "\n oracle only: " + minus(want, got));
                    int a = p.kingSquare(Color.WHITE), b = p.kingSquare(Color.BLACK);
                    if (Math.abs(Squares.file(a) - Squares.file(b)) <= 1 && Math.abs(Squares.rank(a) - Squares.rank(b)) <= 1) {
                        kingsTouching++;
                        yes(!g.showsCheck(), "no check while the kings touch");
                    }
                    List<Move> legal = g.legalMoves();
                    Move m = legal.get(rnd.nextInt(legal.size()));
                    if (p.capturedPiece(m) != null) {
                        captures++;
                        yes(p.pieceAt(m.from()).type() != PieceType.KING, "a king captured");
                        yes(m.promotion() == null, "a promoting capture must be a single move");
                    }
                    g.play(m.from(), m.to(), m.promotion());
                    plies++;
                    yes(g.position().kingSquare(p.turn()) >= 0, "the mover's own king is never blown up");
                }
                switch (g.status()) {
                    case KING_EXPLODED -> {
                        exploded++;
                        yes(g.position().kingSquare(g.position().turn()) < 0 && g.winner() == g.position().turn().opposite(),
                                "the winner is the side whose king is left");
                    }
                    case CHECKMATE -> mates++;
                    case ONGOING -> cut++;
                    default -> draws++;
                }
                Game again = Game.replay(g.startFen(), GameMode.ATOMIC, g.historyUci());
                yes(again.position().toFen().equals(g.position().toFen()), "replay position");
                yes(again.status() == g.status() && again.winner() == g.winner(), "replay status");
            }
            System.out.println("       " + games + " games, " + plies + " plies, " + captures + " captures, " + exploded
                    + " kings blown up, " + mates + " mates, " + draws + " other endings, " + cut + " cut at 300 plies, "
                    + kingsTouching + " positions with touching kings");
            yes(exploded > 0 && captures > 0, "the fuzzing really exercised the rules");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static Set<String> minus(Set<String> a, Set<String> b) {
        Set<String> out = new HashSet<>(a);
        out.removeAll(b);
        return out;
    }
}
