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
import com.yourname.chess.engine.variant.Giveaway;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.GameRecord;
import com.yourname.chess.match.Premoves;
import com.yourname.chess.match.Premoves.Queued;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Tests for Giveaway (the mode where capturing is forced and you win by losing everything). Pure Java. */
public final class GiveawayTests {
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
        return new Game(fen, GameMode.GIVEAWAY);
    }

    static List<String> ucis(List<Move> moves) {
        List<String> out = new ArrayList<>();
        for (Move m : moves) out.add(m.toUci());
        java.util.Collections.sort(out);
        return out;
    }

    static boolean isCapture(Position p, Move m) {
        return p.capturedPiece(m) != null;
    }

    /** Move count of the Giveaway rules (the numbers published for antichess). */
    static long perft(Position p, int depth) {
        if (depth == 0) return 1;
        List<Move> moves = Giveaway.legalMoves(p);
        if (depth == 1) return moves.size();
        long n = 0;
        for (Move m : moves) n += perft(p.play(m), depth - 1);
        return n;
    }

    public static void main(String[] args) {
        run("mode ids: missing or unknown means standard, only standard allows bots", () -> {
            yes(GameMode.fromId(null) == GameMode.STANDARD, "null");
            yes(GameMode.fromId("nonsense") == GameMode.STANDARD, "unknown");
            yes(GameMode.fromId("giveaway") == GameMode.GIVEAWAY, "giveaway");
            yes(GameMode.GIVEAWAY.id().equals("giveaway"), "id");
            yes(GameMode.GIVEAWAY.allowsBots() == false && GameMode.STANDARD.allowsBots(), "bots");
            yes(GameMode.GIVEAWAY.displayName().equals("Giveaway"), "name");
            yes(GameMode.STANDARD.nextSelectable() == GameMode.GIVEAWAY, "cycle forward");
            yes(GameMode.CRAZYHOUSE.nextSelectable() == GameMode.STANDARD, "cycle wraps back to standard");
        });

        run("start position has the 20 ordinary moves and no captures", () -> {
            Game g = new Game(GameMode.GIVEAWAY);
            yes(g.legalMoves().size() == 20, "20 moves, got " + g.legalMoves().size());
            yes(g.mode() == GameMode.GIVEAWAY, "mode");
            yes(!g.isOver(), "ongoing");
        });

        run("a capture is compulsory: after 1.e4 d5 white may only play exd5", () -> {
            Game g = new Game(GameMode.GIVEAWAY);
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("d7"), sq("d5"), null);
            yes(ucis(g.legalMoves()).equals(List.of("e4d5")), "only exd5, got " + ucis(g.legalMoves()));
        });

        run("with several captures you may choose, but only among captures", () -> {
            Game g = game("8/8/8/2p1p3/3R4/8/8/8 w - - 0 1");
            // Rook d4 attacks nothing... make two real captures:
            Game h = game("8/8/8/2p1p3/2R5/8/8/8 w - - 0 1");
            yes(ucis(h.legalMoves()).equals(List.of("c4c5")), "one capture: " + ucis(h.legalMoves()));
            Game k = game("8/8/8/2p1p3/4R3/8/8/8 w - - 0 1");
            yes(ucis(k.legalMoves()).equals(List.of("e4e5")), "e5 only " + ucis(k.legalMoves()));
            Game two = game("8/2p5/8/8/2R1p3/8/8/8 w - - 0 1");
            yes(ucis(two.legalMoves()).equals(List.of("c4c7", "c4e4")), "two captures: " + ucis(two.legalMoves()));
            yes(g.legalMoves().size() > 0, "sanity");
        });

        run("en passant counts as a capture and is forced", () -> {
            Game g = game("8/8/8/3pP3/8/8/8/8 w - d6 0 1");
            yes(ucis(g.legalMoves()).equals(List.of("e5d6")), "only e5xd6 e.p., got " + ucis(g.legalMoves()));
        });

        run("there is no check: you may leave your king attacked", () -> {
            Game g = game("4r2k/8/8/8/8/8/P7/4K3 w - - 0 1");
            yes(!g.inCheck(), "no check shown");
            yes(!g.showsCheck(), "no check overlay");
            yes(ucis(g.legalMoves()).contains("a2a3"), "a pawn move is allowed while the king is attacked");
            yes(ucis(g.legalMoves()).contains("e1e2"), "the king may even step along the file");
        });

        run("a king can be captured and the game goes on while the owner has other pieces", () -> {
            Game g = game("8/8/8/R2k4/8/8/p7/4K3 w - - 0 1");
            g.play(sq("a5"), sq("d5"), null);
            yes(!g.isOver(), "black still has a pawn");
            yes(g.position().kingSquare(Color.BLACK) < 0, "black king is gone");
            yes(g.legalMoves().size() > 0, "black can move");
        });

        run("there is no castling", () -> {
            Game g = game("r3k2r/p6p/8/8/8/8/P6P/R3K2R w KQkq - 0 1"); // pawns keep the rooks from capturing
            List<String> u = ucis(g.legalMoves());
            yes(!u.contains("e1g1") && !u.contains("e1c1"), "no castling: " + u);
            yes(u.contains("e1f1"), "king step still there");
        });

        run("a pawn may promote to a king (five choices) and SAN says =K", () -> {
            Game g = game("7k/P7/8/8/8/8/8/7K w - - 0 1");
            int promos = 0;
            for (Move m : g.legalMoves()) if (m.from() == sq("a7") && m.to() == sq("a8")) promos++;
            yes(promos == 5, "Q R B N K, got " + promos);
            yes(g.needsPromotion(sq("a7"), sq("a8")), "needs a choice");
            var rec = g.play(sq("a7"), sq("a8"), PieceType.KING);
            yes(rec.san().equals("a8=K"), "san " + rec.san());
            Piece p = g.position().pieceAt(sq("a8"));
            yes(p != null && p.type() == PieceType.KING && p.color() == Color.WHITE, "a white king stands on a8");
        });

        run("losing every piece wins", () -> {
            Game g = game("8/8/8/R2k4/8/8/8/8 w - - 0 1");
            g.play(sq("a5"), sq("d5"), null);
            yes(g.status() == Game.Status.NO_MOVES_WIN, "status " + g.status());
            yes(g.winner() == Color.BLACK, "black, who lost everything, wins");
            yes(g.isOver(), "over");
            yes(Pgn.result(g).equals("0-1"), "pgn result " + Pgn.result(g));
        });

        run("having no legal move (stalemate) is a win for the stalemated side", () -> {
            Game g = game("8/8/8/8/p7/8/P7/8 w - - 0 1");
            g.play(sq("a2"), sq("a3"), null);
            yes(g.status() == Game.Status.NO_MOVES_WIN, "status " + g.status());
            yes(g.winner() == Color.BLACK, "the blocked side wins");
        });

        run("check and checkmate do not exist: a position that is mate in chess goes on", () -> {
            // Fool's-mate position: white to move, king attacked, but in Giveaway the game simply continues.
            Game g = game("rnb1kbnr/pppp1ppp/8/4p3/6Pq/5P2/PPPPP2P/RNBQKBNR w KQkq - 1 3");
            yes(!g.isOver(), "not over");
            yes(!g.legalMoves().isEmpty(), "white can move");
        });

        run("insufficient material is not a draw, threefold repetition is", () -> {
            Game g = game("k7/8/8/8/8/8/8/K7 w - - 0 1");
            yes(!g.isOver(), "two bare kings are not a dead draw here");
            for (int i = 0; i < 2; i++) {
                g.play(sq("a1"), sq("b1"), null);
                g.play(sq("a8"), sq("b8"), null);
                g.play(sq("b1"), sq("a1"), null);
                g.play(sq("b8"), sq("a8"), null);
            }
            yes(g.status() == Game.Status.DRAW_THREEFOLD, "status " + g.status());
        });

        run("the fifty-move rule still applies", () -> {
            Game g = game("k7/8/8/8/8/8/8/K7 w - - 99 80");
            g.play(sq("a1"), sq("b1"), null);
            yes(g.status() == Game.Status.DRAW_FIFTY_MOVE, "status " + g.status());
        });

        run("running out of time loses, even with a bare king against a bare king", () -> {
            Game g = game("k7/8/8/8/8/8/8/K7 w - - 0 1");
            g.timeout(Color.BLACK);
            yes(g.status() == Game.Status.TIMEOUT && g.winner() == Color.WHITE, "black flagged, white wins: " + g.status());
        });

        run("standard games are untouched", () -> {
            Game g = new Game();
            yes(g.mode() == GameMode.STANDARD, "mode");
            g.play(sq("f2"), sq("f3"), null);
            g.play(sq("e7"), sq("e5"), null);
            g.play(sq("g2"), sq("g4"), null);
            var rec = g.play(sq("d8"), sq("h4"), null);
            yes(g.status() == Game.Status.CHECKMATE && rec.san().equals("Qh4#") && rec.check(), "fool's mate still works");
            yes(g.inCheck() == false, "inCheck is false once the game is over, as before");
            yes(g.showsCheck(), "but the king is still shown attacked");
        });

        run("PGN carries the Variant tag and the result", () -> {
            Game g = game("8/8/8/R2k4/8/8/8/8 w - - 0 1");
            g.play(sq("a5"), sq("d5"), null);
            String pgn = Pgn.of(g, "A", "B", "Test", "Test", LocalDate.of(2026, 12, 19));
            yes(pgn.contains("[Variant \"Antichess\"]"), "variant tag:\n" + pgn);
            yes(pgn.contains("[Result \"0-1\"]"), "result tag");
            Game std = new Game();
            yes(!Pgn.of(std, "A", "B", "T", "T", LocalDate.of(2026, 12, 19)).contains("Variant"), "no tag for standard");
        });

        run("a saved record of a Giveaway game replays with its mode, an old one is standard", () -> {
            GameRecord r = new GameRecord();
            r.startFen = Position.START_FEN;
            r.mode = "giveaway";
            r.moves = List.of("e2e4", "d7d5", "e4d5");
            r.status = "ONGOING";
            Game g = r.replay();
            yes(g.mode() == GameMode.GIVEAWAY && g.history().size() == 3, "replayed");
            GameRecord old = new GameRecord();
            old.startFen = Position.START_FEN;
            old.moves = List.of("e2e4", "e7e5");
            old.status = "ONGOING";
            yes(old.replay().mode() == GameMode.STANDARD, "no mode saved means standard");
            r.status = "NO_MOVES_WIN";
            r.winner = "BLACK";
            yes(r.resultText().contains("wins"), "result text " + r.resultText());
        });

        run("the match layer keeps the mode through a reset and only changes it in the lobby", () -> {
            ChessMatch m = new ChessMatch(UUID.randomUUID());
            yes(m.mode() == GameMode.STANDARD, "starts standard");
            m.setMode(GameMode.GIVEAWAY);
            yes(m.game().mode() == GameMode.GIVEAWAY, "the game follows the mode");
            UUID a = UUID.randomUUID(), b = UUID.randomUUID();
            m.addPlayer(a, Color.WHITE);
            m.addPlayer(b, Color.BLACK);
            m.start();
            boolean refused = false;
            try {
                m.setMode(GameMode.STANDARD);
            } catch (RuntimeException e) {
                refused = true;
            }
            yes(refused, "no mode change after the start");
            m.play(a, sq("e2"), sq("e4"), null);
            m.reset();
            yes(m.mode() == GameMode.GIVEAWAY && m.game().mode() == GameMode.GIVEAWAY, "reset (rematch) keeps the mode");
            yes(m.game().history().isEmpty(), "fresh game");
        });

        run("premoves: a forced capture cancels a premove that is not a capture, and says why", () -> {
            Game g = new Game(GameMode.GIVEAWAY);
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("d7"), sq("d5"), null); // white now must take on d5
            List<Queued> q = List.of(new Queued(sq("g1"), sq("f3")));
            Premoves.Decision d = Premoves.next(g, q);
            yes(d.cancel(), "g1f3 is not legal now");
            yes(Premoves.cancelReason(g, q).contains("must capture"), Premoves.cancelReason(g, q));
        });

        run("premoves: a queued move that happens to be the forced capture is played", () -> {
            Game g = new Game(GameMode.GIVEAWAY);
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("d7"), sq("d5"), null);
            Premoves.Decision d = Premoves.next(g, List.of(new Queued(sq("e4"), sq("d5"))));
            yes(!d.cancel() && d.move().toUci().equals("e4d5"), "plays exd5");
        });

        run("premoves: without a forced capture they play as in normal chess; the usual message otherwise", () -> {
            Game g = new Game(GameMode.GIVEAWAY);
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("e7"), sq("e5"), null);
            yes(!Premoves.next(g, List.of(new Queued(sq("g1"), sq("f3")))).cancel(), "Nf3 plays");
            List<Queued> bad = List.of(new Queued(sq("a1"), sq("a5")));
            yes(Premoves.next(g, bad).cancel(), "an impossible premove is cancelled");
            yes(Premoves.cancelReason(g, bad).equals("Premove cancelled."), "plain message: " + Premoves.cancelReason(g, bad));
        });

        run("premoves: a pawn reaching the last rank queens; castling squares are not offered in Giveaway", () -> {
            Game g = game("7k/P7/8/8/8/8/8/7K w - - 0 1");
            Premoves.Decision d = Premoves.next(g, List.of(new Queued(sq("a7"), sq("a8"))));
            yes(!d.cancel() && d.move().promotion() == PieceType.QUEEN, "auto queen");
            Game s = new Game("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
            Piece[] b = Premoves.virtualBoard(s.position(), List.of());
            Set<Integer> with = Premoves.targets(b, Color.WHITE, sq("e1"), true);
            Set<Integer> without = Premoves.targets(b, Color.WHITE, sq("e1"), false);
            yes(with.contains(sq("g1")) && with.contains(sq("c1")), "castling squares offered normally");
            yes(!without.contains(sq("g1")) && !without.contains(sq("c1")), "and left out for Giveaway");
        });

        run("perft of the start position matches the published antichess numbers", () -> {
            Position p = Position.start();
            yes(perft(p, 1) == 20, "depth 1: " + perft(p, 1));
            yes(perft(p, 2) == 400, "depth 2: " + perft(p, 2));
            yes(perft(p, 3) == 8067, "depth 3: " + perft(p, 3));
            yes(perft(p, 4) == 153299, "depth 4: " + perft(p, 4));
            yes(perft(p, 5) == 2732672, "depth 5: " + perft(p, 5));
        });

        run("random whole games: every move is legal, the forced-capture rule holds, replay gives the same game", () -> {
            Random rnd = new Random(20261219);
            int games = 1500, plies = 0, wins = 0, draws = 0, unfinished = 0, kingPromos = 0, forced = 0;
            for (int n = 0; n < games; n++) {
                Game g = new Game(GameMode.GIVEAWAY);
                int guard = 0;
                while (!g.isOver() && guard++ < 400) {
                    Position p = g.position();
                    // The rule, worked out independently from the raw pseudo-legal moves.
                    List<Move> raw = new ArrayList<>();
                    for (Move m : p.pseudoLegalMoves()) if (!p.isCastling(m)) raw.add(m);
                    boolean anyCapture = false;
                    for (Move m : raw) if (isCapture(p, m)) anyCapture = true;
                    List<Move> legal = g.legalMoves();
                    yes(!legal.isEmpty(), "an ongoing game always has a move");
                    if (anyCapture) {
                        forced++;
                        for (Move m : legal) yes(isCapture(p, m), "forced capture violated: " + m.toUci());
                    }
                    yes(!g.inCheck(), "never in check");
                    Move m = legal.get(rnd.nextInt(legal.size()));
                    if (m.promotion() == PieceType.KING) kingPromos++;
                    g.play(m.from(), m.to(), m.promotion());
                    plies++;
                }
                if (g.status() == Game.Status.NO_MOVES_WIN) wins++;
                else if (g.isOver()) draws++;
                else unfinished++;
                if (g.status() == Game.Status.NO_MOVES_WIN) {
                    Position p = g.position();
                    yes(g.winner() == p.turn(), "the winner is the side to move");
                    yes(Giveaway.sideToMoveWins(p), "and it really has no pieces or moves");
                }
                Game again = Game.replay(g.startFen(), GameMode.GIVEAWAY, g.historyUci());
                yes(again.position().toFen().equals(g.position().toFen()), "replay position");
                yes(again.status() == g.status() && again.winner() == g.winner(), "replay status");
                yes(again.historyUci().equals(g.historyUci()), "replay moves");
            }
            System.out.println("       " + games + " games, " + plies + " plies, " + wins + " won by losing everything or being blocked, "
                    + draws + " drawn, " + unfinished + " cut at 400 plies, " + forced + " forced-capture positions, "
                    + kingPromos + " king promotions");
            yes(wins > 0 && forced > 0, "the fuzzing really exercised the rules");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
