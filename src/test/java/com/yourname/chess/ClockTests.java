package com.yourname.chess;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Pgn;
import com.yourname.chess.engine.Position;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.Clock;
import com.yourname.chess.match.TimeControl;
import com.yourname.chess.match.TurnException;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/** Plain-Java tests for match timers: {@code java -cp outt:out com.yourname.chess.ClockTests}. */
public final class ClockTests {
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

    private static final UUID W = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();

    private static ChessMatch lobby(TimeControl tc) {
        ChessMatch m = new ChessMatch(UUID.randomUUID());
        m.addPlayer(W, Color.WHITE);
        m.addPlayer(B, Color.BLACK);
        m.setTimeControl(tc);
        return m;
    }

    public static void main(String[] args) {
        run("presets: labels, categories, one place", ClockTests::presets);
        run("parse: presets, custom, junk", ClockTests::parse);
        run("format: minutes, tenths under 20 s, rounds up", ClockTests::format);
        run("clock: counts down only the side on move", ClockTests::countsDown);
        run("clock: increment is added after a move", ClockTests::increment);
        run("clock: flagging", ClockTests::flagging);
        run("clock: pause and resume lose no time", ClockTests::pauseResume);
        run("clock: save and restore keeps time left", ClockTests::saveRestore);
        run("match: unlimited has no clock (existing behaviour)", ClockTests::unlimited);
        run("match: moves press the clock, increment added", ClockTests::matchPress);
        run("match: running out of time loses", ClockTests::matchTimeout);
        run("match: flagged side cannot move afterwards", ClockTests::moveAfterFlag);
        run("match: time out against a lone king is a draw", ClockTests::timeoutDraw);
        run("match: pause stops the clock until resumed", ClockTests::matchPause);
        run("match: clock stops when the game ends", ClockTests::stopsAtEnd);
        run("match: time control only changes in the lobby; reset keeps it", ClockTests::lobbyOnly);
        run("match: restore after restart keeps times, clock stopped until synced", ClockTests::matchRestore);
        run("match: teams share one clock per side", ClockTests::teamsShareClock);
        run("cannotCheckmate: lone minor pieces and bishops", ClockTests::cannotCheckmate);
        run("pgn: TimeControl and Termination tags", ClockTests::pgnTags);
        run("history: time control text, old games have none", ClockTests::historyText);
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ time control

    private static void presets() {
        eq("[1+0, 3+0, 3+2, 5+0, 5+3, 10+0, 10+5, Unlimited]",
                TimeControl.PRESETS.stream().map(TimeControl::label).toList().toString(), "preset list");
        yes(TimeControl.PRESETS.get(7).isUnlimited(), "unlimited last");
        eq("Bullet", TimeControl.of(1, 0).category(), "1+0");
        eq("Blitz", TimeControl.of(3, 2).category(), "3+2");
        eq("Blitz", TimeControl.of(5, 3).category(), "5+3");
        eq("Rapid", TimeControl.of(10, 5).category(), "10+5");
        eq("300+3", TimeControl.of(5, 3).pgnTag(), "pgn tag");
        eq("-", TimeControl.UNLIMITED.pgnTag(), "pgn tag unlimited");
    }

    private static void parse() {
        eq(TimeControl.of(5, 3), TimeControl.parse("5+3").orElseThrow(), "5+3");
        eq(TimeControl.of(10, 0), TimeControl.parse(" 10 ").orElseThrow(), "10 alone");
        eq(TimeControl.UNLIMITED, TimeControl.parse("Unlimited").orElseThrow(), "unlimited");
        eq(TimeControl.of(7, 4), TimeControl.parse("7+4").orElseThrow(), "custom");
        for (String bad : new String[]{"", "0+5", "5+", "+3", "a+b", "5+3+1", "999+0", "5+90", "-5+1", "5-3"}) {
            yes(TimeControl.parse(bad).isEmpty(), "rejects '" + bad + "'");
        }
        yes(TimeControl.parse(null).isEmpty(), "null");
    }

    private static void format() {
        eq("5:00", TimeControl.format(300_000), "five minutes");
        eq("4:32", TimeControl.format(272_000), "4:32");
        eq("4:32", TimeControl.format(271_001), "rounds up");
        eq("0:20", TimeControl.format(20_000), "20 s is still plain");
        eq("0:19.9", TimeControl.format(19_900), "under 20 s shows tenths");
        eq("0:07.3", TimeControl.format(7_300), "seven point three");
        eq("0:00.1", TimeControl.format(1), "never shows 0 while time remains");
        eq("0:00.0", TimeControl.format(0), "zero");
        eq("0:00.0", TimeControl.format(-50), "negative");
        eq("1:05:00", TimeControl.format(3_900_000), "hours");
    }

    // ------------------------------------------------------------------ clock

    private static void countsDown() {
        Clock c = new Clock(TimeControl.of(5, 0));
        c.start(Color.WHITE, 1000);
        eq(300_000L, c.remaining(Color.WHITE, 1000), "start");
        eq(290_000L, c.remaining(Color.WHITE, 11_000), "white ticks");
        eq(300_000L, c.remaining(Color.BLACK, 11_000), "black untouched");
        c.press(11_000);
        eq(Color.BLACK, c.toMove(), "black to move");
        eq(290_000L, c.remaining(Color.WHITE, 99_000), "white frozen");
        eq(295_000L, c.remaining(Color.BLACK, 16_000), "black ticks (started at 11 s)");
    }

    private static void increment() {
        Clock c = new Clock(TimeControl.of(3, 2));
        c.start(Color.WHITE, 0);
        c.press(10_000); // white used 10 s, gets 2 s back
        eq(172_000L, c.remaining(Color.WHITE, 10_000), "white 3:00 - 10 + 2");
        c.press(15_000);
        eq(177_000L, c.remaining(Color.BLACK, 15_000), "black 3:00 - 5 + 2");
    }

    private static void flagging() {
        Clock c = new Clock(TimeControl.of(1, 0));
        c.start(Color.WHITE, 0);
        eq(null, c.flagged(59_999), "not yet");
        eq(Color.WHITE, c.flagged(60_000), "exactly zero is flagged");
        eq(0L, c.remaining(Color.WHITE, 500_000), "never negative");
        eq(0L, c.msUntilFlag(70_000), "none left");
        Clock black = new Clock(TimeControl.of(1, 0));
        black.start(Color.WHITE, 0);
        black.press(1000);
        eq(Color.BLACK, black.flagged(61_000), "only the side on move can flag");
        eq(null, black.flagged(60_999), "black still has a moment");
    }

    private static void pauseResume() {
        Clock c = new Clock(TimeControl.of(5, 0));
        c.start(Color.WHITE, 0);
        c.pause(20_000);
        eq(280_000L, c.remaining(Color.WHITE, 20_000), "20 s taken off");
        eq(280_000L, c.remaining(Color.WHITE, 900_000), "stopped clock does not move");
        eq(null, c.flagged(9_000_000), "a stopped clock cannot flag");
        eq(-1L, c.msUntilFlag(900_000), "no deadline while stopped");
        c.pause(950_000); // repeating is harmless
        eq(280_000L, c.remaining(Color.WHITE, 950_000), "pause twice");
        c.resume(1_000_000);
        c.resume(1_010_000); // repeating is harmless: must not restart the period
        eq(270_000L, c.remaining(Color.WHITE, 1_010_000), "resume twice keeps the first start");
    }

    private static void saveRestore() {
        Clock c = new Clock(TimeControl.of(5, 3));
        c.start(Color.WHITE, 0);
        c.press(30_000);
        c.pause(40_000);
        long w = c.remaining(Color.WHITE, 40_000), b = c.remaining(Color.BLACK, 40_000);
        eq(273_000L, w, "white 5:00 - 30 + 3");
        eq(290_000L, b, "black 5:00 - 10");
        Clock back = Clock.restore(TimeControl.of(5, 3), w, b, c.toMove());
        yes(!back.isRunning(), "restored clock is stopped");
        eq(Color.BLACK, back.toMove(), "same side to move");
        eq(290_000L, back.remaining(Color.BLACK, 99_999_999), "no time lost while the server was down");
        back.resume(5_000);
        eq(280_000L, back.remaining(Color.BLACK, 15_000), "and it runs again");
    }

    // ------------------------------------------------------------------ match

    private static void unlimited() {
        ChessMatch m = lobby(TimeControl.UNLIMITED);
        m.start(0);
        eq(null, m.clock(), "no clock");
        eq(-1L, m.remainingMs(Color.WHITE, 0), "no remaining time");
        m.play(W, 12, 28, null, 5_000_000);
        yes(m.checkTimeout(Long.MAX_VALUE / 2).isEmpty(), "never times out");
    }

    private static void matchPress() {
        ChessMatch m = lobby(TimeControl.of(3, 2));
        m.start(1_000);
        eq(180_000L, m.remainingMs(Color.WHITE, 1_000), "start");
        m.play(W, 12, 28, null, 6_000); // e2e4 after 5 s
        eq(177_000L, m.remainingMs(Color.WHITE, 6_000), "180 - 5 + 2");
        eq(180_000L, m.remainingMs(Color.BLACK, 6_000), "black just started");
        m.play(B, 52, 36, null, 9_000); // e7e5 after 3 s
        eq(179_000L, m.remainingMs(Color.BLACK, 9_000), "180 - 3 + 2");
        eq(Color.WHITE, m.clock().toMove(), "white again");
    }

    private static void matchTimeout() {
        ChessMatch m = lobby(TimeControl.of(1, 0));
        m.start(0);
        m.play(W, 12, 28, null, 10_000);
        yes(m.checkTimeout(69_999).isEmpty(), "black has 50 s from 10 s on");
        eq(Color.BLACK, m.checkTimeout(70_000).orElseThrow(), "black flagged");
        eq(ChessMatch.Phase.FINISHED, m.phase(), "finished");
        eq(Game.Status.TIMEOUT, m.game().status(), "status");
        eq(Color.WHITE, m.game().winner(), "white wins on time");
        eq("1-0", Pgn.result(m.game()), "result tag");
        yes(m.checkTimeout(80_000).isEmpty(), "only ends once");
    }

    private static void moveAfterFlag() {
        ChessMatch m = lobby(TimeControl.of(1, 0));
        m.start(0);
        try {
            m.play(W, 12, 28, null, 61_000);
            throw new AssertionError("expected the move to be refused");
        } catch (TurnException expected) {
            yes(expected.getMessage().contains("time"), "message mentions time");
        }
        eq(0, m.game().history().size(), "the move was not played");
        eq(Color.WHITE, m.checkTimeout(61_000).orElseThrow(), "white is the one who flagged");
    }

    private static void timeoutDraw() {
        // White: king + pawn. Black: lone king. White flags while Black could never mate: draw.
        ChessMatch m = lobby(TimeControl.of(1, 0));
        m.start(0);
        // replace the game with a custom position through restoreState (as loading a save does)
        Game g = new Game("8/8/8/4k3/8/8/4P3/4K3 w - - 0 1");
        m.restoreState(ChessMatch.Phase.ACTIVE, false, 0, 0, g, null);
        m.restoreClock(60_000, 60_000);
        m.syncClock(0);
        eq(Color.WHITE, m.checkTimeout(60_000).orElseThrow(), "white flags");
        eq(Game.Status.DRAW_TIMEOUT_INSUFFICIENT, m.game().status(), "draw");
        eq(null, m.game().winner(), "no winner");
        eq("1/2-1/2", Pgn.result(m.game()), "draw tag");
    }

    private static void matchPause() {
        ChessMatch m = lobby(TimeControl.of(5, 0));
        m.start(0);
        m.setPaused(true);
        m.syncClock(10_000);
        eq(290_000L, m.remainingMs(Color.WHITE, 500_000), "frozen while paused");
        yes(m.checkTimeout(9_000_000).isEmpty(), "a paused match cannot time out");
        m.setPaused(false);
        m.syncClock(600_000);
        eq(280_000L, m.remainingMs(Color.WHITE, 610_000), "10 s used before the pause, 10 s after");
    }

    private static void stopsAtEnd() {
        ChessMatch m = lobby(TimeControl.of(5, 0));
        m.start(0);
        m.resign(B);
        m.syncClock(20_000);
        eq(280_000L, m.remainingMs(Color.WHITE, 20_000), "time used until the end");
        eq(280_000L, m.remainingMs(Color.WHITE, 900_000), "frozen afterwards");
        // fool's mate also stops the clock
        ChessMatch f = lobby(TimeControl.of(5, 0));
        f.start(0);
        f.play(W, 13, 21, null, 1_000);  // f2f3
        f.play(B, 52, 36, null, 2_000);  // e7e5
        f.play(W, 14, 30, null, 3_000);  // g2g4
        f.play(B, 59, 31, null, 4_000);  // d8h4#
        eq(Game.Status.CHECKMATE, f.game().status(), "mate");
        long frozen = f.remainingMs(Color.BLACK, 4_000);
        eq(frozen, f.remainingMs(Color.BLACK, 400_000), "clock stopped by the mating move");
    }

    private static void lobbyOnly() {
        ChessMatch m = lobby(TimeControl.of(5, 3));
        m.start(0);
        try {
            m.setTimeControl(TimeControl.of(1, 0));
            throw new AssertionError("expected refusal");
        } catch (TurnException expected) { /* fine */ }
        eq(TimeControl.of(5, 3), m.timeControl(), "unchanged");
        m.reset();
        eq(null, m.clock(), "reset drops the clock");
        eq(TimeControl.of(5, 3), m.timeControl(), "reset keeps the time control");
        m.start(100);
        eq(300_000L, m.remainingMs(Color.WHITE, 100), "fresh clock");
    }

    private static void matchRestore() {
        ChessMatch m = lobby(TimeControl.of(5, 0));
        m.start(0);
        m.play(W, 12, 28, null, 12_000);
        long w = m.remainingMs(Color.WHITE, 12_000), b = m.remainingMs(Color.BLACK, 20_000);
        ChessMatch back = lobby(TimeControl.of(5, 0));
        back.restoreState(ChessMatch.Phase.ACTIVE, false, 1, 0, Game.replay(m.game().startFen(), m.game().historyUci()), null);
        back.restoreClock(w, b);
        yes(!back.clock().isRunning(), "stopped after loading");
        eq(b, back.remainingMs(Color.BLACK, 9_999_999), "no time lost across the restart");
        back.syncClock(50_000);
        yes(back.clock().isRunning(), "sync starts it");
        eq(Color.BLACK, back.clock().toMove(), "black to move");
        eq(b - 5_000, back.remainingMs(Color.BLACK, 55_000), "and runs on");
        // an unlimited match ignores saved clock values
        ChessMatch free = lobby(TimeControl.UNLIMITED);
        free.restoreState(ChessMatch.Phase.ACTIVE, false, 0, 0, new Game(), null);
        free.restoreClock(1000, 1000);
        eq(null, free.clock(), "no clock");
    }

    private static void teamsShareClock() {
        UUID w2 = UUID.randomUUID(), b2 = UUID.randomUUID();
        ChessMatch m = new ChessMatch(UUID.randomUUID());
        m.addPlayer(W, Color.WHITE);
        m.addPlayer(w2, Color.WHITE);
        m.addPlayer(B, Color.BLACK);
        m.addPlayer(b2, Color.BLACK);
        m.setTimeControl(TimeControl.of(3, 0));
        m.start(0);
        m.play(W, 12, 28, null, 10_000);
        m.play(B, 52, 36, null, 15_000);
        m.play(w2, 6, 21, null, 25_000); // the second white player; white's time is shared
        eq(180_000L - 10_000 - 10_000, m.remainingMs(Color.WHITE, 25_000), "white used 20 s over two moves");
        eq(180_000L - 5_000, m.remainingMs(Color.BLACK, 25_000), "black used 5 s");
    }

    // ------------------------------------------------------------------ rules and PGN

    private static void cannotCheckmate() {
        yes(Position.fromFen("8/8/8/4k3/8/8/8/4K3 w - - 0 1").cannotCheckmate(Color.WHITE), "lone king");
        yes(Position.fromFen("8/8/8/4k3/8/8/8/3NK3 w - - 0 1").cannotCheckmate(Color.WHITE), "king and knight vs king");
        yes(Position.fromFen("8/8/8/4k3/8/8/8/3BK3 w - - 0 1").cannotCheckmate(Color.WHITE), "king and bishop vs king");
        yes(!Position.fromFen("8/8/8/4k3/8/8/4P3/4K3 w - - 0 1").cannotCheckmate(Color.WHITE), "a pawn can promote");
        yes(!Position.fromFen("8/8/8/4k3/8/8/8/3RK3 w - - 0 1").cannotCheckmate(Color.WHITE), "a rook can mate");
        yes(!Position.fromFen("7k/8/8/8/8/8/8/2NNK3 w - - 0 1").cannotCheckmate(Color.WHITE), "two knights: not ruled out");
        yes(!Position.fromFen("7k/8/8/8/8/8/8/2BBK3 w - - 0 1").cannotCheckmate(Color.WHITE),
                "bishops of both colours can mate");
        yes(Position.fromFen("7k/8/8/8/8/8/8/1B2KB2 w - - 0 1").cannotCheckmate(Color.WHITE),
                "two bishops on the same colour cannot mate");
        yes(!Position.fromFen("7k/7p/8/8/8/8/8/1B2KB2 w - - 0 1").cannotCheckmate(Color.WHITE),
                "same-colour bishops against a pawn: not ruled out");
        yes(!Position.fromFen("7k/7r/8/8/8/8/8/3NK3 w - - 0 1").cannotCheckmate(Color.WHITE),
                "a knight can help mate a king blocked by its own rook");
    }

    private static void pgnTags() {
        ChessMatch m = lobby(TimeControl.of(5, 3));
        m.start(0);
        m.play(W, 12, 28, null, 1_000);
        m.checkTimeout(1_000 + 300_000);
        String pgn = Pgn.of(m.game(), "Alice", "Bob", "Test", "Minecraft", LocalDate.of(2026, 12, 15), "300+3");
        yes(pgn.contains("[TimeControl \"300+3\"]"), "time control tag: " + pgn);
        yes(pgn.contains("[Termination \"time forfeit\"]"), "termination tag: " + pgn);
        yes(pgn.contains("[Result \"1-0\"]"), "white won");
        String plain = Pgn.of(new Game(), "A", "B", "T", "M", LocalDate.of(2026, 12, 15));
        yes(!plain.contains("TimeControl") && !plain.contains("Termination"), "old output unchanged: " + plain);
    }

    private static void historyText() {
        com.yourname.chess.match.GameRecord r = new com.yourname.chess.match.GameRecord();
        eq("Unlimited", r.timeControlText(), "older saved games have no time control");
        r.timeControl = "300+3";
        eq("5+3 (Blitz)", r.timeControlText(), "saved as seconds, shown as players say it");
        r.timeControl = "-";
        eq("Unlimited", r.timeControlText(), "dash means no clock");
        r.timeControl = "garbage";
        eq("garbage", r.timeControlText(), "damaged value is shown as it is, never crashes");
        r.status = "TIMEOUT";
        r.winner = "WHITE";
        r.white.add(new com.yourname.chess.match.GameRecord.Player("Alice", "u1", 0));
        r.black.add(new com.yourname.chess.match.GameRecord.Player("Bob", "u2", 0));
        eq("Time ran out. White (Alice) wins.", r.resultText(), "staff result line");
        eq("1-0", r.resultTag(), "result tag");
    }
}
