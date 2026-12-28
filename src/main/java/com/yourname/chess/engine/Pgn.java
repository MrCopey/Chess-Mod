package com.yourname.chess.engine;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Turns a {@link Game} into PGN text, the format chess analysis and move-checker websites accept.
 * Pure Java (no Minecraft types).
 *
 * <p>Output looks like:
 * <pre>
 * [Event "Minecraft Chess"]
 * [Site "Minecraft"]
 * [Date "2026.12.14"]
 * [Round "-"]
 * [White "Alice &amp; Bob"]
 * [Black "Bot 1200"]
 * [Result "1-0"]
 *
 * 1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# 1-0
 * </pre>
 * Games that did not start from the normal position also get {@code SetUp} and {@code FEN} tags and the
 * move numbers continue from that position.
 */
public final class Pgn {
    private Pgn() {}

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.ROOT);
    private static final int LINE_WIDTH = 80;

    /** The result tag value: "1-0", "0-1", "1/2-1/2", or "*" if the game is not finished or was aborted. */
    public static String result(Game game) {
        return result(game.status(), game.winner());
    }

    /** Same, from a saved status and winner (winner is only used for checkmate and resignation). */
    public static String result(Game.Status status, Color winner) {
        return switch (status) {
            case CHECKMATE, RESIGNED, TIMEOUT, NO_MOVES_WIN, KING_EXPLODED -> winner == Color.WHITE ? "1-0" : winner == Color.BLACK ? "0-1" : "*";
            case STALEMATE, DRAW_FIFTY_MOVE, DRAW_THREEFOLD, DRAW_INSUFFICIENT_MATERIAL, DRAW_AGREED,
                 DRAW_TIMEOUT_INSUFFICIENT -> "1/2-1/2";
            case ABORTED, ONGOING -> "*";
        };
    }

    /** Full PGN: header tags, a blank line, then the numbered moves ending with the result. */
    public static String of(Game game, String white, String black, String event, String site, LocalDate date) {
        return of(game, white, black, event, site, date, null);
    }

    /**
     * Same, with a {@code TimeControl} tag (for example "300+3", or "-" for no clock; null leaves the tag out) and,
     * when the game ended on time, a {@code Termination "time forfeit"} tag.
     */
    public static String of(Game game, String white, String black, String event, String site, LocalDate date,
                            String timeControlTag) {
        StringBuilder sb = new StringBuilder();
        tag(sb, "Event", event);
        tag(sb, "Site", site);
        tag(sb, "Date", DATE.format(date));
        tag(sb, "Round", "-");
        tag(sb, "White", white);
        tag(sb, "Black", black);
        tag(sb, "Result", result(game));
        if (timeControlTag != null) tag(sb, "TimeControl", timeControlTag);
        if (game.status() == Game.Status.TIMEOUT || game.status() == Game.Status.DRAW_TIMEOUT_INSUFFICIENT) {
            tag(sb, "Termination", "time forfeit");
        }
        if (game.mode() != GameMode.STANDARD) tag(sb, "Variant", variantTag(game.mode()));
        boolean custom = !game.startFen().equals(Position.START_FEN);
        if (custom) {
            tag(sb, "SetUp", "1");
            tag(sb, "FEN", game.startFen());
        }
        sb.append('\n');
        sb.append(wrap(moveText(game)));
        sb.append('\n');
        return sb.toString();
    }

    /** The PGN Variant tag value (the names Lichess uses). */
    public static String variantTag(GameMode mode) {
        return switch (mode) {
            case CRAZYHOUSE -> "Crazyhouse";
            case GIVEAWAY -> "Antichess";
            case ATOMIC -> "Atomic";
            case STANDARD -> "Standard";
        };
    }

    /** Just the numbered moves and the result, on one line ("1. e4 e5 2. Nf3 ... 1/2-1/2"). */
    public static String moveText(Game game) {
        Position start = Position.fromFen(game.startFen());
        int number = start.fullmoveNumber();
        boolean whiteToMove = start.turn() == Color.WHITE;

        StringBuilder sb = new StringBuilder();
        List<MoveRecord> history = game.history();
        for (int i = 0; i < history.size(); i++) {
            if (sb.length() > 0) sb.append(' ');
            if (whiteToMove) {
                sb.append(number).append(". ");
            } else if (i == 0) {
                sb.append(number).append("... "); // a game that starts with Black to move
            }
            sb.append(history.get(i).san());
            if (!whiteToMove) number++;
            whiteToMove = !whiteToMove;
        }
        if (sb.length() > 0) sb.append(' ');
        sb.append(result(game));
        return sb.toString();
    }

    private static void tag(StringBuilder sb, String name, String value) {
        sb.append('[').append(name).append(" \"").append(escape(value)).append("\"]\n");
    }

    /** PGN tag values may not contain line breaks, and quotes and backslashes must be escaped. */
    private static String escape(String s) {
        String clean = (s == null || s.isBlank() ? "?" : s).replace('\r', ' ').replace('\n', ' ');
        return clean.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** Breaks the move text into lines of at most 80 characters (the PGN convention), keeping "12." with its move. */
    private static String wrap(String text) {
        List<String> tokens = new java.util.ArrayList<>();
        for (String token : text.split(" ")) {
            int last = tokens.size() - 1;
            if (last >= 0 && tokens.get(last).endsWith(".")) tokens.set(last, tokens.get(last) + " " + token);
            else tokens.add(token);
        }
        StringBuilder out = new StringBuilder();
        int lineLen = 0;
        for (String token : tokens) {
            if (lineLen > 0 && lineLen + 1 + token.length() > LINE_WIDTH) {
                out.append('\n');
                lineLen = 0;
            } else if (lineLen > 0) {
                out.append(' ');
                lineLen++;
            }
            out.append(token);
            lineLen += token.length();
        }
        return out.toString();
    }
}
