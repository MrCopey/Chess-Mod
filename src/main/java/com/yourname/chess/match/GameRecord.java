package com.yourname.chess.match;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.GameMode;
import com.yourname.chess.engine.Pgn;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One finished (or abandoned) game, kept permanently so staff can look it up later. Plain fields so it can be
 * saved as JSON; no Minecraft types. The game itself is stored as its start position plus the UCI move list and
 * replayed when needed, so the full move list (PGN) can always be rebuilt.
 */
public final class GameRecord {

    /** One participant. Bots have {@code botElo > 0} and no uuid. */
    public static final class Player {
        public String name;
        public String uuid;
        public int botElo;

        public Player() {}

        public Player(String name, String uuid, int botElo) {
            this.name = name;
            this.uuid = uuid;
            this.botElo = botElo;
        }
    }

    public int id;
    /** When the game ended (milliseconds since 1970). */
    public long endedAtMillis;
    /** The match (board) number it was played in; numbers are reused over time, so this is only a hint. */
    public int matchNumber;
    public List<Player> white = new ArrayList<>();
    public List<Player> black = new ArrayList<>();
    public String startFen;
    /** {@link GameMode#id()}; missing (older games) means standard chess. */
    public String mode;
    public List<String> moves = new ArrayList<>();
    /** The time control as the PGN tag value ("300+3"), or null/"-" for a game without a clock (older games have none). */
    public String timeControl;

    /** The time control as players know it ("5+3 (Blitz)"), or "Unlimited" for a game without a clock. */
    public String timeControlText() {
        if (timeControl == null || timeControl.equals("-")) return "Unlimited";
        try {
            String[] parts = timeControl.split("\\+");
            TimeControl tc = new TimeControl(Long.parseLong(parts[0]) * 1000, Long.parseLong(parts[1]) * 1000);
            return tc.label() + " (" + tc.category() + ")";
        } catch (RuntimeException e) {
            return timeControl;
        }
    }
    /** {@link Game.Status} name. ONGOING means the game was cut off (for example its board was removed). */
    public String status;
    /** "WHITE", "BLACK" or null. */
    public String winner;

    public List<Player> side(Color c) {
        return c == Color.WHITE ? white : black;
    }

    public static String names(List<Player> players, String separator) {
        if (players.isEmpty()) return "nobody";
        List<String> out = new ArrayList<>();
        for (Player p : players) out.add(p.name == null ? "?" : p.name);
        return String.join(separator, out);
    }

    public String whiteNames() {
        return names(white, " & ");
    }

    public String blackNames() {
        return names(black, " & ");
    }

    public GameMode modeEnum() {
        return GameMode.fromId(mode);
    }

    public Game.Status statusEnum() {
        try {
            return Game.Status.valueOf(status);
        } catch (RuntimeException e) {
            return Game.Status.ONGOING;
        }
    }

    public Color winnerColor() {
        if (winner == null) return null;
        try {
            return Color.valueOf(winner);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** True if the game reached a real ending (mate, draw, resignation or was ended on purpose). */
    public boolean finished() {
        return statusEnum() != Game.Status.ONGOING;
    }

    public int moveCount() {
        return (moves.size() + 1) / 2;
    }

    /** "1-0", "0-1", "1/2-1/2" or "*". */
    public String resultTag() {
        return Pgn.result(statusEnum(), winnerColor());
    }

    /** A sentence for staff, for example "Checkmate. White (Alice & Bob) wins." */
    public String resultText() {
        Color w = winnerColor();
        String win = w == null ? "" : (w == Color.WHITE ? "White (" + whiteNames() + ")" : "Black (" + blackNames() + ")");
        return switch (statusEnum()) {
            case CHECKMATE -> "Checkmate. " + win + " wins.";
            case RESIGNED -> "Resignation. " + win + " wins.";
            case STALEMATE -> "Stalemate. Draw.";
            case DRAW_FIFTY_MOVE -> "Draw by the fifty-move rule.";
            case DRAW_THREEFOLD -> "Draw by threefold repetition.";
            case DRAW_INSUFFICIENT_MATERIAL -> "Draw: not enough material to checkmate.";
            case DRAW_AGREED -> "Draw by agreement.";
            case TIMEOUT -> "Time ran out. " + win + " wins.";
            case DRAW_TIMEOUT_INSUFFICIENT -> "Time ran out, but the other side could not checkmate. Draw.";
            case NO_MOVES_WIN -> "No pieces or moves left. " + win + " wins.";
            case KING_EXPLODED -> "The king was blown up. " + win + " wins.";
            case ABORTED -> "Ended without a result.";
            case ONGOING -> "Unfinished: the board was removed during the game.";
        };
    }

    /** Rebuilds the game from the saved moves. Throws a RuntimeException if the saved data is damaged. */
    public Game replay() {
        Game game = Game.replay(startFen, modeEnum(), moves);
        if (statusEnum() != Game.Status.ONGOING) game.restoreResult(statusEnum(), winnerColor());
        return game;
    }

    public LocalDate date() {
        return LocalDate.ofInstant(Instant.ofEpochMilli(endedAtMillis), ZoneId.systemDefault());
    }

    /** The complete PGN (tags and moves) for copy and paste into a move-checker site. */
    public String pgn() {
        return Pgn.of(replay(), whiteNames(), blackNames(), "Minecraft Chess Match #" + matchNumber, "Minecraft", date(),
                timeControl);
    }

    /** Only the numbered moves and the result, for showing inside chat. */
    public String moveText() {
        return Pgn.moveText(replay());
    }

    /** True if this name (any part, ignoring case) or this exact uuid played in the game. */
    public boolean involves(String needle) {
        return sideInvolves(white, needle) || sideInvolves(black, needle);
    }

    static boolean sideInvolves(List<Player> side, String needle) {
        String n = needle.toLowerCase(Locale.ROOT);
        for (Player p : side) {
            if (p.name != null && p.name.toLowerCase(Locale.ROOT).contains(n)) return true;
            if (p.uuid != null && p.uuid.equalsIgnoreCase(needle)) return true;
        }
        return false;
    }
}
