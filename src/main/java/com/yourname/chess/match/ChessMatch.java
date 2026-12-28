package com.yourname.chess.match;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.GameMode;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Team layer on top of the chess engine. A colour belongs to a team (an ordered list of players);
 * colours strictly alternate (that is chess), and within a team players rotate one move at a time.
 *
 * <pre>
 * 2v2: A1 B1 A2 B2 A1 B1 ...      1v3: A1 B1 A1 B2 A1 B3 A1 B1 ...
 * </pre>
 *
 * There is no team-size limit. Nothing here touches Minecraft; players are plain UUIDs.
 */
public final class ChessMatch {

    public enum Phase { LOBBY, ACTIVE, FINISHED }

    /** Who moves a given ply: the colour and the individual player. */
    public record Turn(Color color, UUID player) {}

    private final UUID id;
    private final Map<Color, List<UUID>> teams = new EnumMap<>(Color.class);
    private final Map<Color, Integer> cursor = new EnumMap<>(Color.class);
    private GameMode mode = GameMode.STANDARD;
    private Game game = new Game();
    private Phase phase = Phase.LOBBY;
    private boolean paused;
    private Color drawOfferedBy;
    private TimeControl timeControl = TimeControl.UNLIMITED;
    /** Null for an unlimited match and in the lobby; created by {@link #start(long)}. */
    private Clock clock;

    public ChessMatch(UUID id) {
        this.id = id;
        for (Color c : Color.values()) {
            teams.put(c, new ArrayList<>());
            cursor.put(c, 0);
        }
    }

    // ---------------------------------------------------------------- basic state

    public UUID id() {
        return id;
    }

    public Game game() {
        return game;
    }

    public Phase phase() {
        return phase;
    }

    public GameMode mode() {
        return mode;
    }

