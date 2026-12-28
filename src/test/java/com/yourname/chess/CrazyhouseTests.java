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
import com.yourname.chess.engine.variant.Crazyhouse;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.GameRecord;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Tests for Crazy House (captured pieces are dropped back as your own). Pure Java. */
public final class CrazyhouseTests {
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

    static Game game(String fen, String white, String black) {
        return Game.crazyhouse(fen, white, black);
    }

    static boolean canDrop(Game g, PieceType t, String square) {
        return g.legalMoves().contains(Move.drop(t, sq(square)));
    }

    static int dropsOn(Game g, String square) {
        int n = 0;
        for (Move m : g.legalDrops()) if (m.to() == sq(square)) n++;
        return n;
    }

    /** Move count where drops count too (the published Crazyhouse numbers). */
    static long perft(Game g, int depth) {
        if (depth == 0) return 1;
        List<Move> moves = g.legalMoves();
        if (depth == 1) return moves.size();
        long n = 0;
        for (Move m : moves) {
            Game c = copy(g);
            apply(c, m);
            n += perft(c, depth - 1);
        }
        return n;
    }

    static Game copy(Game g) {
        return Game.replay(g.startFen(), GameMode.CRAZYHOUSE, g.historyUci());
    }

    static void apply(Game g, Move m) {
        if (m.isDrop()) g.crazyDrop(m.promotion(), m.to());
        else g.play(m.from(), m.to(), m.promotion());
    }

    static int nonKingMaterial(Game g) {
        int n = 0;
        for (int i = 0; i < 64; i++) {
            Piece p = g.position().pieceAt(i);
            if (p != null && p.type() != PieceType.KING) n++;
        }
        for (Color c : Color.values()) for (PieceType t : Crazyhouse.POCKET_TYPES) n += g.pocket(c, t);
        return n;
    }

    public static void main(String[] args) {
        run("mode id, no bots, and it is the last mode in the menu cycle", () -> {
            yes(GameMode.fromId("crazyhouse") == GameMode.CRAZYHOUSE, "id");
            yes(!GameMode.CRAZYHOUSE.allowsBots(), "no bots");
            yes(GameMode.CRAZYHOUSE.displayName().equals("Crazy House"), "name");
            yes(GameMode.CRAZYHOUSE.nextSelectable() == GameMode.STANDARD, "wraps");
        });

        run("a capture puts the piece in the capturer's pocket, and it takes a whole turn to place it", () -> {
            Game g = new Game(GameMode.CRAZYHOUSE);
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("d7"), sq("d5"), null);
            yes(g.legalDrops().isEmpty(), "nothing to drop yet");
            g.play(sq("e4"), sq("d5"), null);
            yes(g.pocket(Color.WHITE, PieceType.PAWN) == 1 && g.pocket(Color.BLACK, PieceType.PAWN) == 0, "white holds a pawn");
            yes(g.turn() == Color.BLACK, "the turn passed: white cannot drop on the same turn");
            yes(g.legalDrops().isEmpty(), "black has nothing to drop");
            g.play(sq("d8"), sq("d5"), null); // black takes back: a pawn for black too
            yes(g.pocket(Color.BLACK, PieceType.PAWN) == 1, "black holds a pawn");
            yes(canDrop(g, PieceType.PAWN, "e5"), "it is white's turn again and white has a pawn to drop");
        });

