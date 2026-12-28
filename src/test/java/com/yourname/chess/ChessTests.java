package com.yourname.chess;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Pgn;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.Squares;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.mc.board.Geometry;
import com.yourname.chess.mc.board.Labels;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.GameRecord;
import com.yourname.chess.match.HistoryQuery;
import com.yourname.chess.match.Overlay;
import com.yourname.chess.match.TurnException;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** Plain-Java test runner: {@code java -cp out com.yourname.chess.ChessTests}. Exits non-zero on failure. */
public final class ChessTests {
    private static int passed, failed;

    public static void main(String[] args) {
        run("perft start position", ChessTests::perftStart);
        run("perft kiwipete (castling, ep, promotion mix)", ChessTests::perftKiwipete);
        run("perft position 3 (en passant pins)", ChessTests::perftPos3);
        run("perft position 4 (promotions, checks)", ChessTests::perftPos4);
        run("perft position 5", ChessTests::perftPos5);
        run("fool's mate", ChessTests::foolsMate);
        run("stalemate", ChessTests::stalemate);
        run("castling both sides", ChessTests::castling);
        run("castling through check is illegal", ChessTests::castlingThroughCheck);
        run("en passant", ChessTests::enPassant);
        run("promotion", ChessTests::promotion);
        run("san disambiguation", ChessTests::sanDisambiguation);
        run("threefold repetition", ChessTests::threefold);
        run("fifty-move rule", ChessTests::fiftyMove);
        run("insufficient material", ChessTests::insufficient);
        run("replay from saved moves", ChessTests::replay);
        run("turn order 2v2", ChessTests::turnOrder2v2);
        run("turn order 1v3", ChessTests::turnOrder1v3);
        run("turn order 3v2 uneven rotation", ChessTests::turnOrder3v2);
        run("out-of-turn and illegal moves do not advance turn", ChessTests::rejectedMoves);
        run("removing a player keeps rotation fair", ChessTests::removePlayer);
        run("team forfeits when emptied", ChessTests::teamEmptied);
        run("resign and draw offers", ChessTests::resignAndDraw);
        run("large teams (no limit)", ChessTests::largeTeams);
        run("match restore keeps turn rotation", ChessTests::matchRestore);
        run("saved results (resign/draw) restore", ChessTests::resultRestore);
        run("bot: always legal, all levels", ChessTests::botLegal);
        run("bot: finds mate in one at every level", ChessTests::botMateInOne);
        run("bot: strong levels do not hang the queen", ChessTests::botNoHang);
        run("bot: level table is monotonic", ChessTests::botLevels);
        run("board geometry: squares tile exactly, all rotations", ChessTests::geometryTiles);
        run("board geometry: white side and a1 corner per rotation", ChessTests::geometryOrientation);
        run("board labels: inside border, no overlaps", ChessTests::labelsFit);
        run("overlay: selection is private, last move is public", ChessTests::overlayPrivacy);
        run("overlay: captures and check", ChessTests::overlayCaptureCheck);
        run("absence: pause, countdown and expiry", ChessTests::absenceExpires);
        run("absence: coming back or turn passing resets it", ChessTests::absenceResets);
        run("absence: nobody online means no countdown", ChessTests::absenceNobodyOnline);
        run("deadlines survive a restart", ChessTests::deadlinesRoundTrip);
        run("pgn: fool's mate", ChessTests::pgnFoolsMate);
        run("pgn: custom start, black to move, tag escaping", ChessTests::pgnCustomStart);
        run("pgn: unfinished and aborted games use *", ChessTests::pgnUnfinished);
        run("rematch: teams kept, colours swap, new game starts", ChessTests::rematchSwap);
        run("history: saved record rebuilds its PGN and result", ChessTests::historyRecordReplay);
        run("history: search words (who, against whom, when)", ChessTests::historyParse);
        run("history: filtering, ordering, paging", ChessTests::historySearch);
        run("chess set ids", ChessTests::setIds);
        run("chess set description wrapping", ChessTests::setWrap);

        System.out.println("\n" + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------ helpers

    private interface Body { void run() throws Exception; }

    private static void run(String name, Body body) {
        try {
            body.run();
            passed++;
            System.out.println("PASS  " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL  " + name + " -> " + t);
        }
    }

    private static void eq(Object expected, Object actual, String what) {
        if (!expected.equals(actual)) throw new AssertionError(what + ": expected " + expected + " but was " + actual);
    }

    private static void yes(boolean cond, String what) {
        if (!cond) throw new AssertionError(what);
    }

    private static void perft(String fen, long... expected) {
        Position p = Position.fromFen(fen);
        for (int d = 0; d < expected.length; d++) {
            eq(expected[d], p.perft(d + 1), "perft depth " + (d + 1));
        }
    }

    private static void moves(Game g, String... uci) {
        for (String u : uci) {
            Move m = Move.fromUci(u);
            g.play(m.from(), m.to(), m.promotion());
        }
    }

    private static Move mv(String uci) {
        return Move.fromUci(uci);
    }

    // ------------------------------------------------------------ engine

    private static void perftStart() {
        perft(Position.START_FEN, 20, 400, 8902, 197281);
    }

    private static void perftKiwipete() {
        perft("r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1", 48, 2039, 97862);
    }

    private static void perftPos3() {
        perft("8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1", 14, 191, 2812, 43238);
    }

    private static void perftPos4() {
        perft("r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1", 6, 264, 9467);
    }

    private static void perftPos5() {
        perft("rnbq1k1r/pp1Pbppp/2p5/8/2B5/8/PPP1NnPP/RNBQK2R w KQ - 1 8", 44, 1486, 62379);
    }

    private static void pgnFoolsMate() {
        Game g = new Game();
        moves(g, "f2f3", "e7e5", "g2g4", "d8h4");
        eq("1. f3 e5 2. g4 Qh4# 0-1", Pgn.moveText(g), "move text");
        String pgn = Pgn.of(g, "Alice & Bob", "Bot 400", "Minecraft Chess", "Minecraft", java.time.LocalDate.of(2026, 12, 14));
        yes(pgn.contains("[Result \"0-1\"]"), "result tag");
        yes(pgn.contains("[White \"Alice & Bob\"]"), "white tag");
        yes(pgn.contains("[Date \"2026.12.14\"]"), "date tag");
        yes(!pgn.contains("[FEN"), "normal start has no FEN tag");
    }

    private static void pgnCustomStart() {
        Game g = new Game("rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 2");
        moves(g, "g8f6", "d2d4");
        eq("2... Nf6 3. d4 *", Pgn.moveText(g), "numbering continues from the FEN");
        String pgn = Pgn.of(g, "A \"quoted\" name\nsecond line", "", "E", "S", java.time.LocalDate.of(2026, 1, 2));
        yes(pgn.contains("[SetUp \"1\"]") && pgn.contains("[FEN \"rnbqkbnr"), "FEN tags");
        yes(pgn.contains("[White \"A \\\"quoted\\\" name second line\"]"), "quotes escaped, newline removed");
        yes(pgn.contains("[Black \"?\"]"), "blank name becomes ?");
    }

    private static void pgnUnfinished() {
        Game g = new Game();
        eq("*", Pgn.moveText(g), "no moves yet");
        moves(g, "e2e4");
        eq("*", Pgn.result(g), "ongoing");
        g.abort();
        eq("*", Pgn.result(g), "aborted");
        Game r = new Game();
        moves(r, "e2e4", "e7e5");
        r.resign(Color.WHITE);
        eq("0-1", Pgn.result(r), "white resigned");
        Game d = new Game();
        moves(d, "e2e4");
        d.agreeDraw();
        eq("1/2-1/2", Pgn.result(d), "agreed draw");
    }

    private static GameRecord record(int id, long endedAt, String white, String black, String status, String winner,
                                     String... uci) {
        GameRecord r = new GameRecord();
        r.id = id;
        r.endedAtMillis = endedAt;
        r.matchNumber = 3;
        r.white.add(white.startsWith("Bot") ? new GameRecord.Player(white, null, 1200)
                : new GameRecord.Player(white, "uuid-" + white, 0));
        r.black.add(black.startsWith("Bot") ? new GameRecord.Player(black, null, 1200)
                : new GameRecord.Player(black, "uuid-" + black, 0));
        r.startFen = Position.START_FEN;
        r.moves = new ArrayList<>(List.of(uci));
        r.status = status;
        r.winner = winner;
        return r;
    }

    private static void rematchSwap() {
        ChessMatch m = new ChessMatch(java.util.UUID.randomUUID());
        java.util.UUID a = java.util.UUID.randomUUID(), b = java.util.UUID.randomUUID(), c = java.util.UUID.randomUUID();
        m.addPlayer(a, Color.WHITE);
        m.addPlayer(c, Color.WHITE);
        m.addPlayer(b, Color.BLACK);
        m.start();
        moves(m.game(), "e2e4", "e7e5");
        m.resign(a);
        eq(ChessMatch.Phase.FINISHED, m.phase(), "game over");

        // exactly what MatchManager.startRematch does
        List<java.util.UUID> white = new ArrayList<>(m.team(Color.WHITE));
        List<java.util.UUID> black = new ArrayList<>(m.team(Color.BLACK));
        m.reset();
        for (java.util.UUID u : white) m.switchTeam(u);
        for (java.util.UUID u : black) m.switchTeam(u);
        eq(java.util.Set.of(b), new java.util.HashSet<>(m.team(Color.WHITE)), "old black is now white");
        eq(java.util.Set.of(a, c), new java.util.HashSet<>(m.team(Color.BLACK)), "old white is now black");
        m.start();
        eq(ChessMatch.Phase.ACTIVE, m.phase(), "rematch is running");
        yes(m.game().history().isEmpty(), "fresh board");
        eq(b, m.currentTurn().orElseThrow().player(), "the new white player moves first");
    }

    private static void historyRecordReplay() {
        GameRecord r = record(7, 1_800_000_000_000L, "Alice", "Bot 1200", "CHECKMATE", "BLACK",
                "f2f3", "e7e5", "g2g4", "d8h4");
        eq("0-1", r.resultTag(), "result tag");
        eq("1. f3 e5 2. g4 Qh4# 0-1", r.moveText(), "move text");
        eq(2, r.moveCount(), "full moves");
        yes(r.pgn().contains("[White \"Alice\"]") && r.pgn().contains("[Black \"Bot 1200\"]"), "names in PGN");
        yes(r.pgn().contains("[Result \"0-1\"]"), "result in PGN");
        yes(r.resultText().startsWith("Checkmate. Black (Bot 1200) wins"), "result text: " + r.resultText());

        GameRecord cut = record(8, 1_800_000_000_000L, "Alice", "Bob", "ONGOING", null, "e2e4", "e7e5");
        yes(!cut.finished(), "cut-off game is not finished");
        eq("*", cut.resultTag(), "cut-off result");
        eq("1. e4 e5 *", cut.moveText(), "cut-off moves");

        GameRecord resigned = record(9, 1_800_000_000_000L, "Alice", "Bob", "RESIGNED", "WHITE", "e2e4", "e7e5");
        eq("1-0", resigned.resultTag(), "resigned result");
    }

    private static void historyParse() {
        try {
            HistoryQuery q = HistoryQuery.parse("Steve vs Alex 7d");
            eq("Steve", q.playerA, "A");
            eq("Alex", q.playerB, "B");
            eq(7 * 86_400_000L, q.windowMillis, "7 days");
            eq(12 * 3_600_000L, HistoryQuery.parse("12h").windowMillis, "12 hours");
            eq(14 * 86_400_000L, HistoryQuery.parse("2w Steve").windowMillis, "2 weeks");
            eq("Alex", HistoryQuery.parse("vs Alex").playerA, "leading vs");
            eq("Alex", HistoryQuery.parse("Steve Alex").playerB, "two names without vs");
            yes(HistoryQuery.parse("   ").playerA == null, "blank = everything");
        } catch (HistoryQuery.QueryException e) {
            throw new AssertionError("valid query rejected: " + e.getMessage());
        }
        for (String bad : new String[]{"a b c", "a vs b vs c", "1d 2d", "0d", "a b vs c"}) {
            try {
                HistoryQuery.parse(bad);
                throw new AssertionError("accepted bad query: " + bad);
            } catch (HistoryQuery.QueryException expected) {
                // good
            }
        }
    }

    private static void historySearch() throws HistoryQuery.QueryException {
        long now = 1_800_000_000_000L;
        long hour = 3_600_000L, day = 24 * hour;
        List<GameRecord> all = new ArrayList<>();
        all.add(record(1, now - 10 * day, "Steve", "Alex", "CHECKMATE", "WHITE", "e2e4"));
        all.add(record(2, now - 2 * day, "Alex", "Steve", "DRAW_AGREED", null, "e2e4"));
        all.add(record(3, now - 3 * hour, "Steve", "Bot 1200", "RESIGNED", "BLACK", "e2e4"));
        all.add(record(4, now - hour, "Mia", "Alex", "CHECKMATE", "BLACK", "e2e4"));

        eq(List.of(4, 3, 2, 1), ids(HistoryQuery.parse("").run(all, now)), "newest first");
        eq(List.of(3, 2, 1), ids(HistoryQuery.parse("steve").run(all, now)), "name ignores case");
        eq(List.of(2, 1), ids(HistoryQuery.parse("Steve vs Alex").run(all, now)), "opposite sides, either colour");
        eq(List.of(2), ids(HistoryQuery.parse("Steve vs Alex 7d").run(all, now)), "time window");
        eq(List.of(3), ids(HistoryQuery.parse("Steve vs bot").run(all, now)), "any bot");
        eq(List.of(4, 3), ids(HistoryQuery.parse("12h").run(all, now)), "last 12 hours");
        eq(List.of(), ids(HistoryQuery.parse("Mia vs Steve").run(all, now)), "never played each other");
        eq(List.of(2, 1), ids(HistoryQuery.parse("uuid-Alex vs Steve").run(all, now)), "uuid also matches");

        List<Integer> nums = List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);
        eq(3, HistoryQuery.pageCount(11, 5), "page count");
        eq(1, HistoryQuery.pageCount(0, 5), "empty list still has a page");
        eq(List.of(11), HistoryQuery.page(nums, 3, 5), "last page");
        eq(List.of(11), HistoryQuery.page(nums, 99, 5), "page clamps high");
        eq(List.of(1, 2, 3, 4, 5), HistoryQuery.page(nums, 0, 5), "page clamps low");
        eq("just now", HistoryQuery.ago(now, now - 20_000), "ago seconds");
        eq("5 min ago", HistoryQuery.ago(now, now - 5 * 60_000), "ago minutes");
        eq("3 h ago", HistoryQuery.ago(now, now - 3 * hour), "ago hours");
        eq("1 day ago", HistoryQuery.ago(now, now - day), "ago day");
        eq("10 days ago", HistoryQuery.ago(now, now - 10 * day), "ago days");
    }

    private static List<Integer> ids(List<GameRecord> list) {
        List<Integer> out = new ArrayList<>();
        for (GameRecord r : list) out.add(r.id);
        return out;
    }

    private static void foolsMate() {
        Game g = new Game();
        moves(g, "f2f3", "e7e5", "g2g4", "d8h4");
        eq(Game.Status.CHECKMATE, g.status(), "status");
        eq(Color.BLACK, g.winner(), "winner");
        eq("Qh4#", g.history().get(3).san(), "san");
        yes(g.legalMoves().isEmpty(), "no moves after mate");
        try {
            moves(g, "a2a3");
            throw new AssertionError("move after mate accepted");
        } catch (IllegalMoveException expected) {
            // good
        }
    }

    private static void stalemate() {
        Game g = new Game("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1");
        eq(Game.Status.STALEMATE, g.status(), "status");
        yes(g.winner() == null, "no winner");
    }

    private static void castling() {
        Game g = new Game("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1");
        eq(26, g.legalMoves().size(), "legal moves incl. both castles");
        MoveRecord r = g.play(Squares.parse("e1"), Squares.parse("g1"), null);
        eq("O-O", r.san(), "kingside san");
        eq('R', g.position().pieceAt(Squares.parse("f1")).fenChar(), "rook moved to f1");
        yes(g.position().pieceAt(Squares.parse("h1")) == null, "h1 empty");
        r = g.play(Squares.parse("e8"), Squares.parse("c8"), null);
        eq("O-O-O", r.san(), "queenside san");
        eq('r', g.position().pieceAt(Squares.parse("d8")).fenChar(), "rook moved to d8");
        yes(g.position().pieceAt(Squares.parse("a8")) == null, "a8 empty");
    }

    private static void castlingThroughCheck() {
        // Black rook on f8 attacks f1: white may not castle kingside, but may castle queenside.
        Game g = new Game("5r1k/8/8/8/8/8/8/R3K2R w KQ - 0 1");
        yes(g.findLegal(Squares.parse("e1"), Squares.parse("g1"), null).isEmpty(), "O-O through check");
        yes(g.findLegal(Squares.parse("e1"), Squares.parse("c1"), null).isPresent(), "O-O-O allowed");
        // Rights are lost once the rook moves.
        Game h = new Game("4k3/8/8/8/8/8/8/R3K2R w KQ - 0 1");
        moves(h, "h1h2", "e8e7", "h2h1", "e7e8");
        yes(h.findLegal(Squares.parse("e1"), Squares.parse("g1"), null).isEmpty(), "rights lost after rook moved");
    }

    private static void enPassant() {
        Game g = new Game();
        moves(g, "e2e4", "a7a6", "e4e5", "d7d5");
        eq(Squares.parse("d6"), g.position().enPassantSquare(), "ep square");
        MoveRecord r = g.play(Squares.parse("e5"), Squares.parse("d6"), null);
        eq("exd6", r.san(), "san");
        yes(r.enPassant(), "flagged en passant");
        eq(PieceType.PAWN, r.captured().type(), "captured pawn");
        yes(g.position().pieceAt(Squares.parse("d5")) == null, "captured pawn removed");
        // The right to capture expires after one move.
        Game h = new Game();
        moves(h, "e2e4", "a7a6", "e4e5", "d7d5", "h2h3", "h7h6");
        yes(h.findLegal(Squares.parse("e5"), Squares.parse("d6"), null).isEmpty(), "ep expired");
    }

    private static void promotion() {
        Game g = new Game("8/P7/8/8/8/8/8/k6K w - - 0 1");
        eq(7, g.legalMoves().size(), "4 promotions + 3 king moves");
        yes(g.needsPromotion(Squares.parse("a7"), Squares.parse("a8")), "needs promotion");
        try {
            g.play(Squares.parse("a7"), Squares.parse("a8"), null);
            throw new AssertionError("promotion without piece accepted");
        } catch (IllegalMoveException expected) {
            // good
        }
        MoveRecord r = g.play(Squares.parse("a7"), Squares.parse("a8"), PieceType.KNIGHT);
        eq("a8=N", r.san(), "underpromotion san");
        eq('N', g.position().pieceAt(Squares.parse("a8")).fenChar(), "knight on a8");
    }

    private static void sanDisambiguation() {
        Game g = new Game("4k3/8/8/8/8/8/4K3/R6R w - - 0 1");
        eq("Rad1", com.yourname.chess.engine.San.of(g.position(), mv("a1d1")), "file disambiguation");
        eq("Rhd1", com.yourname.chess.engine.San.of(g.position(), mv("h1d1")), "file disambiguation 2");
        Game h = new Game("4k3/8/8/8/R7/8/8/R3K3 w - - 0 1");
        eq("R1a3", com.yourname.chess.engine.San.of(h.position(), mv("a1a3")), "rank disambiguation");
    }

    private static void threefold() {
        Game g = new Game();
        moves(g, "g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1");
        eq(Game.Status.ONGOING, g.status(), "not yet");
        moves(g, "f6g8");
        eq(Game.Status.DRAW_THREEFOLD, g.status(), "third occurrence");
    }

    private static void fiftyMove() {
        Game g = new Game("8/8/8/4k3/8/8/4K3/R7 w - - 99 80");
        eq(Game.Status.ONGOING, g.status(), "still ongoing at 99");
        moves(g, "a1a2");
        eq(Game.Status.DRAW_FIFTY_MOVE, g.status(), "100 half-moves");
    }

    private static void insufficient() {
        eq(Game.Status.DRAW_INSUFFICIENT_MATERIAL, new Game("8/8/8/4k3/8/8/4K3/7B w - - 0 1").status(), "K+B v K");
        eq(Game.Status.DRAW_INSUFFICIENT_MATERIAL, new Game("8/8/8/4k3/8/8/4K3/7N w - - 0 1").status(), "K+N v K");
        eq(Game.Status.ONGOING, new Game("8/8/8/4k3/8/8/4K3/7R w - - 0 1").status(), "K+R v K can mate");
        eq(Game.Status.ONGOING, new Game("8/8/8/4k3/8/8/4K3/6NN w - - 0 1").status(), "K+NN v K is not a dead position");
    }

    private static void replay() {
        Game g = new Game();
        moves(g, "e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "g8f6");
        Game copy = Game.replay(g.startFen(), g.historyUci());
        eq(g.position().toFen(), copy.position().toFen(), "same position after replay");
    }

    // ------------------------------------------------------------ team turns

    private static List<UUID> players(int n) {
        List<UUID> l = new ArrayList<>();
        for (int i = 0; i < n; i++) l.add(UUID.randomUUID());
        return l;
    }

    private static ChessMatch match(int white, int black, List<UUID> w, List<UUID> b) {
        ChessMatch m = new ChessMatch(UUID.randomUUID());
        for (int i = 0; i < white; i++) {
            UUID u = UUID.randomUUID();
            w.add(u);
            m.addPlayer(u, Color.WHITE);
        }
        for (int i = 0; i < black; i++) {
            UUID u = UUID.randomUUID();
            b.add(u);
            m.addPlayer(u, Color.BLACK);
        }
        m.start();
        return m;
    }

    private static void expectOrder(ChessMatch m, UUID... expected) {
        List<ChessMatch.Turn> got = m.upcomingTurns(expected.length);
        for (int i = 0; i < expected.length; i++) {
            eq(expected[i], got.get(i).player(), "turn " + (i + 1));
        }
    }

    private static void turnOrder2v2() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(2, 2, w, b);
        UUID john = w.get(0), jack = w.get(1), tim = b.get(0), tom = b.get(1);
        expectOrder(m, john, tim, jack, tom, john, tim, jack, tom);

        // And the same when really played: John, Tim, Jack, Tom.
        m.playUci(john, "e2e4");
        m.playUci(tim, "e7e5");
        m.playUci(jack, "g1f3");
        m.playUci(tom, "b8c6");
        eq(john, m.currentTurn().orElseThrow().player(), "back to John");
    }

    private static void turnOrder1v3() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(1, 3, w, b);
        UUID john = w.get(0);
        expectOrder(m, john, b.get(0), john, b.get(1), john, b.get(2), john, b.get(0));
        // The lone player legitimately moves every other turn; colours never repeat.
        List<ChessMatch.Turn> t = m.upcomingTurns(12);
        for (int i = 1; i < t.size(); i++) yes(t.get(i).color() != t.get(i - 1).color(), "colours alternate");
    }

    private static void turnOrder3v2() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(3, 2, w, b);
        expectOrder(m, w.get(0), b.get(0), w.get(1), b.get(1), w.get(2), b.get(0), w.get(0), b.get(1), w.get(1));
    }