    /**
     * Chooses the rules (standard, Giveaway ...). Only possible in the lobby; it starts a fresh game of that mode. Whether
     * the mode may be used with the people in the lobby (bots only play standard chess) is the caller's rule.
     */
    public void setMode(GameMode newMode) {
        if (phase != Phase.LOBBY) throw new TurnException("The game mode can only be changed before the match starts.");
        this.mode = newMode == null ? GameMode.STANDARD : newMode;
        this.game = new Game(this.mode);
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public List<UUID> team(Color color) {
        return Collections.unmodifiableList(teams.get(color));
    }

    public int cursor(Color color) {
        return cursor.get(color);
    }

    public Optional<Color> colorOf(UUID player) {
        for (Color c : Color.values()) {
            if (teams.get(c).contains(player)) return Optional.of(c);
        }
        return Optional.empty();
    }

    public boolean hasPlayer(UUID player) {
        return colorOf(player).isPresent();
    }

    public Color drawOfferedBy() {
        return drawOfferedBy;
    }

    // ---------------------------------------------------------------- time control and clock

    public TimeControl timeControl() {
        return timeControl;
    }

    /** Chooses the time control. Only possible in the lobby; the clock is created when the match starts. */
    public void setTimeControl(TimeControl control) {
        if (phase != Phase.LOBBY) throw new TurnException("The time can only be changed before the match starts.");
        this.timeControl = control == null ? TimeControl.UNLIMITED : control;
    }

    /** The clock of a timed match that has started, or null (unlimited, or still in the lobby). */
    public Clock clock() {
        return clock;
    }

    /** Time left for a side in milliseconds, or -1 if the match has no clock. */
    public long remainingMs(Color color, long nowMs) {
        return clock == null ? -1 : clock.remaining(color, nowMs);
    }

    /**
     * Brings the clock in line with the match: it runs only while the match is active and not paused (a pause for an
     * absent player, or the game ending, stops it). Safe to call as often as you like.
     */
    public void syncClock(long nowMs) {
        if (clock == null) return;
        if (phase == Phase.ACTIVE && !paused && !game.isOver()) clock.resume(nowMs);
        else clock.pause(nowMs);
    }

    /**
     * If the side on move has run out of time, ends the game on time (a loss, or a draw if the other side could
     * never checkmate) and returns the side that lost.
     */
    public Optional<Color> checkTimeout(long nowMs) {
        if (clock == null || phase != Phase.ACTIVE || paused) return Optional.empty();
        Color flagged = clock.flagged(nowMs);
        if (flagged == null) return Optional.empty();
        game.timeout(flagged);
        phase = Phase.FINISHED;
        drawOfferedBy = null;
        clock.pause(nowMs);
        return Optional.of(flagged);
    }

    /**
     * Restores saved clock times after {@link #restoreState}. The clock is stopped; {@link #syncClock} starts it
     * again when the match is active and not paused. Does nothing for an unlimited match.
     */
    public void restoreClock(long whiteMs, long blackMs) {
        if (timeControl.isUnlimited() || phase == Phase.LOBBY || whiteMs < 0 || blackMs < 0) return;
        clock = Clock.restore(timeControl, whiteMs, blackMs, game.turn());
    }

    /**
     * Restores saved state after the teams have been filled with {@link #addPlayer}. Cursors are the saved
     * rotation positions; they are clamped in case a team changed size.
     */
    public void restoreState(Phase savedPhase, boolean savedPaused, int whiteCursor, int blackCursor,
                             Game savedGame, Color savedDrawOffer) {
        this.game = savedGame;
        this.mode = savedGame.mode();
        this.phase = savedPhase;
        this.paused = savedPaused;
        this.drawOfferedBy = savedDrawOffer;
        cursor.put(Color.WHITE, clampCursor(Color.WHITE, whiteCursor));
        cursor.put(Color.BLACK, clampCursor(Color.BLACK, blackCursor));
    }

    private int clampCursor(Color color, int value) {
        int size = teams.get(color).size();
        return size == 0 ? 0 : Math.floorMod(value, size);
    }

    // ---------------------------------------------------------------- lobby and roster

    /** Adds a player to a team. Allowed in the lobby and during a game (join late). */
    public void addPlayer(UUID player, Color color) {
        if (phase == Phase.FINISHED) throw new TurnException("The match has finished; reset it first.");
        if (hasPlayer(player)) throw new TurnException("That player is already in this match.");
        teams.get(color).add(player);
    }

    /** Moves a player to the other team (lobby only). */
    public void switchTeam(UUID player) {
        if (phase != Phase.LOBBY) throw new TurnException("Teams can only be changed before the match starts.");
        Color from = colorOf(player).orElseThrow(() -> new TurnException("That player is not in this match."));
        teams.get(from).remove(player);
        teams.get(from.opposite()).add(player);
    }

    /**
     * Removes a player and keeps the rotation fair: whoever was next on that team stays next. If an
     * active game loses its last player on one team, that team forfeits.
     *
     * @return true if the removal emptied a team during an active game (and so ended it)
     */
    public boolean removePlayer(UUID player) {
        Color color = colorOf(player).orElseThrow(() -> new TurnException("That player is not in this match."));
        List<UUID> team = teams.get(color);
        int idx = team.indexOf(player);
        team.remove(idx);

        int cur = cursor.get(color);
        if (idx < cur) cur--;
        cursor.put(color, team.isEmpty() ? 0 : cur % team.size());

        if (phase == Phase.ACTIVE && team.isEmpty()) {
            game.resign(color);
            phase = Phase.FINISHED;
            drawOfferedBy = null;
            return true;
        }
        return false;
    }

    /** Hands a player's seat (and their place in the rotation) to someone else, e.g. an admin replacing a leaver. */
    public void replacePlayer(UUID oldPlayer, UUID newPlayer) {
        if (hasPlayer(newPlayer)) throw new TurnException("The replacement is already in this match.");
        Color color = colorOf(oldPlayer).orElseThrow(() -> new TurnException("That player is not in this match."));
        List<UUID> team = teams.get(color);
        team.set(team.indexOf(oldPlayer), newPlayer);
    }

    // ---------------------------------------------------------------- lifecycle

    public void start() {
        start(0L);
    }

    /** Starts the match; a timed match's clock begins now (White's time counts down first). */
    public void start(long nowMs) {
        if (phase != Phase.LOBBY) throw new TurnException("The match has already started.");
        if (teams.get(Color.WHITE).isEmpty() || teams.get(Color.BLACK).isEmpty()) {
            throw new TurnException("Both teams need at least one player.");
        }
        phase = Phase.ACTIVE;
        if (timeControl.isUnlimited()) {
            clock = null;
        } else {
            clock = new Clock(timeControl);
            clock.start(game.turn(), nowMs);
        }
    }

    /** Back to the starting position and the lobby; teams are kept. */
    public void reset() {
        game = new Game(mode); // the mode is kept (a rematch plays the same rules)
        cursor.put(Color.WHITE, 0);
        cursor.put(Color.BLACK, 0);
        phase = Phase.LOBBY;
        paused = false;
        drawOfferedBy = null;
        clock = null; // the time control is kept; a new clock is made when the match starts again
    }

    /** Ends the match without a result. */
    public void end() {
        if (phase == Phase.FINISHED) return;
        if (!game.isOver()) game.abort();
        phase = Phase.FINISHED;
        drawOfferedBy = null;
    }

    // ---------------------------------------------------------------- turns

    public Optional<Turn> currentTurn() {
        if (phase != Phase.ACTIVE) return Optional.empty();
        Color c = game.turn();
        List<UUID> team = teams.get(c);
        if (team.isEmpty()) return Optional.empty();
        return Optional.of(new Turn(c, team.get(cursor.get(c) % team.size())));
    }

    /** The next {@code count} turns starting from the current one, for the turn-order GUI. */
    public List<Turn> upcomingTurns(int count) {
        List<Turn> out = new ArrayList<>(count);
        if (phase == Phase.FINISHED) return out;
        Color c = game.turn();
        Map<Color, Integer> cur = new EnumMap<>(cursor);
        for (int i = 0; i < count; i++) {
            List<UUID> team = teams.get(c);
            if (team.isEmpty()) break;
            int idx = cur.get(c) % team.size();
            out.add(new Turn(c, team.get(idx)));
            cur.put(c, (idx + 1) % team.size());
            c = c.opposite();
        }
        return out;
    }

    /**
     * Plays a move for a player. Validates that it is their turn, then lets the engine validate the move.
     * A rejected move changes nothing (the turn does not advance).
     */
    public MoveRecord play(UUID player, int from, int to, PieceType promotion) {
        return play(player, from, to, promotion, 0L);
    }

    /**
     * Same, for a timed match: {@code nowMs} is the current time on the same clock that was given to
     * {@link #start(long)}. The mover's time stops (plus the increment) and the other side's starts. A move after
     * time has run out is refused; {@link #checkTimeout} is what ends the game on time.
     */
    public MoveRecord play(UUID player, int from, int to, PieceType promotion, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) {
            throw new TurnException(colorOf(player).isEmpty() ? "You are not in this match." : "It is not your turn.");
        }

        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.play(from, to, promotion);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }

        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /**
     * Places a piece instead of making a chess move (Creative Mode). Same turn, clock and team rules as {@link #play}.
     * Only the bot layer calls this; typed moves never can (see {@link #playUci}).
     */
    public MoveRecord drop(UUID player, PieceType piece, int square, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.drop(piece, square);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /** Crazy House: a player drops a piece from their pocket. Same turn, clock and cursor handling as a move (see {@link Game#crazyDrop}). */
    public MoveRecord crazyDrop(UUID player, PieceType piece, int square, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) {
            throw new TurnException(colorOf(player).isEmpty() ? "You are not in this match." : "It is not your turn.");
        }
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.crazyDrop(piece, square);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /** ChatGPT's summon: same turn, clock and cursor handling as a drop (see {@link Game#summon}). Only the bot layer calls this. */
    public MoveRecord summon(UUID player, PieceType piece, int square, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.summon(piece, square);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /** Creeper's explosion: same turn, clock and cursor handling as a drop (see {@link Game#explode}). Only the bot layer calls this. */
    public MoveRecord explode(UUID player, int square, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.explode(square);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /** Villager's trade (the player said yes): same turn, clock and cursor handling as a drop (see {@link Game#trade}). Only the bot layer calls this. */
    public MoveRecord trade(UUID player, Move move, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.trade(move);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /** Enderman's teleport: same turn, clock and cursor handling as a drop (see {@link Game#teleport}). Only the bot layer calls this. */
    public MoveRecord teleport(UUID player, int from, int to, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.teleport(from, to);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /** Marloww's illegal move: same turn, clock and cursor handling as a teleport (see {@link Game#illegalMove}). Only the bot layer calls this. */
    public MoveRecord illegalMove(UUID player, int from, int to, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        MoveRecord rec = game.illegalMove(from, to);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return rec;
    }

    /**
     * Dream's Manhunt Escape: two king moves in one turn (see {@link Game#doubleKingMove}). The mover's clock is pressed once
     * at the end (one increment), as for any other turn. Only the bot layer calls this.
     */
    public List<MoveRecord> doubleKingMove(UUID player, Move first, Move second, long nowMs) {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
        if (paused) throw new TurnException("The match is paused.");
        Turn turn = currentTurn().orElseThrow(() -> new TurnException("Nobody can move right now."));
        if (!turn.player().equals(player)) throw new TurnException("It is not your turn.");
        if (clock != null && clock.flagged(nowMs) != null) throw new TurnException("Your time has run out.");

        List<MoveRecord> made = game.doubleKingMove(first, second);
        if (clock != null) {
            if (game.isOver()) clock.pause(nowMs);
            else clock.press(nowMs);
        }
        List<UUID> team = teams.get(turn.color());
        cursor.put(turn.color(), (cursor.get(turn.color()) + 1) % team.size());
        drawOfferedBy = null;
        if (game.isOver()) phase = Phase.FINISHED;
        return made;
    }

    public MoveRecord playUci(UUID player, String uci) {
        Move m = Move.fromUci(uci);
        if (m.isPass()) throw new TurnException("Only a bot ability can pass.");
        if (m.isDrop()) throw new TurnException("Only a bot ability can place a piece.");
        if (m.isExplosion()) throw new TurnException("Only a bot ability can explode a piece.");
        if (m.isTrade()) throw new TurnException("Only a bot ability can offer a trade.");
        if (m.isTeleport()) throw new TurnException("Only a bot ability can teleport a piece.");
        if (m.isIllegal()) throw new TurnException("Only a bot ability can play an illegal move.");
        return play(player, m.from(), m.to(), m.promotion());
    }

    // ---------------------------------------------------------------- resign and draw

    /** A resignation by any player resigns their whole team (the colour belongs to the team). */
    public void resign(UUID player) {
        requireActive();
        Color c = colorOf(player).orElseThrow(() -> new TurnException("You are not in this match."));
        game.resign(c);
        phase = Phase.FINISHED;
        drawOfferedBy = null;
    }

    public void offerDraw(UUID player) {
        requireActive();
        Color c = colorOf(player).orElseThrow(() -> new TurnException("You are not in this match."));
        drawOfferedBy = c;
    }

    /** Any player on the team that did not offer may accept. */
    public void acceptDraw(UUID player) {
        requireActive();
        Color c = colorOf(player).orElseThrow(() -> new TurnException("You are not in this match."));
        if (drawOfferedBy == null || drawOfferedBy == c) throw new TurnException("There is no draw offer to accept.");
        game.agreeDraw();
        phase = Phase.FINISHED;
        drawOfferedBy = null;
    }

    public void declineDraw(UUID player) {
        requireActive();
        Color c = colorOf(player).orElseThrow(() -> new TurnException("You are not in this match."));
        if (drawOfferedBy == null || drawOfferedBy == c) throw new TurnException("There is no draw offer to decline.");
        drawOfferedBy = null;
    }

    private void requireActive() {
        if (phase != Phase.ACTIVE) throw new TurnException("The match is not in progress.");
    }
}