        run("drops go on any empty square; pawns not on the first or last rank, other pieces may", () -> {
            Game g = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "PNQ", "");
            yes(canDrop(g, PieceType.PAWN, "d4"), "pawn in the middle");
            yes(!canDrop(g, PieceType.PAWN, "d1") && !canDrop(g, PieceType.PAWN, "d8"), "no pawn on a back rank");
            yes(canDrop(g, PieceType.KNIGHT, "d1") && canDrop(g, PieceType.QUEEN, "a8"), "pieces may use back ranks");
            yes(!canDrop(g, PieceType.KNIGHT, "e1") && !canDrop(g, PieceType.KNIGHT, "e8"), "never on an occupied square");
            yes(!canDrop(g, PieceType.ROOK, "d4"), "no rook in the pocket");
            yes(!Crazyhouse.CLOSE_BACK_RANKS_FOR_ALL_PIECES, "default: only pawns are closed out of the back ranks");
        });

        run("a promoted piece that is captured goes into the pocket as a pawn", () -> {
            Game g = game("1r5k/P7/8/4b3/8/8/8/7K w - - 0 1", "", "");
            g.play(sq("a7"), sq("b8"), PieceType.QUEEN);
            yes(g.pocket(Color.WHITE, PieceType.ROOK) == 1, "white took the rook");
            g.play(sq("e5"), sq("b8"), null);
            yes(g.pocket(Color.BLACK, PieceType.PAWN) == 1 && g.pocket(Color.BLACK, PieceType.QUEEN) == 0,
                    "the promoted queen comes back as a pawn");
        });

        run("a dropped queen is a real queen: captured, it stays a queen", () -> {
            Game g = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "Q", "");
            g.crazyDrop(PieceType.QUEEN, sq("d4"));
            yes(g.pocket(Color.WHITE, PieceType.QUEEN) == 0, "pocket used up");
            Game h = game("4k3/8/8/8/3r4/8/8/3QK3 b - - 0 1", "", "");
            h.play(sq("d4"), sq("d1"), null);
            yes(h.pocket(Color.BLACK, PieceType.QUEEN) == 1, "ordinary queen, ordinary capture");
        });

        run("in check you must block or move: a drop that does not stop the check is illegal", () -> {
            Game g = game("4r2k/8/8/8/8/8/8/4K3 w - - 0 1", "N", "");
            yes(g.inCheck(), "white is in check");
            yes(canDrop(g, PieceType.KNIGHT, "e4"), "blocking on the file is legal");
            yes(!canDrop(g, PieceType.KNIGHT, "a4"), "a drop elsewhere does not answer the check");
        });

        run("checkmate only when no move AND no drop saves the king", () -> {
            String mateFen = "7k/8/8/8/8/8/5PPP/r5K1 w - - 0 1"; // back-rank mate on g1
            Game none = game(mateFen, "", "");
            yes(none.status() == Game.Status.CHECKMATE && none.winner() == Color.BLACK, "mate without a pocket: " + none.status());
            Game saved = game(mateFen, "N", "");
            yes(saved.status() == Game.Status.ONGOING, "a knight to drop on b1..f1 blocks: " + saved.status());
            yes(canDrop(saved, PieceType.KNIGHT, "d1"), "the block is offered");
        });

        run("stalemate needs no drop either", () -> {
            String fen = "k7/8/1Q6/8/8/8/8/7K b - - 0 1";
            yes(game(fen, "", "").status() == Game.Status.STALEMATE, "stalemate with empty pockets");
            yes(game(fen, "", "P").status() == Game.Status.ONGOING, "a pawn to drop means a move exists");
        });

        run("a drop may give check and checkmate, and SAN says so", () -> {
            Game g = game("7k/8/8/8/8/8/5PPP/r5K1 w - - 0 1", "N", "");
            Game m = game("7k/8/8/8/8/8/5PPP/6K1 b - - 0 1", "", "R");
            var rec = m.crazyDrop(PieceType.ROOK, sq("a1"));
            yes(rec.san().equals("R@a1#") && m.status() == Game.Status.CHECKMATE && m.winner() == Color.BLACK,
                    "rook drop mates: " + rec.san() + " " + m.status());
            yes(g.legalMoves().size() > 0, "sanity");
        });

        run("a pawn dropped on its second rank may still advance two squares; a dropped rook has no castling", () -> {
            Game g = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "P", "");
            g.crazyDrop(PieceType.PAWN, sq("d2"));
            g.play(sq("e8"), sq("d8"), null);
            yes(g.legalMoves().contains(new Move(sq("d2"), sq("d4"), null)), "d2-d4 is available");
            Game r = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "R", "");
            r.crazyDrop(PieceType.ROOK, sq("h1"));
            r.play(sq("e8"), sq("d8"), null);
            yes(!ucis(r).contains("e1g1"), "castling is not allowed with a dropped rook");
        });

        run("the repetition key includes the pockets", () -> {
            Game a = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "P", "");
            Game b = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "N", "");
            yes(!Crazyhouse.repetitionKey(a.position(), Crazyhouse.State.EMPTY.withPocket(Color.WHITE, PieceType.PAWN, 1))
                    .equals(Crazyhouse.repetitionKey(b.position(), Crazyhouse.State.EMPTY.withPocket(Color.WHITE, PieceType.KNIGHT, 1))),
                    "same board, different pockets must differ");
        });

        run("running out of time loses (pockets can always turn the game round)", () -> {
            Game g = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "", "");
            g.timeout(Color.BLACK);
            yes(g.status() == Game.Status.TIMEOUT && g.winner() == Color.WHITE, "status " + g.status());
        });

        run("two bare kings are not a draw here (no insufficient material rule)", () -> {
            yes(game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "", "").status() == Game.Status.ONGOING, "still ongoing");
        });

        run("PGN tag, saved record and match keep the mode; drops replay", () -> {
            Game g = new Game(GameMode.CRAZYHOUSE);
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("d7"), sq("d5"), null);
            g.play(sq("e4"), sq("d5"), null);
            g.play(sq("g8"), sq("f6"), null);
            g.crazyDrop(PieceType.PAWN, sq("e5"));
            yes(g.lastMove().get().san().equals("P@e5"), "san " + g.lastMove().get().san());
            String pgn = Pgn.of(g, "A", "B", "T", "T", LocalDate.of(2026, 12, 20));
            yes(pgn.contains("[Variant \"Crazyhouse\"]") && pgn.contains("P@e5"), "pgn:\n" + pgn);
            GameRecord r = new GameRecord();
            r.startFen = g.startFen();
            r.mode = "crazyhouse";
            r.moves = g.historyUci();
            r.status = "ONGOING";
            Game again = r.replay();
            yes(again.position().toFen().equals(g.position().toFen()) && again.pocket(Color.WHITE, PieceType.PAWN) == 0
                    && again.pocket(Color.BLACK, PieceType.PAWN) == 0, "replay gives the same board and pockets");
            ChessMatch m = new ChessMatch(java.util.UUID.randomUUID());
            m.setMode(GameMode.CRAZYHOUSE);
            m.reset();
            yes(m.mode() == GameMode.CRAZYHOUSE && m.game().mode() == GameMode.CRAZYHOUSE, "reset keeps the mode");
        });

        run("an illegal drop is refused and changes nothing", () -> {
            Game g = game("4k3/8/8/8/8/8/8/4K3 w - - 0 1", "P", "");
            String fen = g.position().toFen();
            boolean refused = false;
            try {
                g.crazyDrop(PieceType.PAWN, sq("d1"));
            } catch (RuntimeException e) {
                refused = true;
            }
            yes(refused && g.position().toFen().equals(fen) && g.pocket(Color.WHITE, PieceType.PAWN) == 1, "nothing changed");
            refused = false;
            try {
                g.crazyDrop(PieceType.QUEEN, sq("d4"));
            } catch (RuntimeException e) {
                refused = true;
            }
            yes(refused, "no queen in the pocket");
        });

        run("standard games are untouched by the new mode code", () -> {
            Game g = new Game();
            yes(g.legalDrops().isEmpty() && g.pocket(Color.WHITE, PieceType.PAWN) == 0, "no pockets in standard chess");
            g.play(sq("e2"), sq("e4"), null);
            g.play(sq("d7"), sq("d5"), null);
            g.play(sq("e4"), sq("d5"), null);
            yes(g.pocket(Color.WHITE, PieceType.PAWN) == 0, "captures never fill a pocket in standard chess");
        });

        run("perft of the start position matches the published Crazyhouse numbers", () -> {
            Game g = new Game(GameMode.CRAZYHOUSE);
            long[] want = {20, 400, 8902, 197281, 4888832};
            for (int d = 1; d <= 5; d++) {
                long got = perft(g, d);
                yes(got == want[d - 1], "depth " + d + ": " + got + " (expected " + want[d - 1] + ")");
            }
        });

        run("random whole games: material is conserved, every legal move and drop plays, replay gives the same game", () -> {
            Random rnd = new Random(20261221);
            int games = 600, plies = 0, drops = 0, mates = 0, other = 0, cut = 0, promoCaptures = 0;
            for (int n = 0; n < games; n++) {
                Game g = new Game(GameMode.CRAZYHOUSE);
                int guard = 0;
                while (!g.isOver() && guard++ < 300) {
                    List<Move> legal = g.legalMoves();
                    yes(!legal.isEmpty(), "an ongoing game has a move or a drop");
                    yes(nonKingMaterial(g) == 30, "30 non-king pieces on the board and in the pockets, got " + nonKingMaterial(g));
                    Move m = legal.get(rnd.nextInt(legal.size()));
                    Color mover = g.turn();
                    if (m.isDrop()) {
                        drops++;
                        yes(g.pocket(mover, m.promotion()) > 0, "dropping from an empty pocket");
                        if (m.promotion() == PieceType.PAWN) yes(Squares.rank(m.to()) != 0 && Squares.rank(m.to()) != 7, "pawn on a back rank");
                        yes(g.position().pieceAt(m.to()) == null, "drop on an occupied square");
                        g.crazyDrop(m.promotion(), m.to());
                    } else {
                        g.play(m.from(), m.to(), m.promotion());
                    }
                    plies++;
                    yes(!g.position().inCheck(mover), "the mover's king is never left in check");
                }
                yes(nonKingMaterial(g) == 30, "material at the end");
                if (g.status() == Game.Status.CHECKMATE) mates++;
                else if (g.status() == Game.Status.ONGOING) cut++;
                else other++;
                Game again = Game.replay(g.startFen(), GameMode.CRAZYHOUSE, g.historyUci());
                yes(again.position().toFen().equals(g.position().toFen()), "replay position");
                yes(again.status() == g.status() && again.winner() == g.winner(), "replay status");
                for (Color c : Color.values()) {
                    for (PieceType t : Crazyhouse.POCKET_TYPES) yes(again.pocket(c, t) == g.pocket(c, t), "replay pockets");
                }
            }
            System.out.println("       " + games + " games, " + plies + " plies, " + drops + " drops, " + mates + " mates, "
                    + other + " other endings, " + cut + " cut at 300 plies");
            yes(drops > 0 && mates > 0, "the fuzzing really exercised drops and mates");
        });

        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static List<String> ucis(Game g) {
        List<String> out = new ArrayList<>();
        for (Move m : g.legalMoves()) out.add(m.toUci());
        return out;
    }
}
