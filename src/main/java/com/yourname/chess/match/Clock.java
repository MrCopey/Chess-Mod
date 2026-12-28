package com.yourname.chess.match;

import com.yourname.chess.engine.Color;

import java.util.EnumMap;
import java.util.Map;

/**
 * A chess clock: time left for each side, which side is on move and whether the clock is running.
 * Pure Java. It never reads the system clock; every method that needs the time is given {@code now} in
 * milliseconds from any steadily increasing source (the caller uses a monotonic clock), so tests are exact.
 *
 * <p>Teams: there is one clock per side, and it runs whichever teammate is the one to move.
 *
 * <p>What is saved is the time left per side (never a deadline), so a restart does not cost anybody time.
 */
public final class Clock {
    private final TimeControl control;
    private final Map<Color, Long> left = new EnumMap<>(Color.class);
    private Color side;      // the side whose turn it is
    private boolean running; // true while that side's time counts down
    private long since;      // when the running period began

    public Clock(TimeControl control) {
        this.control = control;
        left.put(Color.WHITE, control.initialMs());
        left.put(Color.BLACK, control.initialMs());
        side = Color.WHITE;
    }

    /** A clock restored from saved times. It is stopped; call {@link #resume} to run it. */
    public static Clock restore(TimeControl control, long whiteMs, long blackMs, Color toMove) {
        Clock c = new Clock(control);
        c.left.put(Color.WHITE, Math.max(0, whiteMs));
        c.left.put(Color.BLACK, Math.max(0, blackMs));
        c.side = toMove;
        return c;
    }

    public TimeControl control() {
        return control;
    }

    /** The side whose turn it is. */
    public Color toMove() {
        return side;
    }

    public boolean isRunning() {
        return running;
    }

    /** Begins counting down {@code toMove}'s time. */
    public void start(Color toMove, long now) {
        this.side = toMove;
        this.running = true;
        this.since = now;
    }

    /**
     * The side that was on move has made its move: its time stops, the increment is added (not when it had already
     * run out), and the other side's time starts.
     */
    public void press(long now) {
        settle(now);
        if (left.get(side) > 0) left.put(side, left.get(side) + control.incrementMs());
        side = side.opposite();
        running = true;
        since = now;
    }

    /** Stops the clock (match paused, or the game ended). Time used so far is taken off. Safe to repeat. */
    public void pause(long now) {
        settle(now);
        running = false;
    }

    /** Starts the clock again after {@link #pause}, for the side that was on move. Safe to repeat. */
    public void resume(long now) {
        if (running) return;
        running = true;
        since = now;
    }

    /** Time left for a side right now, never below zero. */
    public long remaining(Color color, long now) {
        long base = left.get(color);
        if (running && color == side) base -= Math.max(0, now - since);
        return Math.max(0, base);
    }

    /** The side whose time has run out, or null. Only the side on move can run out. */
    public Color flagged(long now) {
        return running && remaining(side, now) <= 0 ? side : null;
    }

    /** Milliseconds until the side on move runs out, or -1 if the clock is stopped. */
    public long msUntilFlag(long now) {
        return running ? remaining(side, now) : -1;
    }

    /** Takes the elapsed time off the running side and restarts the period at {@code now}. */
    private void settle(long now) {
        if (!running) return;
        left.put(side, Math.max(0, left.get(side) - Math.max(0, now - since)));
        since = now;
    }
}
