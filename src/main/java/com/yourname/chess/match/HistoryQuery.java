package com.yourname.chess.match;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A staff search over saved games, written the way players describe a game: who, against whom, roughly when.
 * <pre>
 *   Steve              every game Steve played
 *   Steve vs Alex      games where Steve and Alex were on opposite sides
 *   Steve vs bot 7d    Steve against any bot, in the last 7 days
 *   3d                 every game in the last 3 days
 * </pre>
 * Names match any part of a player's name, ignoring case. Time words are hours (12h), days (7d) or weeks (2w).
 */
public final class HistoryQuery {
    private static final Pattern WINDOW = Pattern.compile("^(\\d{1,4})([hdw])$");
    private static final Pattern VS = Pattern.compile("^(vs|v|versus|against)$");

    public static final class QueryException extends Exception {
        private static final long serialVersionUID = 1L;

        public QueryException(String message) {
            super(message);
        }
    }

    /** First name, or null. */
    public final String playerA;
    /** Opponent's name, or null. */
    public final String playerB;
    /** Only games that ended within this many milliseconds before now; 0 = any time. */
    public final long windowMillis;
    private final String text;

    private HistoryQuery(String a, String b, long window, String text) {
        this.playerA = a;
        this.playerB = b;
        this.windowMillis = window;
        this.text = text;
    }

    public static HistoryQuery all() {
        return new HistoryQuery(null, null, 0, "all games");
    }

    public static HistoryQuery parse(String input) throws QueryException {
        String trimmed = input == null ? "" : input.trim();
        if (trimmed.isEmpty()) return all();

        List<String> left = new ArrayList<>();
        List<String> right = new ArrayList<>();
        boolean sawVs = false;
        long window = 0;
        for (String token : trimmed.split("\\s+")) {
            String lower = token.toLowerCase(Locale.ROOT);
            Matcher w = WINDOW.matcher(lower);
            if (w.matches()) {
                if (window != 0) throw new QueryException("Give only one time, like 7d or 12h.");
                long n = Long.parseLong(w.group(1));
                if (n == 0) throw new QueryException("The time must be more than 0.");
                long unit = switch (w.group(2)) {
                    case "h" -> 3_600_000L;
                    case "d" -> 86_400_000L;
                    default -> 7 * 86_400_000L;
                };
                window = n * unit;
            } else if (VS.matcher(lower).matches()) {
                if (sawVs) throw new QueryException("Use \"vs\" only once.");
                sawVs = true;
            } else {
                (sawVs ? right : left).add(token);
            }
        }

        String a, b;
        if (sawVs) {
            if (left.size() > 1 || right.size() > 1) {
                throw new QueryException("Put one name on each side of \"vs\".");
            }
            String l = left.isEmpty() ? null : left.get(0);
            String r = right.isEmpty() ? null : right.get(0);
            a = l != null ? l : r;
            b = l != null ? r : null;
        } else {
            if (left.size() > 2) throw new QueryException("Give one or two player names (for two, add \"vs\").");
            a = left.isEmpty() ? null : left.get(0);
            b = left.size() > 1 ? left.get(1) : null;
        }
        return new HistoryQuery(a, b, window, describe(a, b, window));
    }

    private static String describe(String a, String b, long window) {
        StringBuilder sb = new StringBuilder();
        if (a == null) sb.append("all games");
        else if (b == null) sb.append("games with ").append(a);
        else sb.append("games ").append(a).append(" vs ").append(b);
        if (window > 0) {
            if (window % (7 * 86_400_000L) == 0) sb.append(", last ").append(window / (7 * 86_400_000L)).append(" week(s)");
            else if (window % 86_400_000L == 0) sb.append(", last ").append(window / 86_400_000L).append(" day(s)");
            else sb.append(", last ").append(window / 3_600_000L).append(" hour(s)");
        }
        return sb.toString();
    }

    public String describe() {
        return text;
    }

    public boolean matches(GameRecord r, long now) {
        if (windowMillis > 0 && r.endedAtMillis < now - windowMillis) return false;
        if (playerA == null) return true;
        if (playerB == null) return r.involves(playerA);
        return (GameRecord.sideInvolves(r.white, playerA) && GameRecord.sideInvolves(r.black, playerB))
                || (GameRecord.sideInvolves(r.black, playerA) && GameRecord.sideInvolves(r.white, playerB));
    }

    /** Matching games, newest first. */
    public List<GameRecord> run(Collection<GameRecord> all, long now) {
        List<GameRecord> out = new ArrayList<>();
        for (GameRecord r : all) if (matches(r, now)) out.add(r);
        out.sort(Comparator.comparingLong((GameRecord r) -> r.endedAtMillis).thenComparingInt(r -> r.id).reversed());
        return out;
    }

    public static int pageCount(int total, int pageSize) {
        return Math.max(1, (total + pageSize - 1) / pageSize);
    }

    /** One page (1-based) of a list; out-of-range pages are clamped. */
    public static <T> List<T> page(List<T> list, int page, int pageSize) {
        int p = Math.max(1, Math.min(page, pageCount(list.size(), pageSize)));
        int from = (p - 1) * pageSize;
        return list.subList(Math.min(from, list.size()), Math.min(from + pageSize, list.size()));
    }

    /** "just now", "12 min ago", "3 h ago", "2 days ago". */
    public static String ago(long now, long then) {
        long s = Math.max(0, (now - then) / 1000);
        if (s < 60) return "just now";
        if (s < 3600) return (s / 60) + " min ago";
        if (s < 86_400) return (s / 3600) + " h ago";
        long d = s / 86_400;
        return d + (d == 1 ? " day ago" : " days ago");
    }
}
