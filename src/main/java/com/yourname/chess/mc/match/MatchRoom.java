package com.yourname.chess.mc.match;

import com.yourname.chess.engine.Color;
import com.yourname.chess.mc.board.Board;
import com.yourname.chess.match.AbsenceTimer;
import com.yourname.chess.match.ChessMatch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A match together with what the Minecraft side needs to know about it: its board, who hosts it, display
 * names, and which players are bots. The match number is the board's id.
 */
public final class MatchRoom {
    public final int number;
    public final ChessMatch match;
    public final Board board;
    public UUID host;
    public boolean isPublic = true;
    /** Server tick at which a finished match is taken down; -1 = not scheduled. */
    public long cleanupTick = -1;
    /** Host chose /chess keep: a finished match stays until removed by hand. */
    public boolean keepBoard = false;
    /** True once the result sound and title of the finished match have been played (so they play once only). */
    public boolean resultFxDone = false;
    /** Decides when an offline player whose turn it is gets removed (not saved: it restarts after a restart). */
    public final AbsenceTimer absence = new AbsenceTimer(MatchManager.OFFLINE_GRACE_TICKS);
    /** The offline player the match is currently waiting for, or null. Set by the manager each check. */
    public UUID waitingFor;
    /** Ticks until that player is removed; -1 when the countdown is not running. */
    public long removalTicksLeft = -1;
    /** Display names of human players, remembered so offline players can still be listed. */
    public final Map<UUID, String> names = new HashMap<>();
    /**
     * Everyone who took part in the running game and the side they played, kept even if they later left or were
     * removed, so the saved game history is complete. Not saved to disk (only used when the game ends).
     */
    public final Map<UUID, Color> participants = new LinkedHashMap<>();
    /** Players who clicked Rematch since the game ended (bots always agree). Not saved. */
    public final java.util.Set<UUID> rematchVotes = new HashSet<>();
    /** Bot players and their Elo level. */
    public final Map<UUID, Integer> bots = new HashMap<>();
    /** Character bots: bot id -> profile id (see data/chess/bots/profiles). Bots not listed here are plain Elo bots. */
    public final Map<UUID, String> botProfiles = new HashMap<>();

    public MatchRoom(int number, ChessMatch match, Board board, UUID host) {
        this.number = number;
        this.match = match;
        this.board = board;
        this.host = host;
    }

    public boolean isBot(UUID id) {
        return bots.containsKey(id);
    }

    public String nameOf(UUID id) {
        Integer elo = bots.get(id);
        if (elo != null) {
            String profile = botProfiles.get(id);
            if (profile != null) {
                var entry = com.yourname.chess.mc.ChessMod.bots() == null ? java.util.Optional.<com.yourname.chess.bots.BotRoster.Entry>empty()
                        : com.yourname.chess.mc.ChessMod.bots().roster().get(profile);
                if (entry.isPresent()) return entry.get().profile().name();
            }
            return "Bot " + elo;
        }
        String n = names.get(id);
        return n != null ? n : id.toString().substring(0, 8);
    }

    public List<UUID> humans() {
        List<UUID> out = new ArrayList<>();
        for (Color c : Color.values()) {
            for (UUID u : match.team(c)) {
                if (!isBot(u)) out.add(u);
            }
        }
        return out;
    }

    public String teamNames(Color color) {
        StringBuilder sb = new StringBuilder();
        for (UUID u : match.team(color)) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(nameOf(u));
        }
        return sb.length() == 0 ? "nobody" : sb.toString();
    }

    /** Team member names joined with {@code separator}, for places where a comma list would be ambiguous. */
    public String teamNames(Color color, String separator) {
        List<String> names = new ArrayList<>();
        for (UUID u : match.team(color)) names.add(nameOf(u));
        return names.isEmpty() ? "nobody" : String.join(separator, names);
    }

    public String label() {
        return "Match #" + number;
    }
}