    private static void rejectedMoves() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(2, 2, w, b);
        try {
            m.playUci(b.get(0), "e7e5");
            throw new AssertionError("black moved on white's turn");
        } catch (TurnException expected) {
            // good
        }
        try {
            m.playUci(w.get(1), "e2e4");
            throw new AssertionError("wrong teammate moved");
        } catch (TurnException expected) {
            // good
        }
        try {
            m.playUci(w.get(0), "e2e5");
            throw new AssertionError("illegal move accepted");
        } catch (IllegalMoveException expected) {
            // good
        }
        try {
            m.playUci(UUID.randomUUID(), "e2e4");
            throw new AssertionError("outsider moved");
        } catch (TurnException expected) {
            // good
        }
        eq(w.get(0), m.currentTurn().orElseThrow().player(), "still John's turn");
        eq(0, m.game().history().size(), "nothing recorded");
    }

    private static void removePlayer() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(3, 2, w, b);
        m.playUci(w.get(0), "e2e4");
        m.playUci(b.get(0), "e7e5");
        // White's next is w1. Remove w0 (already moved): w1 must still be next.
        m.removePlayer(w.get(0));
        eq(w.get(1), m.currentTurn().orElseThrow().player(), "w1 still next");
        expectOrder(m, w.get(1), b.get(1), w.get(2), b.get(0), w.get(1));
        // Remove the player who is next: the following teammate takes the slot.
        m.removePlayer(w.get(1));
        eq(w.get(2), m.currentTurn().orElseThrow().player(), "w2 slides into the slot");
    }

    private static void teamEmptied() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(1, 1, w, b);
        yes(m.removePlayer(b.get(0)), "removal reports forfeit");
        eq(ChessMatch.Phase.FINISHED, m.phase(), "phase");
        eq(Color.WHITE, m.game().winner(), "white wins by forfeit");
    }

    private static void resignAndDraw() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(2, 2, w, b);
        m.offerDraw(w.get(1));
        try {
            m.acceptDraw(w.get(0));
            throw new AssertionError("own team accepted own offer");
        } catch (TurnException expected) {
            // good
        }
        m.playUci(w.get(0), "e2e4");
        yes(m.drawOfferedBy() == null, "offer cleared by a move");
        m.offerDraw(b.get(1));
        m.acceptDraw(w.get(1));
        eq(Game.Status.DRAW_AGREED, m.game().status(), "agreed");

        ChessMatch r = match(2, 2, new ArrayList<>(), new ArrayList<>());
        UUID resigner = r.team(Color.BLACK).get(1);
        r.resign(resigner);
        eq(Color.WHITE, r.game().winner(), "white wins on black resignation");
    }

    private static void largeTeams() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(50, 7, w, b);
        List<ChessMatch.Turn> t = m.upcomingTurns(100);
        eq(w.get(49), t.get(98).player(), "white's 50th player moves on ply 99");
        eq(100, t.size(), "turn count");
    }

    // ------------------------------------------------------------ restore and bots

    private static void matchRestore() {
        List<UUID> w = new ArrayList<>(), b = new ArrayList<>();
        ChessMatch m = match(2, 3, w, b);
        m.playUci(w.get(0), "e2e4");
        m.playUci(b.get(0), "e7e5");
        m.playUci(w.get(1), "g1f3");
        // Save
        List<String> moves = m.game().historyUci();
        int wc = m.cursor(Color.WHITE), bc = m.cursor(Color.BLACK);
        // Restore into a fresh match
        ChessMatch r = new ChessMatch(m.id());
        for (UUID u : w) r.addPlayer(u, Color.WHITE);
        for (UUID u : b) r.addPlayer(u, Color.BLACK);
        r.restoreState(ChessMatch.Phase.ACTIVE, false, wc, bc, Game.replay(m.game().startFen(), moves), null);
        eq(m.currentTurn().orElseThrow(), r.currentTurn().orElseThrow(), "same player to move");
        expectOrder(r, b.get(1), w.get(0), b.get(2), w.get(1), b.get(0));
        r.playUci(b.get(1), "b8c6");
        eq(w.get(0), r.currentTurn().orElseThrow().player(), "rotation continues");
    }

    private static void resultRestore() {
        Game g = new Game();
        moves(g, "e2e4", "e7e5");
        Game copy = Game.replay(g.startFen(), g.historyUci());
        copy.restoreResult(Game.Status.RESIGNED, Color.WHITE);
        eq(Game.Status.RESIGNED, copy.status(), "status");
        eq(Color.WHITE, copy.winner(), "winner");
        // A result that follows from the moves must not be overwritten.
        Game mate = new Game();
        moves(mate, "f2f3", "e7e5", "g2g4", "d8h4");
        mate.restoreResult(Game.Status.RESIGNED, Color.WHITE);
        eq(Game.Status.CHECKMATE, mate.status(), "checkmate kept");
    }

    private static void botLegal() {
        String[] fens = {Position.START_FEN,
                "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
                "8/2p5/3p4/KP5r/1R3p1k/8/4P1P1/8 w - - 0 1",
                "r3k2r/Pppp1ppp/1b3nbN/nP6/BBP1P3/q4N2/Pp1P2PP/R2Q1RK1 w kq - 0 1"};
        for (int elo : new int[]{400, 800, 1200, 1600}) {
            for (String fen : fens) {
                Position p = Position.fromFen(fen);
                ChessBot bot = new ChessBot(BotLevel.forElo(elo), new Random(elo), 0.1);
                Move m = bot.chooseMove(p);
                yes(p.legalMoves().contains(m), "elo " + elo + " returned an illegal move " + m + " in " + fen);
            }
        }
        yes(new ChessBot(BotLevel.forElo(1200), new Random(1)).chooseMove(Position.fromFen("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1")) == null,
                "no move when stalemated");
    }

    private static void botMateInOne() {
        // White to move; Qa1... use a simple back-rank mate: Ra8#
        Position p = Position.fromFen("6k1/5ppp/8/8/8/8/8/R3K3 w - - 0 1");
        for (int elo : new int[]{400, 800, 1200, 1600, 2000, 2400}) {
            int found = 0;
            for (int seed = 0; seed < 5; seed++) {
                ChessBot bot = new ChessBot(BotLevel.forElo(elo), new Random(seed), 0.2);
                Move m = bot.chooseMove(p);
                if (p.play(m).isCheckmate()) found++;
            }
            yes(found == 5, "elo " + elo + " missed mate in one (" + found + "/5)");
        }
    }

    private static void botNoHang() {
        // White queen on d1 attacked by the black bishop on g4 only if she stays; black just played ...Bg4.
        // Any strong level must not leave the queen to be taken for nothing, so it should never play a move
        // after which black wins the queen for a bishop at worst. Test: free queen capture is taken.
        Position p = Position.fromFen("4k3/8/8/3q4/8/8/8/3QK3 w - - 0 1"); // Qxd5 wins the queen outright
        for (int elo : new int[]{1200, 1600, 2000}) {
            for (int seed = 0; seed < 3; seed++) {
                ChessBot bot = new ChessBot(BotLevel.forElo(elo), new Random(seed), 0.2);
                Move m = bot.chooseMove(p);
                eq("d1d5", m.toUci(), "elo " + elo + " should take the free queen");
            }
        }
    }

    private static void botLevels() {
        int lastDepth = 0;
        double lastNoise = Double.MAX_VALUE;
        for (int elo = 400; elo <= 2800; elo += 100) {
            BotLevel l = BotLevel.forElo(elo);
            yes(l.depth() >= lastDepth, "depth must not fall as elo rises at " + elo);
            yes(l.noiseCp() <= lastNoise, "noise must not rise as elo rises at " + elo);
            lastDepth = l.depth();
            lastNoise = l.noiseCp();
        }
        eq(400, BotLevel.forElo(0).elo(), "clamped low");
        eq(2800, BotLevel.forElo(9999).elo(), "clamped high");
    }

    // ------------------------------------------------------------ board geometry

    private static void geometryTiles() {
        for (int size : new int[]{7, 9}) {
            for (int border : new int[]{0, 6}) {
                int m = Geometry.footprint(size, border);
                for (int q = 0; q < 4; q++) {
                    int[] hits = new int[64];
                    int outside = 0;
                    for (int x = 0; x < m; x++) {
                        for (int z = 0; z < m; z++) {
                            int sq = Geometry.squareAt(q, size, border, x, z);
                            if (sq < 0) outside++;
                            else hits[sq]++;
                        }
                    }
                    for (int sq = 0; sq < 64; sq++) eq(size * size, hits[sq], "blocks in square " + sq + " (q" + q + ")");
                    eq(m * m - 64 * size * size, outside, "border blocks (q" + q + ")");
                    // squareMin is the true corner of its square.
                    for (int sq = 0; sq < 64; sq++) {
                        int[] mn = Geometry.squareMin(q, size, border, sq);
                        eq(sq, Geometry.squareAt(q, size, border, mn[0], mn[1]), "min corner of " + sq);
                        eq(sq, Geometry.squareAt(q, size, border, mn[0] + size - 1, mn[1] + size - 1), "far corner of " + sq);
                        yes(mn[0] == 0 || Geometry.squareAt(q, size, border, mn[0] - 1, mn[1]) != sq, "square starts at min x");
                    }
                }
            }
        }
        eq(-1, Geometry.squareAt(0, 9, 6, -1, 10), "outside");
        eq(-1, Geometry.squareAt(0, 9, 6, 200, 10), "outside far");
    }

    private static void geometryOrientation() {
        int size = 9, border = 6, m = Geometry.footprint(size, border);
        int a1 = 0, h1 = 7, a8 = 56;
        // quarter 0: white (rank 1) on the south edge (large z); a-file on the west (small x).
        int[] p = Geometry.squareMin(0, size, border, a1);
        yes(p[0] < m / 2 && p[1] > m / 2, "q0 a1 is south-west");
        p = Geometry.squareMin(0, size, border, h1);
        yes(p[0] > m / 2 && p[1] > m / 2, "q0 h1 is south-east");
        // quarter 1 (board faces east): white on the west edge, a-file to the north.
        p = Geometry.squareMin(1, size, border, a1);
        yes(p[0] < m / 2 && p[1] < m / 2, "q1 a1 is north-west");
        p = Geometry.squareMin(1, size, border, h1);
        yes(p[0] < m / 2 && p[1] > m / 2, "q1 h1 is south-west");
        // quarter 2 (faces south): white on the north edge.
        p = Geometry.squareMin(2, size, border, a1);
        yes(p[0] > m / 2 && p[1] < m / 2, "q2 a1 is north-east");
        // quarter 3 (faces west): white on the east edge.
        p = Geometry.squareMin(3, size, border, a1);
        yes(p[0] > m / 2 && p[1] > m / 2, "q3 a1 is south-east");
        p = Geometry.squareMin(3, size, border, a8);
        yes(p[0] < m / 2 && p[1] > m / 2, "q3 a8 is south-west (far end of the a-file)");
    }

    private static void overlayPrivacy() {
        Game g = new Game();
        // Nothing played, nothing selected: no marks at all.
        eq(0, Overlay.plan(g, null).size(), "empty plan");
        // Selecting e2 shows e2 plus e3 and e4, and only for whoever passes the selection in.
        var sel = Overlay.plan(g, Squares.parse("e2"));
        eq(Overlay.Mark.SELECTED, sel.get(Squares.parse("e2")), "selected");
        eq(Overlay.Mark.MOVE, sel.get(Squares.parse("e3")), "e3");
        eq(Overlay.Mark.MOVE, sel.get(Squares.parse("e4")), "e4");
        eq(3, sel.size(), "marks for e2");
        g.play(Squares.parse("e2"), Squares.parse("e4"), null);
        // After the move everyone (selection null) sees from and to, and nothing else.
        var pub = Overlay.plan(g, null);
        eq(Overlay.Mark.LAST_FROM, pub.get(Squares.parse("e2")), "from");
        eq(Overlay.Mark.LAST_TO, pub.get(Squares.parse("e4")), "to");
        eq(2, pub.size(), "public marks");
    }

    private static void overlayCaptureCheck() {
        Game g = new Game();
        for (String m : new String[]{"e2e4", "d7d5"}) {
            Move mv = Move.fromUci(m);
            g.play(mv.from(), mv.to(), mv.promotion());
        }
        var sel = Overlay.plan(g, Squares.parse("e4"));
        eq(Overlay.Mark.CAPTURE, sel.get(Squares.parse("d5")), "exd5 is a capture");
        eq(Overlay.Mark.MOVE, sel.get(Squares.parse("e5")), "e5 is a plain move");
        // Fool's mate position: the white king is in check and marked.
        Game f = new Game();
        for (String m : new String[]{"f2f3", "e7e5", "g2g4", "d8h4"}) {
            Move mv = Move.fromUci(m);
            f.play(mv.from(), mv.to(), mv.promotion());
        }
        eq(Overlay.Mark.CHECK, Overlay.plan(f, null).get(Squares.parse("e1")), "king in check");
        // Selection is ignored once the game is over.
        yes(!Overlay.plan(f, Squares.parse("e1")).containsKey(Squares.parse("d1")), "no selection marks after mate");
    }

    private static void labelsFit() {
        int size = 9, border = Labels.MIN_BORDER, m = Geometry.footprint(size, border);
        for (boolean black : new boolean[]{false, true}) {
            List<Labels.Spot> spots = Labels.spots(size, border, black);
            eq(16, spots.size(), "8 letters + 8 numbers");
            for (Labels.Spot sp : spots) {
                yes(sp.x() > 0 && sp.z() > 0 && sp.x() < m && sp.z() < m, "label inside footprint " + sp);
                // The whole letter (anchor plus its height towards the top) must sit on the border, not on a square.
                double[] ends = {sp.z() - Labels.LETTER_HEIGHT, sp.z()};
                for (double z : ends) {
                    eq(-1, Geometry.squareAt(0, size, border, (int) Math.floor(sp.x()), (int) Math.floor(z)),
                            "label must not sit on a square: " + sp);
                }
            }
        }
        // White's letters are on the south edge and numbers on the west edge; black's are the opposite edges.
        for (Labels.Spot sp : Labels.spots(size, border, false)) {
            if (Character.isLetter(sp.text().charAt(0))) yes(sp.z() > border + 8 * size, "white letters south");
            else yes(sp.x() < border, "white numbers west (left)");
        }
        for (Labels.Spot sp : Labels.spots(size, border, true)) {
            if (Character.isLetter(sp.text().charAt(0))) yes(sp.z() < border, "black letters north");
            else yes(sp.x() > border + 8 * size, "black numbers east (left)");
        }
        // Each label must sit on ITS OWN file column / rank row, for both viewers (black's view used to be
        // mirrored: "A" appeared over the h-file). The un-rotated frame has files west-to-east and rank 1 south.
        for (boolean black : new boolean[]{false, true}) {
            for (Labels.Spot sp : Labels.spots(size, border, black)) {
                char c = sp.text().charAt(0);
                if (Character.isLetter(c)) {
                    int column = (int) Math.floor((sp.x() - border) / size);
                    eq(c - 'A', column, "letter " + c + " sits on its own file, black=" + black);
                    double inFile = (sp.x() - border) - column * size;
                    yes(Math.abs(inFile - size / 2.0) < 1e-9, "letter " + c + " centred on its file");
                } else {
                    // anchor z is half a letter nearer the reader than the label's centre
                    double centreZ = black ? sp.z() + Labels.LETTER_HEIGHT / 2.0 : sp.z() - Labels.LETTER_HEIGHT / 2.0;
                    int row = (int) Math.floor((centreZ - border) / size);
                    eq(c - '1', 7 - row, "number " + c + " sits on its own rank, black=" + black);
                    double inRow = (centreZ - border) - row * size;
                    yes(Math.abs(inRow - size / 2.0) < 1e-9, "number " + c + " centred on its rank");
                }
            }
        }
        // Black sits on the north edge looking south, so black's left is the east side (largest x):
        // the letter furthest to the left must be H for black and A for white.
        {
            Labels.Spot leftW = null, leftB = null;
            for (Labels.Spot sp : Labels.spots(size, border, false)) {
                if (Character.isLetter(sp.text().charAt(0)) && (leftW == null || sp.x() < leftW.x())) leftW = sp;
            }
            for (Labels.Spot sp : Labels.spots(size, border, true)) {
                if (Character.isLetter(sp.text().charAt(0)) && (leftB == null || sp.x() > leftB.x())) leftB = sp;
            }
            eq("A", leftW.text(), "white sees A on the left");
            eq("H", leftB.text(), "black sees H on the left");
        }
        eq(0, Labels.spots(size, 2, false).size(), "no labels when the border is too thin");
        // Continuous rotation agrees with the block rotation for block centres.
        for (int q = 0; q < 4; q++) {
            int[] b = Geometry.rotate(q, m, 5, 17);
            double[] c = Labels.rotate(q, m, 5.5, 17.5);
            yes(Math.abs(c[0] - (b[0] + 0.5)) < 1e-9 && Math.abs(c[1] - (b[1] + 0.5)) < 1e-9, "rotate agrees, quarter " + q);
        }
        eq(0f, Labels.yaw(0, false), "yaw white q0");
        eq(90f, Labels.yaw(1, false), "yaw white q1");
        eq(180f, Labels.yaw(0, true), "yaw black q0");
        eq(0f, Labels.yaw(2, true), "yaw black q2");
    }

    // ------------------------------------------------------------ absence and deadlines

    private static void absenceExpires() {
        UUID a = UUID.randomUUID();
        com.yourname.chess.match.AbsenceTimer t = new com.yourname.chess.match.AbsenceTimer(100);
        var s = t.update(1000, a, true);
        yes(s.paused() && s.counting() && !s.expired(), "paused and counting at first sight");
        eq(100L, s.ticksLeft(), "full grace at start");
        s = t.update(1060, a, true);
        eq(40L, s.ticksLeft(), "40 ticks left");
        yes(!s.expired(), "not expired yet");
        s = t.update(1100, a, true);
        yes(s.expired() && s.waitingFor().equals(a), "expired after the grace period");
    }

    private static void absenceResets() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        com.yourname.chess.match.AbsenceTimer t = new com.yourname.chess.match.AbsenceTimer(100);
        t.update(0, a, true);
        t.update(90, a, true);
        var back = t.update(95, null, true);
        yes(!back.paused() && !back.counting(), "player returned: not paused");
        var again = t.update(200, a, true);
        eq(100L, again.ticksLeft(), "countdown restarts from the full grace period");
        var other = t.update(250, b, true);
        eq(100L, other.ticksLeft(), "a different waiting player gets their own full countdown");
    }

    private static void absenceNobodyOnline() {
        UUID a = UUID.randomUUID();
        com.yourname.chess.match.AbsenceTimer t = new com.yourname.chess.match.AbsenceTimer(100);
        var s = t.update(0, a, false);
        yes(s.paused() && !s.counting() && !s.expired(), "paused but not counting when nobody is online");
        s = t.update(100000, a, false);
        yes(!s.expired(), "never expires while nobody is waiting");
        s = t.update(100001, a, true);
        eq(100L, s.ticksLeft(), "countdown starts only when someone is online to wait");
        s = t.update(100050, a, false);
        yes(!s.counting(), "countdown stops when the last waiting player leaves");
        s = t.update(100060, a, true);
        eq(100L, s.ticksLeft(), "and restarts in full when someone comes back");
    }

    private static void deadlinesRoundTrip() {
        long now = 1_000_000L;
        long at = com.yourname.chess.match.Deadlines.toEpochMillis(now, 1800);
        eq(now + 90_000L, at, "1800 ticks is 90 seconds");
        eq(1800L, com.yourname.chess.match.Deadlines.ticksLeft(now, at, 200), "unchanged when restored at once");
        eq(900L, com.yourname.chess.match.Deadlines.ticksLeft(now + 45_000L, at, 200), "half left after 45 s");
        eq(200L, com.yourname.chess.match.Deadlines.ticksLeft(now + 10_000_000L, at, 200),
                "an expired deadline still gives the minimum warning time");
        eq(now, com.yourname.chess.match.Deadlines.toEpochMillis(now, -5), "negative ticks clamp to now");
    }

    private static void setIds() {
        yes(com.yourname.chess.match.SetIds.valid("chess_1"), "chess_1 is valid");
        yes(com.yourname.chess.match.SetIds.valid("chess_12"), "chess_12 is valid");
        yes(!com.yourname.chess.match.SetIds.valid("chess_0"), "chess_0 is not");
        yes(!com.yourname.chess.match.SetIds.valid("chess_01"), "leading zero is not");
        yes(!com.yourname.chess.match.SetIds.valid("chess_"), "no number is not");
        yes(!com.yourname.chess.match.SetIds.valid("chess_1a"), "letters are not");
        yes(!com.yourname.chess.match.SetIds.valid("../chess_1"), "paths are not");
        yes(!com.yourname.chess.match.SetIds.valid("chess_12345"), "too many digits is not");
        yes(!com.yourname.chess.match.SetIds.valid(null), "null is not");
        eq("chess_1", com.yourname.chess.match.SetIds.DEFAULT, "default set");
        eq("chess_1", com.yourname.chess.match.SetIds.next(java.util.List.of()), "first set is chess_1");
        eq("chess_4", com.yourname.chess.match.SetIds.next(java.util.List.of("chess_1", "chess_3", "junk")), "next is max + 1");
        eq("chess_11", com.yourname.chess.match.SetIds.next(java.util.List.of("chess_10", "chess_2")), "numeric, not alphabetical");
        java.util.List<String> ids = new java.util.ArrayList<>(java.util.List.of("chess_10", "chess_2", "chess_1"));
        ids.sort(com.yourname.chess.match.SetIds.ORDER);
        eq("[chess_1, chess_2, chess_10]", ids.toString(), "sorted by number");
    }

    private static void setWrap() {
        eq("[3D Chess Pieces based on, the board game.]",
                com.yourname.chess.match.SetIds.wrap("3D Chess Pieces based on the board game.", 26).toString(), "wraps at spaces");
        eq("[]", com.yourname.chess.match.SetIds.wrap("   ", 20).toString(), "blank gives no lines");
        eq("[supercalifragilistic]", com.yourname.chess.match.SetIds.wrap("supercalifragilistic", 5).toString(),
                "a long word stays whole");
        eq("[a b]", com.yourname.chess.match.SetIds.wrap("a   b", 20).toString(), "extra spaces collapse");
    }
}
