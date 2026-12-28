package com.yourname.chess.mc.match;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.BotLevel;
import com.yourname.chess.engine.bot.BotThinker;
import com.yourname.chess.engine.bot.ChessBot;
import com.yourname.chess.match.AbsenceTimer;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.Deadlines;
import com.yourname.chess.match.GameRecord;
import com.yourname.chess.match.Premoves;
import com.yourname.chess.match.TimeControl;
import com.yourname.chess.match.TurnException;
import com.yourname.chess.mc.board.Board;
import com.yourname.chess.mc.board.BoardManager;
import com.yourname.chess.mc.board.PieceRenderer;
import com.yourname.chess.mc.template.TemplateStore;
import com.yourname.chess.engine.Pgn;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * All matches in one world: creating and joining them, invitations, bots, announcements and saving.
 * Everything here runs on the server thread except bot searches, which run on one background thread
 * with their own copy of the position and are applied back on the server thread.
 */
public final class MatchManager {

    /** A problem the player should be told about (not a bug). */
    public static final class MatchException extends Exception {
        public MatchException(String message) {
            super(message);
        }
    }

    public static final int MAX_ROOMS_PER_HOST = 2;
    /** A finished match stays on the board this long (90 s) so players can look at it. */
    public static final int CLEANUP_TICKS = 1800;
    /** How long the match waits for an offline player whose turn it is before removing them (2 minutes). */
    public static final int OFFLINE_GRACE_TICKS = 20 * 120;
    /** After a restart a finished match always gets at least this long (10 s) before it is cleared. */
    private static final int RESTART_MIN_CLEANUP_TICKS = 200;
    private static final int INVITE_TICKS = 20 * 120;
    private static final int BOT_MOVE_DELAY_TICKS = 20;
    /** A timed bot keeps this much of its clock in reserve (the move still has to travel back to the server thread). */
    private static final long BOT_CLOCK_MARGIN_MS = 300;
    /** Below this much time on its clock a bot skips the 1 s "watchable" delay and moves as soon as it has a move. */
    private static final long BOT_NO_DELAY_BELOW_MS = 4000;

    private record Invite(int room, UUID from, long expires) {}

    /** {@code second} is only set for Manhunt Escape: the future then holds the first king move. */
    private record Pending(Future<Move> future, int ply, UUID botId, long earliestTick, Move second) {}

    /** JSON shape on disk. */
    private static final class Data {
        int number;
        String host;
        boolean isPublic = true;
        List<String> white = new ArrayList<>();
        List<String> black = new ArrayList<>();
        int whiteCursor;
        int blackCursor;
        String phase;
        boolean paused;
        String drawOfferedBy;
        String startFen;
        /** Game mode id (standard, giveaway ...); missing = standard, which is what older saves are. */
        String mode;
        List<String> moves = new ArrayList<>();
        String status;
        String winner;
        Map<String, String> names = new HashMap<>();
        Map<String, Integer> bots = new HashMap<>();
        /** Character bots: bot id -> profile id. */
        Map<String, String> botProfiles = new HashMap<>();
        /** Wall-clock time (epoch ms) at which a finished match is cleared; 0 = not scheduled. */
        long cleanupAtMillis;
        /** The host chose /chess keep. */
        boolean keep;
        /** Time control: start time and increment in ms; 0 start time = unlimited (also what older saves have). */
        long timeInitialMs;
        long timeIncrementMs;
        /** Time left on each side's clock in ms when saved; -1 = no clock. Saved as time left, never as a deadline. */
        long whiteMs = -1;
        long blackMs = -1;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final MinecraftServer server;
    private com.yourname.chess.mc.bots.BotService botService;
    private final BoardManager boards;
    private final TemplateStore store;
    private final Path dir;
    private final HistoryStore history;
    private final Map<Integer, MatchRoom> rooms = new TreeMap<>();
    private final Map<UUID, List<Invite>> invites = new HashMap<>();
    private final Map<Integer, Pending> pending = new HashMap<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chess-bot");
        t.setDaemon(true);
        return t;
    });
    /**
     * Thinking on the player's turn runs here, apart from {@link #executor} so it can never delay a real move.
     * Low priority daemon threads; at most half the CPU cores (at least one).
     */
    private final ThreadPoolExecutor ponderPool = newPonderPool();
    /** One thinker per bot (by bot id): its move search and its thinking on the player's turn. */
    private final Map<UUID, BotThinker> thinkers = new HashMap<>();
    /** Moves players have queued while waiting for their turn (in memory only; see {@link Premoves}). */
    private final Premoves premoves = new Premoves();
    /** A trade the Villager has offered and the player has not answered yet (one per room). */
    private record TradeOffer(UUID botId, Move move, int ply, long expiresTick) {}
    private final Map<Integer, TradeOffer> tradeOffers = new HashMap<>();
    /** Per room: {ply of the last offer, offers made this game, ply the chance was last rolled at}. */
    private final Map<Integer, int[]> tradeState = new HashMap<>();
    /** How long the player has to answer a trade offer (in ticks); no answer counts as a decline. */
    private static final int TRADE_OFFER_TICKS = 20 * 20;
    /** No trade offers when the Villager has less than this on his clock (the clock runs while the offer waits). */
    private static final long TRADE_MIN_CLOCK_MS = 60_000;
    /** The time control each player picked in the menus; used for the lobbies they create. Not saved. */
    private final Map<UUID, TimeControl> timePrefs = new HashMap<>();

    private static ThreadPoolExecutor newPonderPool() {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, 0L, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(), r -> {
                    Thread t = new Thread(r, "chess-ponder");
                    t.setDaemon(true);
                    t.setPriority(Thread.MIN_PRIORITY);
                    return t;
                });
        return pool;
    }

    /** Flight for players in a running match (see MatchFlight). */
    private final MatchFlight flight;

    public MatchManager(MinecraftServer server, Path worldRoot, BoardManager boards, TemplateStore store) {
        this.server = server;
        this.flight = new MatchFlight(server, worldRoot.resolve("chess").resolve("stash"));
        this.boards = boards;
        this.store = store;
        this.dir = worldRoot.resolve("chess").resolve("matches");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create " + dir, e);
        }
        this.history = new HistoryStore(worldRoot);
        load();
    }

    /** Connects the character-bot layer (chat, abilities). Called once at server start. */
    public void setBotService(com.yourname.chess.mc.bots.BotService service) {
        this.botService = service;
    }

    public void shutdown() {
        for (MatchRoom room : new ArrayList<>(rooms.values())) save(room); // exact clock times for the next start
        for (BotThinker t : thinkers.values()) t.stop();
        thinkers.clear();
        executor.shutdownNow();
        ponderPool.shutdownNow();
        pending.clear();
    }

    // ---------------------------------------------------------------- time controls

    /** Monotonic milliseconds: the one time source for every match clock (never the wall clock, which can jump). */
    public static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    /** The time control this player picked for the lobbies they create. Unlimited until they pick one. */
    public TimeControl timePref(UUID player) {
        return timePrefs.getOrDefault(player, TimeControl.UNLIMITED);
    }

    public void setTimePref(UUID player, TimeControl control) {
        if (control == null || control.isUnlimited()) timePrefs.remove(player);
        else timePrefs.put(player, control);
    }

    /** Sets the time control of a lobby (host only; the caller checks that). Also remembered for their next lobbies. */
    public void setTimeControl(MatchRoom room, TimeControl control) throws MatchException {
        if (room.match.phase() != ChessMatch.Phase.LOBBY) {
            throw new MatchException("The time can only be changed before the match starts.");
        }
        try {
            room.match.setTimeControl(control);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        if (room.host != null) setTimePref(room.host, control);
        save(room);
        broadcast(room, room.label() + " time: " + describe(control) + ".");
    }

    /** "5+3 (Blitz)" or "Unlimited". */
    public static String describe(TimeControl tc) {
        return tc.isUnlimited() ? "Unlimited" : tc.label() + " (" + tc.category() + ")";
    }

    // ---------------------------------------------------------------- lookup

    public Premoves premoves() {
        return premoves;
    }

    public Collection<MatchRoom> all() {
        return rooms.values();
    }

    public Optional<MatchRoom> get(int number) {
        return Optional.ofNullable(rooms.get(number));
    }

    /** The room a player is in: an unfinished one if there is one, otherwise their latest finished one. */
    public Optional<MatchRoom> roomOf(UUID player) {
        MatchRoom finished = null;
        for (MatchRoom r : rooms.values()) {
            if (!r.match.hasPlayer(player)) continue;
            if (r.match.phase() != ChessMatch.Phase.FINISHED) return Optional.of(r);
            finished = r;
        }
        return Optional.ofNullable(finished);
    }

    /** Only unfinished matches count when deciding whether a player is "busy". */
    public Optional<MatchRoom> activeRoomOf(UUID player) {
        return roomOf(player).filter(r -> r.match.phase() != ChessMatch.Phase.FINISHED);
    }

    public Optional<MatchRoom> roomOfBoard(int boardId) {
        return get(boardId);
    }

    private long hostedBy(UUID host) {
        return rooms.values().stream().filter(r -> host.equals(r.host)).count();
    }

    // ---------------------------------------------------------------- names and messages

    public void say(UUID player, String message) {
        ServerPlayer p = server.getPlayerList().getPlayer(player);
        if (p != null) p.sendSystemMessage(Component.literal(message));
    }

    public void broadcast(MatchRoom room, String message) {
        for (UUID u : room.humans()) say(u, message);
    }

    public void broadcast(MatchRoom room, Component message) {
        for (UUID u : room.humans()) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) p.sendSystemMessage(message);
        }
    }

    /** The whole game as PGN text (standard format for chess analysis and move-checker sites). */
    public String pgn(MatchRoom room) {
        return Pgn.of(room.match.game(), room.teamNames(Color.WHITE, " & "), room.teamNames(Color.BLACK, " & "),
                "Minecraft Chess " + room.label(), "Minecraft", LocalDate.now(), room.match.timeControl().pgnTag());
    }

    /** A chat line with a button that copies the PGN of this match to the clipboard. */
    public Component moveListMessage(MatchRoom room) {
        Component hover = Component.literal("Copies every move of this game in standard PGN format.\n"
                + "Paste it into a chess analysis or move-checker website.");
        MutableComponent button = Component.literal("[Click to copy the move list]")
                .withStyle(Style.EMPTY
                        .withColor(ChatFormatting.AQUA)
                        .withBold(true)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent.CopyToClipboard(pgn(room)))
                        .withHoverEvent(new HoverEvent.ShowText(hover)));
        return Component.literal(room.label() + " move list: ").withStyle(ChatFormatting.GRAY).append(button);
    }

    public static String colourName(Color c) {
        return c.name().toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- creating and joining

    /** Builds a board high in the sky (random place, overworld) and a lobby match on it, with the host on the white team. */
    public MatchRoom create(ServerPlayer host, boolean unlimited) throws MatchException {
        UUID id = host.getUUID();
        Optional<MatchRoom> busy = activeRoomOf(id);
        if (busy.isPresent()) {
            throw new MatchException("You are already in " + busy.get().label() + ". Use /chess leave first.");
        }
        if (!unlimited && hostedBy(id) >= MAX_ROOMS_PER_HOST) {
            throw new MatchException("You already host " + MAX_ROOMS_PER_HOST
                    + " boards. Use /chess remove to take one down first.");
        }
        Board board;
        try {
            // High in the sky at a random place; players are taken there when the match starts (see MatchFlight).
            board = boards.createInSky(server.overworld(), store, id, store.preferred(id));
        } catch (BoardManager.BoardException e) {
            throw new MatchException(e.getMessage());
        }
        ChessMatch match = new ChessMatch(UUID.nameUUIDFromBytes(("chess-match-" + board.id).getBytes()));
        match.addPlayer(id, Color.WHITE);
        match.setTimeControl(timePref(id));
        board.setMatch(match);
        MatchRoom room = new MatchRoom(board.id, match, board, id);
        room.names.put(id, host.getName().getString());
        rooms.put(room.number, room);
        boards.save(board);
        save(room);
        return room;
    }

    // ---------------------------------------------------------------- Chess Sets

    /**
     * A player picks a Chess Set (piece style) from the menu. It is remembered for the lobbies they create next. If
     * they host a lobby (or a finished match) it is also applied to that board right away. During a running game the
     * pieces never change, and only the host can change a lobby's set.
     *
     * @return one line telling the player what happened
     */
    public String useSet(ServerPlayer player, String setId) throws MatchException {
        if (!store.exists(setId)) throw new MatchException("That set no longer exists.");
        UUID id = player.getUUID();
        String name = store.info(setId).name();
        store.setPreferred(id, setId);
        Optional<MatchRoom> mine = roomOf(id);
        if (mine.isEmpty()) {
            return "Chess Set \"" + name + "\" chosen. Your next lobby will use it.";
        }
        MatchRoom room = mine.get();
        if (!id.equals(room.host)) {
            return "Chess Set \"" + name + "\" chosen for your next lobby. Only the host can change " + room.label() + ".";
        }
        ChessMatch.Phase phase = room.match.phase();
        if (phase == ChessMatch.Phase.ACTIVE) {
            return "Chess Set \"" + name + "\" chosen for your next lobby. " + room.label()
                    + " keeps its pieces until the game ends.";
        }
        changeSet(room, setId);
        return room.label() + " now uses \"" + name + "\".";
    }

    /** Rebuilds the pieces of a lobby or finished match in another set. Refuses if its pieces would not fit the board. */
    public void changeSet(MatchRoom room, String setId) throws MatchException {
        if (room.match.phase() == ChessMatch.Phase.ACTIVE) {
            throw new MatchException("The pieces cannot change while a game is being played.");
        }
        if (room.board.set().equals(setId)) return;
        int need = store.maxHeight(setId);
        if (need > room.board.height) {
            throw new MatchException("That set's tallest piece is " + need + " blocks high, but " + room.label()
                    + "'s board only reserves " + room.board.height + ". Create a new lobby to use it.");
        }
        ServerLevel level = BoardManager.levelOf(server, room.board);
        if (level == null) throw new MatchException("The board's dimension is not loaded.");
        room.board.setSet(setId);
        List<String> warnings = PieceRenderer.redraw(level, room.board, room.match.game().position(), store);
        warnings.forEach(w -> System.out.println("[chess] board " + room.board.id + ": " + w));
        boards.save(room.board);
    }

    /** The team with fewer players; on a tie, white (so invited players alternate B, W, B, W ...). */
    public static Color smallerTeam(ChessMatch m) {
        int w = m.team(Color.WHITE).size();
        int b = m.team(Color.BLACK).size();
        return b < w ? Color.BLACK : Color.WHITE;
    }

    public Color join(MatchRoom room, ServerPlayer player) throws MatchException {
        UUID id = player.getUUID();
        if (room.match.phase() != ChessMatch.Phase.LOBBY) {
            throw new MatchException(room.label() + " has already started. You can only join before the start.");
        }
        if (room.match.hasPlayer(id)) throw new MatchException("You are already in " + room.label() + ".");
        Optional<MatchRoom> busy = activeRoomOf(id);
        if (busy.isPresent()) {
            throw new MatchException("You are already in " + busy.get().label() + ". Use /chess leave first.");
        }
        Color team = smallerTeam(room.match);
        room.match.addPlayer(id, team);
        room.names.put(id, player.getName().getString());
        invites.remove(id);
        save(room);
        return team;
    }

    public void switchTeam(MatchRoom room, UUID player, Color wanted) throws MatchException {
        Color current = room.match.colorOf(player).orElseThrow(() -> new MatchException("You are not in this match."));
        if (current == wanted) throw new MatchException("You are already on the " + colourName(wanted) + " team.");
        try {
            room.match.switchTeam(player);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        save(room);
    }

    // ---------------------------------------------------------------- invitations

    public void invite(MatchRoom room, UUID from, ServerPlayer target) throws MatchException {
        if (room.match.phase() != ChessMatch.Phase.LOBBY) {
            throw new MatchException("Invitations can only be sent before the match starts.");
        }
        if (room.match.hasPlayer(target.getUUID())) {
            throw new MatchException(target.getName().getString() + " is already in this match.");
        }
        if (activeRoomOf(target.getUUID()).isPresent()) {
            throw new MatchException(target.getName().getString() + " is already in another match.");
        }
        List<Invite> list = invites.computeIfAbsent(target.getUUID(), k -> new ArrayList<>());
        list.removeIf(i -> i.room() == room.number);
        list.add(new Invite(room.number, from, server.getTickCount() + INVITE_TICKS));
    }

    /** Newest invitation that is still valid, removed from the list. */
    public Optional<MatchRoom> takeInvite(UUID player, Integer onlyRoom) {
        List<Invite> list = invites.get(player);
        if (list == null) return Optional.empty();
        long now = server.getTickCount();
        list.removeIf(i -> i.expires() < now || !rooms.containsKey(i.room())
                || rooms.get(i.room()).match.phase() != ChessMatch.Phase.LOBBY);
        for (int i = list.size() - 1; i >= 0; i--) {
            Invite inv = list.get(i);
            if (onlyRoom == null || inv.room() == onlyRoom) {
                list.remove(i);
                return Optional.of(rooms.get(inv.room()));
            }
        }
        return Optional.empty();
    }

    public boolean declineInvite(UUID player) {
        List<Invite> list = invites.get(player);
        if (list == null || list.isEmpty()) return false;
        list.remove(list.size() - 1);
        return true;
    }

    // ---------------------------------------------------------------- bots

    public UUID addBot(MatchRoom room, int elo, Color team) throws MatchException {
        if (room.match.phase() != ChessMatch.Phase.LOBBY) {
            throw new MatchException("Bots can only be added before the match starts.");
        }
        // The one guard for every route (menus, commands, character bots): bots only play standard chess.
        if (!room.match.mode().allowsBots()) {
            throw new MatchException("Bots can only play standard chess, not " + room.match.mode().displayName() + ".");
        }
        int level = BotLevel.clamp(elo);
        UUID id = UUID.randomUUID();
        room.bots.put(id, level);
        room.match.addPlayer(id, team != null ? team : smallerTeam(room.match));
        save(room);
        return id;
    }

    /** Adds a character bot (its Elo, name, chat and abilities come from its profile). */
    public UUID addBotProfile(MatchRoom room, com.yourname.chess.bots.BotProfile profile, Color team) throws MatchException {
        UUID id = addBot(room, profile.elo(), team);
        room.botProfiles.put(id, profile.id());
        save(room);
        return id;
    }

    public Optional<String> removeBot(MatchRoom room, Integer elo) throws MatchException {
        if (room.match.phase() != ChessMatch.Phase.LOBBY) {
            throw new MatchException("Bots can only be removed before the match starts.");
        }
        UUID found = null;
        for (UUID u : new ArrayList<>(room.bots.keySet())) {
            if (room.match.hasPlayer(u) && (elo == null || room.bots.get(u).equals(elo))) found = u;
        }
        if (found == null) return Optional.empty();
        String name = room.nameOf(found);
        room.match.removePlayer(found);
        room.bots.remove(found);
        room.botProfiles.remove(found);
        save(room);
        return Optional.of(name);
    }

    // ---------------------------------------------------------------- game mode

    /**
     * Sets the rules of a lobby (host only; the caller checks that). Bots only play standard chess, so a lobby that already has
     * a bot cannot change to another mode. Remembered for nothing else: the menu keeps the host's last choice itself.
     */
    public void setMode(MatchRoom room, com.yourname.chess.engine.GameMode mode) throws MatchException {
        if (room.match.phase() != ChessMatch.Phase.LOBBY) {
            throw new MatchException("The game mode can only be changed before the match starts.");
        }
        if (!mode.allowsBots() && !room.bots.isEmpty()) {
            throw new MatchException("Remove the bots first: bots only play standard chess.");
        }
        if (room.match.mode() == mode) return;
        try {
            room.match.setMode(mode);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        save(room);
        broadcast(room, room.label() + " mode: " + mode.displayName() + ". " + mode.rules());
    }

    // ---------------------------------------------------------------- lifecycle

    public void start(MatchRoom room) throws MatchException {
        if (!room.match.mode().allowsBots() && !room.bots.isEmpty()) {
            throw new MatchException("Bots only play standard chess. Remove the bots or change the mode.");
        }
        try {
            room.match.start(nowMs());
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        room.participants.clear();
        stopThinking(room); // a rematch never inherits calculations from the last game
        broadcast(room, room.label() + " has started!\n  White: " + room.teamNames(Color.WHITE)
                + "\n  Black: " + room.teamNames(Color.BLACK)
                + (room.match.timeControl().isUnlimited() ? "" : "\n  Time: " + describe(room.match.timeControl()))
                + (room.match.mode() == com.yourname.chess.engine.GameMode.STANDARD ? ""
                : "\n  Mode: " + room.match.mode().displayName() + " - " + room.match.mode().rules()));
        afterChange(room);
        com.yourname.chess.mc.fx.ChessFx.started(server, room);
        flight.begin(room); // players may fly and are moved above the board
        tradeOffers.remove(room.number);
        tradeState.remove(room.number);
        if (botService != null) botService.onStarted(room);
    }

    public void end(MatchRoom room) {
        room.match.end();
        cancelBot(room);
        broadcast(room, room.label() + " was ended.");
        afterChange(room);
    }

    public void reset(MatchRoom room) {
        cancelBot(room);
        room.match.reset();
        broadcast(room, room.label() + " was reset to the starting position. The host can start it from the /chess menu.");
        afterChange(room);
    }

    public void resign(MatchRoom room, UUID player) throws MatchException {
        try {
            room.match.resign(player);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        cancelBot(room);
        broadcast(room, resultText(room));
        afterChange(room);
    }

    public void offerDraw(MatchRoom room, UUID player) throws MatchException {
        try {
            room.match.offerDraw(player);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        Color c = room.match.colorOf(player).orElse(Color.WHITE);
        broadcast(room, room.nameOf(player) + " (" + colourName(c) + ") offers a draw. The "
                + colourName(c.opposite()) + " team can use /chess draw accept or /chess draw decline.");
        // Bots accept draws only when clearly worse.
        botsConsiderDraw(room, c);
        save(room);
    }

    public void acceptDraw(MatchRoom room, UUID player) throws MatchException {
        try {
            room.match.acceptDraw(player);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        cancelBot(room);
        broadcast(room, resultText(room));
        afterChange(room);
    }

    public void declineDraw(MatchRoom room, UUID player) throws MatchException {
        try {
            room.match.declineDraw(player);
        } catch (RuntimeException e) {
            throw new MatchException(e.getMessage());
        }
        broadcast(room, room.nameOf(player) + " declined the draw offer.");
        save(room);
    }

    /** A bot team accepts a draw offer when its position is clearly worse (material down by 3 or more). */
    private void botsConsiderDraw(MatchRoom room, Color offeredBy) {
        Color other = offeredBy.opposite();
        UUID bot = null;
        for (UUID u : room.match.team(other)) {
            if (room.isBot(u)) bot = u;
        }
        if (bot == null || room.humans().stream().anyMatch(u -> room.match.colorOf(u).orElse(null) == other)) return;
        int balance = materialBalance(room.match.game().position(), other);
        if (balance <= -3) {
            try {
                room.match.acceptDraw(bot);
                cancelBot(room);
                broadcast(room, room.nameOf(bot) + " accepts the draw.\n" + resultText(room));
                afterChange(room);
            } catch (RuntimeException ignored) {
                // not possible right now; the offer simply stays open
            }
        } else {
            room.match.declineDraw(bot);
            broadcast(room, room.nameOf(bot) + " declines the draw.");
        }
    }

    private static int materialBalance(Position pos, Color side) {
        int[] val = {1, 3, 3, 5, 9, 0};
        int sum = 0;
        for (int sq = 0; sq < 64; sq++) {
            var p = pos.pieceAt(sq);
            if (p == null) continue;
            sum += (p.color() == side ? 1 : -1) * val[p.type().ordinal()];
        }
        return sum;
    }

    /** Removes someone from a match (they left, or the host kicked them). */
    public void removePlayer(MatchRoom room, UUID player, String reason) {
        removePlayerWithMessage(room, player, room.nameOf(player) + " " + reason + ".");
    }

    /**
     * Same, but the whole announcement is given (a bot's own wording, for example). The removed player is told
     * too, because the normal broadcast only reaches the people who are still in the match.
     */
    public void removePlayerWithMessage(MatchRoom room, UUID player, String message) {
        boolean forfeited = room.match.removePlayer(player);
        room.names.remove(player);
        room.bots.remove(player);
        room.botProfiles.remove(player);
        say(player, message);
        broadcast(room, message);
        if (forfeited) {
            cancelBot(room);
            broadcast(room, resultText(room));
        }
        if (room.host != null && room.host.equals(player)) {
            List<UUID> humans = room.humans();
            room.host = humans.isEmpty() ? null : humans.get(0);
            if (room.host != null) broadcast(room, room.nameOf(room.host) + " is now the host.");
        }
        if (room.humans().isEmpty()) {
            disband(room);
            return;
        }
        afterChange(room);
    }

    /** Deletes the match and takes the board down, restoring the original blocks. */
    public void disband(MatchRoom room) {
        if (botService != null) botService.roomClosed(room);
        clearButtons(room);
        if (room.match.phase() != ChessMatch.Phase.FINISHED) archive(room);
        cancelBot(room);
        rooms.remove(room.number);
        try {
            Files.deleteIfExists(file(room.number));
        } catch (IOException e) {
            System.err.println("[chess] could not delete match file: " + e);
        }
        room.board.setMatch(null);
        try {
            boards.remove(server, room.board);
        } catch (BoardManager.BoardException e) {
            System.err.println("[chess] could not remove board " + room.board.id + ": " + e.getMessage());
        }
    }

    /** Called by the builder command that removes a board: drops the match without touching the board again. */
    public void forgetBoard(int boardId) {
        MatchRoom room = rooms.remove(boardId);
        if (room == null) return;
        if (room.match.phase() != ChessMatch.Phase.FINISHED) archive(room);
        cancelBot(room);
        if (botService != null) botService.roomClosed(room);
        broadcast(room, room.label() + " was closed because its board was removed.");
        room.board.setMatch(null);
        try {
            Files.deleteIfExists(file(boardId));
        } catch (IOException e) {
            System.err.println("[chess] could not delete match file: " + e);
        }
    }

    // ---------------------------------------------------------------- moves

    /** Plays a move for a player or bot, redraws the board, announces it and wakes the next bot. */
    public MoveRecord applyMove(MatchRoom room, UUID player, int from, int to, PieceType promotion) {
        // Every move (command, click, promotion menu, bot) comes through here, so every move presses the clock.
        // A move that arrives a moment after the flag fell is refused and the game ends on time instead.
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        // ChatGPT: may falsely call a legal move illegal; nothing is played and the player must choose another move.
        if (botService != null) {
            String refused = botService.falseIllegalCall(room, player, from, to);
            if (refused != null) throw new TurnException(refused);
        }
        MoveRecord rec = room.match.play(player, from, to, promotion, nowMs());
        com.yourname.chess.bots.BotProfile mover = profileOf(room, player);
        if (mover != null && mover.has(com.yourname.chess.bots.Abilities.CAPTURE_BOOM) && (rec.captured() != null || rec.enPassant())) {
            boom(room, to, false); // Creeper: a blast of particles on every capture it makes (visual only)
        }
        if (mover != null && mover.has(com.yourname.chess.bots.Abilities.SONIC_BOOM) && (rec.captured() != null || rec.enPassant())) {
            try { // Warden: a sonic boom on every capture it makes (visual only)
                ServerLevel level = BoardManager.levelOf(server, room.board);
                if (level != null) com.yourname.chess.mc.bots.BotFx.sonicBoom(level, room.board, to);
            } catch (RuntimeException ex) {
                System.err.println("[chess] sonic boom effect failed: " + ex);
            }
        }
        if (mover != null && mover.has(com.yourname.chess.bots.Abilities.ARROW_SHOT) && (rec.captured() != null || rec.enPassant())) {
            try { // Skeleton: an arrow on every capture, a sniper shot now and then when it takes a queen (visual only)
                ServerLevel level = BoardManager.levelOf(server, room.board);
                boolean sniper = rec.captured() != null && rec.captured().type() == PieceType.QUEEN && mover.has(com.yourname.chess.bots.Abilities.SNIPER)
                        && java.util.concurrent.ThreadLocalRandom.current().nextDouble() < mover.sniperChance();
                if (level != null) com.yourname.chess.mc.bots.BotFx.arrowShot(level, room.board, to, sniper);
            } catch (RuntimeException ex) {
                System.err.println("[chess] arrow effect failed: " + ex);
            }
        }

        if (room.match.mode() == com.yourname.chess.engine.GameMode.ATOMIC && (rec.captured() != null || rec.enPassant())) {
            // Atomic: every capture explodes. A big blast on the capture square, small ones on the other squares that were emptied.
            boom(room, to, true);
            for (int sq : room.match.game().lastBlast()) {
                if (sq != to) boom(room, sq, false);
            }
        }

        // No "X played Y" or "Z to move" chat any more (the board, highlights and action bar show it).
        // The move list is offered once, when the game ends (see afterChange).
        if (room.match.phase() == ChessMatch.Phase.FINISHED) {
            broadcast(room, resultText(room));
        }
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        // The redraw in afterChange shows this move as a flight of block displays when it can (see PieceAnimator).
        com.yourname.chess.mc.board.PieceAnimator.register(room.board, rec.move(), rec.castling(), rec.enPassant());
        afterChange(room);
        return rec;
    }

    /** True while the player is up at their board (so the Crazy House pocket items may go in their hotbar). */
    public boolean isUpAtBoard(UUID player) {
        return flight.isUp(player);
    }

    /** Crazy House: a player drops a piece from their pocket instead of moving. Same clock and redraw as a move. */
    public MoveRecord applyCrazyDrop(MatchRoom room, UUID player, PieceType piece, int square) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        MoveRecord rec = room.match.crazyDrop(player, piece, square, nowMs());
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        afterChange(room);
        return rec;
    }

    /** A bot ability places a piece instead of moving (Creative Mode). Same clock, redraw and bot wake-up as a move. */
    public MoveRecord applyDrop(MatchRoom room, UUID player, PieceType piece, int square) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        MoveRecord rec = room.match.drop(player, piece, square, nowMs());
        broadcast(room, room.nameOf(player) + " used Creative Mode and placed a pawn on "
                + com.yourname.chess.engine.Squares.name(square) + ".");
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        afterChange(room);
        return rec;
    }

    /** ChatGPT's Summon: a piece is conjured on a square (an enemy piece there is taken) instead of a move. Same clock, redraw and bot wake-up as a move. */
    public MoveRecord applySummon(MatchRoom room, UUID player, PieceType piece, int square) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        MoveRecord rec = room.match.summon(player, piece, square, nowMs());
        broadcast(room, room.nameOf(player) + " summoned a " + piece.name().toLowerCase(java.util.Locale.ROOT) + " on "
                + com.yourname.chess.engine.Squares.name(square)
                + (rec.captured() != null ? " and took the " + rec.captured().type().name().toLowerCase(java.util.Locale.ROOT) : "") + ".");
        try {
            ServerLevel level = BoardManager.levelOf(server, room.board);
            if (level != null) com.yourname.chess.mc.bots.BotFx.summon(level, room.board, square);
        } catch (RuntimeException ex) {
            System.err.println("[chess] summon effect failed: " + ex);
        }
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        afterChange(room);
        return rec;
    }

    // ---------------------------------------------------------------- trading (Villager)

    /**
     * Rolls the Villager's trade offer for this turn (see {@link com.yourname.chess.engine.bot.Trade#decide}); returns true when an
     * offer was made, so the bot does not move yet. At most {@code Trade.MAX_OFFERS} per game, one roll per position, none when his
     * own clock is nearly out (it keeps running while the player decides).
     */
    private boolean maybeOfferTrade(MatchRoom room, UUID botId, com.yourname.chess.bots.BotProfile profile, Color color) {
        if (room.humans().isEmpty()) return false;
        Game game = room.match.game();
        int ply = game.history().size();
        int[] st = tradeState.computeIfAbsent(room.number, k -> new int[]{-1, 0, -1});
        if (st[0] > ply || st[2] > ply) { // the room's game was restarted
            st[0] = -1;
            st[1] = 0;
            st[2] = -1;
        }
        if (st[2] == ply || st[1] >= com.yourname.chess.engine.bot.Trade.MAX_OFFERS) return false;
        st[2] = ply; // one roll per position, however often scheduleBot runs
        if (room.match.clock() != null && room.match.remainingMs(color, nowMs()) < TRADE_MIN_CLOCK_MS) return false;
        Optional<Move> offer = com.yourname.chess.engine.bot.Trade.decide(game, color, profile.tradeChance(),
                profile.tradeMinMoves(), java.util.concurrent.ThreadLocalRandom.current());
        if (offer.isEmpty()) return false;
        st[0] = ply;
        st[1]++;
        String text = com.yourname.chess.engine.bot.Trade.describe(game.position(), offer.get());
        tradeOffers.put(room.number, new TradeOffer(botId, offer.get(), ply, server.getTickCount() + TRADE_OFFER_TICKS));
        if (botService != null) botService.say(room, profile, "Trade? " + text + ".");
        MutableComponent accept = Component.literal("[Accept]").withStyle(Style.EMPTY.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/chess trade accept")));
        MutableComponent decline = Component.literal("[Decline]").withStyle(Style.EMPTY.withColor(ChatFormatting.RED).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand("/chess trade decline")));
        broadcast(room, Component.literal("Trade offer: both of those pieces leave the board. ").withStyle(ChatFormatting.GRAY)
                .append(accept).append(Component.literal(" ")).append(decline)
                .append(Component.literal(" (or /chess trade accept | decline, 20 seconds)").withStyle(ChatFormatting.GRAY)));
        return true;
    }

    /** The player answers the Villager's trade offer: accepted it is played as his move, declined he plays a normal move. */
    public void answerTrade(MatchRoom room, UUID player, boolean accept) throws MatchException {
        TradeOffer offer = tradeOffers.get(room.number);
        if (offer == null) throw new MatchException("There is no trade offer to answer.");
        if (!room.humans().contains(player)) throw new MatchException("You are not in this match.");
        tradeOffers.remove(room.number);
        boolean valid = room.match.phase() == ChessMatch.Phase.ACTIVE && !room.match.isPaused()
                && room.match.game().history().size() == offer.ply();
        if (!valid) {
            scheduleBot(room);
            throw new MatchException("That offer is no longer valid.");
        }
        if (!accept) {
            broadcast(room, room.nameOf(player) + " declined the trade.");
            scheduleBot(room);
            return;
        }
        try {
            applyTrade(room, offer.botId(), offer.move());
        } catch (RuntimeException ex) {
            System.err.println("[chess] trade " + offer.move().toUci() + " was rejected: " + ex);
            broadcast(room, "The trade fell through.");
            scheduleBot(room);
        }
    }

    /** Every tick: an unanswered offer runs out after 20 seconds (counts as a decline); offers of a finished or changed game are dropped. */
    private void tickTrades() {
        if (tradeOffers.isEmpty()) return;
        for (Map.Entry<Integer, TradeOffer> e : new ArrayList<>(tradeOffers.entrySet())) {
            MatchRoom room = rooms.get(e.getKey());
            TradeOffer o = e.getValue();
            if (room == null || room.match.phase() != ChessMatch.Phase.ACTIVE || room.match.game().history().size() != o.ply()) {
                tradeOffers.remove(e.getKey());
                continue;
            }
            if (room.match.isPaused()) { // the offer waits while the match is paused
                tradeOffers.put(e.getKey(), new TradeOffer(o.botId(), o.move(), o.ply(), o.expiresTick() + 1));
                continue;
            }
            if (server.getTickCount() >= o.expiresTick()) {
                tradeOffers.remove(e.getKey());
                broadcast(room, "The trade offer ran out. It counts as declined.");
                scheduleBot(room);
            }
        }
    }

    /**
     * The Villager's accepted trade: the player's piece and the pieces he offers leave the board instead of a move. Same clock, redraw
     * and bot wake-up as the other abilities; the effect is happy-villager particles and the vanilla trade sound (no resources).
     */
    public MoveRecord applyTrade(MatchRoom room, UUID player, Move move) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        Position before = room.match.game().position();
        MoveRecord rec = room.match.trade(player, move, nowMs());
        broadcast(room, "Trade accepted. " + com.yourname.chess.engine.bot.Trade.done(before, move));
        try {
            ServerLevel level = BoardManager.levelOf(server, room.board);
            if (level != null) {
                List<Integer> squares = new ArrayList<>();
                squares.add(move.from());
                squares.addAll(move.tradeOwn());
                com.yourname.chess.mc.bots.BotFx.tradePoof(level, room.board, squares);
            }
        } catch (RuntimeException ex) {
            System.err.println("[chess] trade effect failed: " + ex);
        }
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        afterChange(room);
        return rec;
    }

    /** Visual explosion on a square; never touches blocks or players, and never breaks a move if the level is missing. */
    private void boom(MatchRoom room, int square, boolean big) {
        try {
            ServerLevel level = BoardManager.levelOf(server, room.board);
            if (level != null) com.yourname.chess.mc.bots.BotFx.boom(level, room.board, square, big);
        } catch (RuntimeException ex) {
            System.err.println("[chess] explosion effect failed: " + ex);
        }
    }

    /** Creeper's Explosion: an enemy piece is blown up instead of a move. Same clock, redraw and bot wake-up as a move. */
    public MoveRecord applyExplosion(MatchRoom room, UUID player, int square) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        MoveRecord rec = room.match.explode(player, square, nowMs());
        broadcast(room, room.nameOf(player) + " used Explosion and blew up the " + rec.piece().name().toLowerCase(java.util.Locale.ROOT)
                + " on " + com.yourname.chess.engine.Squares.name(square) + ".");
        boom(room, square, true);
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        afterChange(room);
        return rec;
    }

    /**
     * Enderman's Teleport: one piece jumps to an empty square instead of a move. Same clock, redraw and bot wake-up as a move;
     * the portal effect is particles and a vanilla sound only (no body, no resources).
     */
    public MoveRecord applyTeleport(MatchRoom room, UUID player, int from, int to) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        MoveRecord rec = room.match.teleport(player, from, to, nowMs());
        broadcast(room, room.nameOf(player) + " used Teleport: the " + rec.piece().name().toLowerCase(java.util.Locale.ROOT)
                + " on " + com.yourname.chess.engine.Squares.name(from) + " jumped to "
                + com.yourname.chess.engine.Squares.name(to) + ".");
        try {
            ServerLevel level = BoardManager.levelOf(server, room.board);
            if (level != null) com.yourname.chess.mc.bots.BotFx.teleportPoof(level, room.board, from, to);
        } catch (RuntimeException ex) {
            System.err.println("[chess] teleport effect failed: " + ex);
        }
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        afterChange(room);
        return rec;
    }

    /**
     * Marloww's illegal move: one piece goes where chess does not allow, possibly onto one of his own pieces. Same clock, redraw
     * and bot wake-up as a move; the effect is particles and a vanilla sound only (no body, no resources). A king is never taken
     * (Position.canPlayIllegal), so the game goes on or ends by an ordinary checkmate.
     */
    public MoveRecord applyIllegal(MatchRoom room, UUID player, int from, int to) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        MoveRecord rec = room.match.illegalMove(player, from, to, nowMs());
        String what = "the " + rec.piece().name().toLowerCase(java.util.Locale.ROOT) + " on "
                + com.yourname.chess.engine.Squares.name(from) + " went to " + com.yourname.chess.engine.Squares.name(to);
        if (rec.captured() != null) {
            what += rec.captured().color() == rec.mover()
                    ? " and took his own " + rec.captured().type().name().toLowerCase(java.util.Locale.ROOT)
                    : " and took the " + rec.captured().type().name().toLowerCase(java.util.Locale.ROOT);
        }
        broadcast(room, room.nameOf(player) + " played an illegal move: " + what + ".");
        try {
            ServerLevel level = BoardManager.levelOf(server, room.board);
            if (level != null) com.yourname.chess.mc.bots.BotFx.glitch(level, room.board, from, to);
        } catch (RuntimeException ex) {
            System.err.println("[chess] illegal move effect failed: " + ex);
        }
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, rec);
        if (botService != null) botService.onMove(room, rec);
        afterChange(room);
        return rec;
    }

    /** Dream's Manhunt Escape: two king moves in one turn. The board is redrawn once, from the final position. */
    public MoveRecord applyEscape(MatchRoom room, UUID player, Move first, Move second) {
        Optional<Color> flagged = room.match.checkTimeout(nowMs());
        if (flagged.isPresent()) {
            announceTimeout(room, flagged.get());
            throw new TurnException("Your time has run out.");
        }
        List<MoveRecord> made = room.match.doubleKingMove(player, first, second, nowMs());
        MoveRecord last = made.get(made.size() - 1);
        StringBuilder sb = new StringBuilder(room.nameOf(player) + " used Manhunt Escape and moved the king twice (");
        sb.append(made.get(0).san());
        if (made.size() == 3) sb.append(", ").append(last.san());
        broadcast(room, sb.append(").").toString());
        if (room.match.phase() == ChessMatch.Phase.FINISHED) broadcast(room, resultText(room));
        com.yourname.chess.mc.fx.ChessFx.moved(server, room, last);
        if (botService != null) botService.onMove(room, last);
        afterChange(room);
        return last;
    }

    public String turnLine(MatchRoom room) {
        return room.match.currentTurn()
                .map(t -> room.nameOf(t.player()) + " (" + colourName(t.color()) + ") to move.")
                .orElse("");
    }

    public String resultText(MatchRoom room) {
        Game g = room.match.game();
        String win = g.winner() == null ? "" : colourName(g.winner()) + " (" + room.teamNames(g.winner()) + ")";
        return switch (g.status()) {
            case CHECKMATE -> "Checkmate! " + win + " wins.";
            case RESIGNED -> "Resignation. " + win + " wins.";
            case STALEMATE -> "Stalemate. The game is a draw.";
            case DRAW_FIFTY_MOVE -> "Draw by the fifty-move rule.";
            case DRAW_THREEFOLD -> "Draw by threefold repetition.";
            case DRAW_INSUFFICIENT_MATERIAL -> "Draw: not enough material to checkmate.";
            case DRAW_AGREED -> "Draw by agreement.";
            case TIMEOUT -> "Out of time! " + win + " wins on time.";
            case DRAW_TIMEOUT_INSUFFICIENT -> "Out of time, but the other side cannot checkmate. The game is a draw.";
            case NO_MOVES_WIN -> "No pieces or moves left! " + win + " wins.";
            case KING_EXPLODED -> "BOOM! The king was blown up. " + win + " wins.";
            case ABORTED -> "The match was ended without a result.";
            case ONGOING -> "";
        };
    }

    // ---------------------------------------------------------------- rematch and leave buttons

    private List<UUID> onlineHumans(MatchRoom room) {
        List<UUID> out = new ArrayList<>();
        for (UUID u : room.humans()) if (server.getPlayerList().getPlayer(u) != null) out.add(u);
        return out;
    }

    private boolean bothTeamsHavePlayers(MatchRoom room) {
        return !room.match.team(Color.WHITE).isEmpty() && !room.match.team(Color.BLACK).isEmpty();
    }

    /** Hands every online human the Rematch and Leave items when a game ends. */
    private void giveButtons(MatchRoom room) {
        room.rematchVotes.clear();
        boolean canRematch = bothTeamsHavePlayers(room);
        for (UUID u : onlineHumans(room)) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) Buttons.give(p, canRematch);
        }
    }

    private void clearButtons(MatchRoom room) {
        for (UUID u : onlineHumans(room)) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) Buttons.clear(p);
        }
    }

    /** Takes buttons away from anyone who is no longer in a finished match (new game, left, board cleared). */
    private void sweepButtons() {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!Buttons.hasAny(p)) continue;
            Optional<MatchRoom> r = roomOf(p.getUUID());
            if (r.isEmpty() || r.get().match.phase() != ChessMatch.Phase.FINISHED) Buttons.clear(p);
        }
    }

    /** A player right-clicked a Rematch (true) or Leave (false) item. */
    public void pressButton(ServerPlayer player, boolean rematch) {
        Optional<MatchRoom> found = roomOf(player.getUUID());
        if (found.isEmpty() || found.get().match.phase() != ChessMatch.Phase.FINISHED) {
            Buttons.clear(player);
            player.sendSystemMessage(Component.literal("That button is no longer active.").withStyle(ChatFormatting.GRAY));
            return;
        }
        MatchRoom room = found.get();
        if (rematch) requestRematch(room, player);
        else leaveAfterGame(room, player);
    }

    private void requestRematch(MatchRoom room, ServerPlayer player) {
        UUID id = player.getUUID();
        if (!bothTeamsHavePlayers(room)) {
            Buttons.clear(player);
            give(player, "Nobody is left to play against. Use the Leave item when you are done.");
            return;
        }
        if (!room.rematchVotes.add(id)) {
            give(player, "You already asked for a rematch. Waiting for the others.");
            return;
        }
        if (!room.keepBoard) room.cleanupTick = server.getTickCount() + CLEANUP_TICKS; // more time to decide
        broadcast(room, room.nameOf(id) + " wants a rematch (" + room.rematchVotes.size() + "/"
                + onlineHumans(room).size() + ").");
        checkRematch(room);
    }

    private void give(ServerPlayer player, String message) {
        player.sendSystemMessage(Component.literal(message).withStyle(ChatFormatting.GRAY));
    }

    private void leaveAfterGame(MatchRoom room, ServerPlayer player) {
        UUID id = player.getUUID();
        Buttons.clear(player);
        room.rematchVotes.remove(id);
        removePlayer(room, id, "left " + room.label()); // removes the board too if nobody human is left
        give(player, "You left " + room.label() + ".");
        if (rooms.containsKey(room.number)) checkRematch(room); // the others may all have asked already
    }

    /** Starts the rematch once every online human has asked for one (bots always agree). */
    private void checkRematch(MatchRoom room) {
        if (room.match.phase() != ChessMatch.Phase.FINISHED || !bothTeamsHavePlayers(room)) return;
        List<UUID> online = onlineHumans(room);
        if (online.isEmpty()) return;
        for (UUID u : online) if (!room.rematchVotes.contains(u)) return;
        startRematch(room);
    }

    /** New game, same people and bots, colours swapped. */
    private void startRematch(MatchRoom room) {
        cancelBot(room);
        List<UUID> white = new ArrayList<>(room.match.team(Color.WHITE));
        List<UUID> black = new ArrayList<>(room.match.team(Color.BLACK));
        room.match.reset();
        for (UUID u : white) room.match.switchTeam(u); // white side becomes black
        for (UUID u : black) room.match.switchTeam(u); // black side becomes white
        room.rematchVotes.clear();
        clearButtons(room);
        try {
            start(room);
        } catch (MatchException e) {
            broadcast(room, "The rematch could not start: " + e.getMessage());
            afterChange(room);
        }
    }

    // ---------------------------------------------------------------- game history

    public HistoryStore history() {
        return history;
    }

    /** While a game runs, remember everybody who plays it (they may leave before it ends). */
    private void noteParticipants(MatchRoom room) {
        if (room.match.phase() != ChessMatch.Phase.ACTIVE) return;
        for (Color c : Color.values()) {
            for (UUID u : room.match.team(c)) room.participants.put(u, c);
        }
    }

    /** Saves the game in the permanent history (staff can look it up with /chess history). Skips games with no moves. */
    private void archive(MatchRoom room) {
        Game g = room.match.game();
        if (g.history().isEmpty()) return;
        for (Color c : Color.values()) {
            for (UUID u : room.match.team(c)) room.participants.putIfAbsent(u, c);
        }
        GameRecord r = new GameRecord();
        r.endedAtMillis = System.currentTimeMillis();
        r.matchNumber = room.number;
        room.participants.forEach((u, c) -> {
            Integer elo = room.bots.get(u);
            r.side(c).add(new GameRecord.Player(room.nameOf(u), elo != null ? null : u.toString(), elo != null ? elo : 0));
        });
        r.timeControl = room.match.timeControl().isUnlimited() ? null : room.match.timeControl().pgnTag();
        r.startFen = g.startFen();
        r.mode = g.mode() == com.yourname.chess.engine.GameMode.STANDARD ? null : g.mode().id();
        r.moves = g.historyUci();
        r.status = g.status().name();
        r.winner = g.winner() == null ? null : g.winner().name();
        history.add(r);
    }

    // ---------------------------------------------------------------- redraw, save, bots

    /** After any change: show the position on the board, save everything, and wake a bot if it is its turn. */
    public void afterChange(MatchRoom room) {
        room.match.syncClock(nowMs()); // runs only while the match is active and not paused; stops when it ends
        noteParticipants(room);
        ServerLevel level = BoardManager.levelOf(server, room.board);
        if (level != null) {
            List<String> warnings = PieceRenderer.sync(level, room.board, room.match.game().position(), store);
            warnings.forEach(w -> System.out.println("[chess] board " + room.board.id + ": " + w));
        }
        boards.save(room.board);
        updateCleanup(room);
        save(room);
        // Result sound and title: once, when the match has just finished (re-armed when it is played again).
        if (room.match.phase() == ChessMatch.Phase.FINISHED) {
            if (!room.resultFxDone) {
                room.resultFxDone = true;
                com.yourname.chess.mc.fx.ChessFx.finished(server, room);
                archive(room);
                if (!room.match.game().history().isEmpty()) broadcast(room, moveListMessage(room));
                // A hostile bot's stalemate sequence removes the players itself: no rematch or leave buttons then.
                boolean wrath = botService != null && botService.onFinished(room);
                if (!wrath) giveButtons(room);
            }
        } else {
            room.resultFxDone = false;
        }
        scheduleBot(room);
        schedulePonder(room);
    }

    /** Arms the delayed take-down when a match finishes, and disarms it when it is reset or restarted. */
    private void updateCleanup(MatchRoom room) {
        if (room.match.phase() == ChessMatch.Phase.FINISHED) {
            if (room.cleanupTick < 0 && !room.keepBoard) {
                room.cleanupTick = server.getTickCount() + CLEANUP_TICKS;
                broadcast(room, "The board will be cleared in " + (CLEANUP_TICKS / 20)
                        + " seconds. /chess keep stops that, /chess reset plays again.");
            }
        } else {
            room.cleanupTick = -1;
            room.keepBoard = false;
        }
    }

    /** /chess keep: stop the automatic clean-up of a finished match. */
    public void keep(MatchRoom room) throws MatchException {
        if (room.match.phase() != ChessMatch.Phase.FINISHED) {
            throw new MatchException("The match is not finished yet.");
        }
        room.keepBoard = true;
        room.cleanupTick = -1;
        broadcast(room, "The board will stay until someone uses /chess remove.");
        save(room);
    }

    private void tickCleanup() {
        long now = server.getTickCount();
        List<MatchRoom> due = new ArrayList<>();
        for (MatchRoom room : rooms.values()) {
            if (room.cleanupTick < 0) continue;
            long left = room.cleanupTick - now;
            if (left <= 0) {
                due.add(room);
            } else if (left == 600 || left == 200) {
                broadcast(room, "The board will be cleared in " + (left / 20) + " seconds. /chess keep stops that.");
            }
        }
        for (MatchRoom room : due) {
            broadcast(room, room.label() + " is being cleared.");
            disband(room);
        }
    }

    private void cancelBot(MatchRoom room) {
        Pending p = pending.remove(room.number);
        if (p != null) p.future().cancel(true);
        tradeOffers.remove(room.number); // an unanswered trade offer ends with the game, a reset or a resignation
        stopThinking(room);
    }

    /** Ends every calculation of this room's bots at once (move searches and thinking on the player's turn). */
    private void stopThinking(MatchRoom room) {
        for (UUID bot : room.bots.keySet()) {
            BotThinker t = thinkers.remove(bot);
            if (t != null) t.stop();
        }
    }

    private BotThinker thinkerFor(MatchRoom room, UUID botId, com.yourname.chess.bots.BotProfile profile) {
        return thinkers.computeIfAbsent(botId, id -> {
            ChessBot bot = new ChessBot(BotLevel.forElo(room.bots.get(botId)), new Random());
            if (profile != null) {
                bot.withPolicy(profile.movePolicy());
                if (profile.has(com.yourname.chess.bots.Abilities.CLUTCH)) bot.withClutch(profile.clutchChance());
                com.yourname.chess.engine.bot.RootBias style =
                        com.yourname.chess.engine.bot.RootBias.of(profile.rookBonusCp(), profile.pawnCaptureBonusCp(), profile.rangedBonusCp());
                if (style != null) bot.withBias(style);
            }
            return new BotThinker(bot, executor, ponderPool);
        });
    }

    private com.yourname.chess.bots.BotProfile profileOf(MatchRoom room, UUID botId) {
        return room.botProfiles.containsKey(botId) && botService != null
                ? botService.roster().get(room.botProfiles.get(botId)).map(e -> e.profile()).orElse(null) : null;
    }

    /**
     * While a human is deciding and a bot moves right after them, that bot works out its replies to the human's
     * likely moves (see {@link BotThinker}). Never for a bot whose profile says it does not calculate, never while
     * the match is paused or over, and never when a bot is itself on move (its own search is running).
     */
    private void schedulePonder(MatchRoom room) {
        if (room.bots.isEmpty()) return;
        Optional<ChessMatch.Turn> turn = room.match.phase() == ChessMatch.Phase.ACTIVE && !room.match.isPaused()
                ? room.match.currentTurn() : Optional.empty();
        UUID next = null;
        if (turn.isPresent() && !room.isBot(turn.get().player())) {
            List<ChessMatch.Turn> upcoming = room.match.upcomingTurns(2);
            if (upcoming.size() == 2 && room.isBot(upcoming.get(1).player())) next = upcoming.get(1).player();
        }
        for (UUID bot : new ArrayList<>(room.bots.keySet())) {
            if (!bot.equals(next)) {
                BotThinker t = thinkers.get(bot);
                if (t != null) t.stopPonder();
            }
        }
        if (next == null) return;
        com.yourname.chess.bots.BotProfile profile = profileOf(room, next);
        if (profile != null && !profile.calculates()) return;
        Game g = room.match.game();
        thinkerFor(room, next, profile).ponder(g.startFen(), new ArrayList<>(g.historyUci()));
    }

    /** Starts a background search if the player to move is a bot. */
    public void scheduleBot(MatchRoom room) {
        if (pending.containsKey(room.number)) return;
        if (tradeOffers.containsKey(room.number)) return; // waiting for the player to answer a trade offer
        if (room.match.phase() != ChessMatch.Phase.ACTIVE || room.match.isPaused()) return;
        Optional<ChessMatch.Turn> turn = room.match.currentTurn();
        if (turn.isEmpty() || !room.isBot(turn.get().player())) return;

        UUID botId = turn.get().player();
        com.yourname.chess.bots.BotProfile profile = profileOf(room, botId);
        // The thinker works on its own copies (start FEN + move list), never on live game objects. It reuses what
        // it prepared while the player was deciding and limits the calculating to 5 seconds from now, or to the
        // time left on the bot's own clock if that is less (ChessBot.limitMs takes the smaller one).
        Game game = room.match.game();
        // Trading (Villager): instead of moving he may offer the player a trade. The offer is a chat line with two buttons; the move
        // is made only if the player accepts (answerTrade). If not, scheduleBot runs again and he plays a normal move.
        if (profile != null && profile.has(com.yourname.chess.bots.Abilities.TRADING)
                && maybeOfferTrade(room, botId, profile, turn.get().color())) return;
        long ownClock = ChessBot.NO_CLOCK;
        int delay = BOT_MOVE_DELAY_TICKS;
        if (room.match.clock() != null) {
            long left = room.match.remainingMs(turn.get().color(), nowMs());
            ownClock = Math.max(50, left - BOT_CLOCK_MARGIN_MS);
            if (left < BOT_NO_DELAY_BELOW_MS) delay = 0; // short of time: no show-off delay
        }
        // Speedrun (Dream, while losing): the show-off delay shrinks move after move. Only the delay: the search is untouched.
        if (botService != null) delay = botService.speedrunDelay(botId, delay);
        // A personality pause (Grandma, Tryhard, Intern, AFK) is only waiting: it is added to the delay below and never
        // touches the search. It is cut short by the bot's clock, except for an AFK bot that goes AFK on purpose.
        long pauseMs = profile == null ? 0 : profile.pause().decide(java.util.concurrent.ThreadLocalRandom.current(),
                room.match.clock() == null ? -1 : room.match.remainingMs(turn.get().color(), nowMs()));
        long pauseTicks = pauseMs >= com.yourname.chess.bots.ThinkPause.NEVER ? Long.MAX_VALUE / 4 : pauseMs / 50;
        // Creative Mode (Notch): once per game the bot may place a pawn instead of moving. The legality is Position.canDrop;
        // "once" is read from the game history. A drop skips the search and goes through the same pending/tick path.
        Future<Move> future = null;
        // Illegal moves (Marloww): every turn an illegal move, or a normal king move. No search. If he has neither (never in practice),
        // the future stays null and his fallback policy (a random legal move) keeps the match from getting stuck.
        if (profile != null && profile.has(com.yourname.chess.bots.Abilities.ILLEGAL_MOVES)) {
            future = com.yourname.chess.engine.bot.IllegalPlay.decide(game, turn.get().color(), profile.illegalKingChance(),
                    profile.illegalBestChance(), java.util.concurrent.ThreadLocalRandom.current())
                    .<Future<Move>>map(java.util.concurrent.CompletableFuture::completedFuture).orElse(null);
        }
        // Summoning (ChatGPT): the more the opponent is winning (advantage bar), the likelier a replacement piece is conjured instead of a
        // move. Position.canSummon checks it, ChatGptCheat.MAX_SUMMONS caps it. Otherwise his fading-memory policy plays the move.
        if (future == null && profile != null && profile.has(com.yourname.chess.bots.Abilities.SUMMONING)) {
            future = com.yourname.chess.engine.bot.ChatGptCheat.decide(game, turn.get().color(),
                    java.util.concurrent.ThreadLocalRandom.current())
                    .<Future<Move>>map(java.util.concurrent.CompletableFuture::completedFuture).orElse(null);
        }
        if (future == null && profile != null && profile.has(com.yourname.chess.bots.Abilities.CREATIVE_MODE)) {
            future = com.yourname.chess.engine.bot.CreativeMode.decide(game, turn.get().color(), profile.creativeChance(),
                    profile.creativeMinMoves(), java.util.concurrent.ThreadLocalRandom.current())
                    .<Future<Move>>map(java.util.concurrent.CompletableFuture::completedFuture).orElse(null);
        }
        // Teleport (Enderman): once per game one piece jumps to an empty square instead of a move (Position.canTeleport checks it).
        if (future == null && profile != null && profile.has(com.yourname.chess.bots.Abilities.TELEPORT)) {
            future = com.yourname.chess.engine.bot.Teleport.decide(game, turn.get().color(), profile.teleportChance(),
                    profile.teleportMinMoves(), java.util.concurrent.ThreadLocalRandom.current())
                    .<Future<Move>>map(java.util.concurrent.CompletableFuture::completedFuture).orElse(null);
        }
        // Explosion (Creeper): once per game an enemy piece next to one of its own is blown up instead of a move (Position.canExplode checks it).
        if (future == null && profile != null && profile.has(com.yourname.chess.bots.Abilities.EXPLOSION)) {
            future = com.yourname.chess.engine.bot.Explosion.decide(game, turn.get().color(), profile.explosionChance(),
                    profile.explosionMinMoves(), java.util.concurrent.ThreadLocalRandom.current())
                    .<Future<Move>>map(java.util.concurrent.CompletableFuture::completedFuture).orElse(null);
        }
        // Manhunt Escape (Dream): once per game, while in check, two king moves in one turn (Game.doubleKingMove checks both).
        Move second = null;
        if (future == null && profile != null && profile.has(com.yourname.chess.bots.Abilities.MANHUNT_ESCAPE)) {
            var escape = com.yourname.chess.engine.bot.ManhuntEscape.decide(game, turn.get().color(), profile.escapeChance(),
                    java.util.concurrent.ThreadLocalRandom.current());
            if (escape.isPresent()) {
                future = java.util.concurrent.CompletableFuture.completedFuture(escape.get().first());
                second = escape.get().second();
            }
        }
        if (future == null) future = thinkerFor(room, botId, profile)
                .think(game.startFen(), new ArrayList<>(game.historyUci()), ownClock).future();
        pending.put(room.number, new Pending(future, game.history().size(), botId,
                server.getTickCount() + delay + pauseTicks, second));
    }

    /** Server tick: apply finished bot searches (never before the small delay, so moves are watchable). */
    public void tick() {
        tickTrades();
        tickCleanup();
        tickPresence();
        tickClocks();
        tickPremoves();
        if (server.getTickCount() % 20 == 0) sweepButtons();
        if (server.getTickCount() % 5 == 0) flight.tick(rooms.values()); // flight, leash, inventory and return trips
        if (pending.isEmpty()) return;
        long now = server.getTickCount();
        List<Map.Entry<Integer, Pending>> ready = new ArrayList<>();
        for (Map.Entry<Integer, Pending> e : pending.entrySet()) {
            if (e.getValue().future().isDone() && now >= e.getValue().earliestTick()) ready.add(e);
        }
        for (Map.Entry<Integer, Pending> e : ready) {
            pending.remove(e.getKey());
            MatchRoom room = rooms.get(e.getKey());
            Pending p = e.getValue();
            if (room == null || p.future().isCancelled()) continue;
            Optional<ChessMatch.Turn> turn = room.match.currentTurn();
            boolean stale = room.match.phase() != ChessMatch.Phase.ACTIVE || room.match.isPaused()
                    || room.match.game().history().size() != p.ply()
                    || turn.isEmpty() || !turn.get().player().equals(p.botId());
            if (stale) {
                scheduleBot(room);
                continue;
            }
            Move move;
            try {
                move = p.future().get();
            } catch (Exception ex) {
                System.err.println("[chess] bot search failed: " + ex);
                move = room.match.game().legalMoves().isEmpty() ? null : room.match.game().legalMoves().get(0);
            }
            if (move == null) continue;
            // Clutch (Dream): was this move found by the harder search? Read before the move changes the game.
            BotThinker clutchThinker = thinkers.get(p.botId());
            boolean clutched = clutchThinker != null && clutchThinker.takeClutch();
            com.yourname.chess.engine.Position before = room.match.game().position();
            try {
                if (p.second() != null) applyEscape(room, p.botId(), move, p.second());
                else if (move.isExplosion()) applyExplosion(room, p.botId(), move.to());
                else if (move.isTeleport()) applyTeleport(room, p.botId(), move.from(), move.to());
                else if (move.isIllegal()) applyIllegal(room, p.botId(), move.from(), move.to());
                else if (move.isSummon()) applySummon(room, p.botId(), move.promotion(), move.to());
                else if (move.isDrop()) applyDrop(room, p.botId(), move.promotion(), move.to());
                else {
                    applyMove(room, p.botId(), move.from(), move.to(), move.promotion());
                    if (clutched && botService != null) botService.onClutch(room, p.botId(), before, move);
                }
            } catch (RuntimeException ex) {
                System.err.println("[chess] bot move " + move.toUci() + " was rejected: " + ex);
            }
        }
    }

    // ---------------------------------------------------------------- premoves

    /**
     * Every tick: drops premoves whose match ended, was reset or no longer has the player, and plays the first queued
     * premove of a player whose turn it is (one per own turn, through {@link #applyMove} like a click). It waits while the
     * opponent's move is still being drawn. A premove that is not legal any more cancels the player's whole queue.
     */
    private void tickPremoves() {
        if (premoves.isEmpty()) return;
        for (Premoves.Key key : premoves.keys()) {
            MatchRoom room = rooms.get(key.room());
            if (room == null || room.match.phase() != ChessMatch.Phase.ACTIVE
                    || room.match.colorOf(key.player()).isEmpty()) {
                premoves.clear(key.room(), key.player());
                continue;
            }
            if (room.match.isPaused()) continue;
            Optional<ChessMatch.Turn> turn = room.match.currentTurn();
            if (turn.isEmpty() || !turn.get().player().equals(key.player())) continue;
            if (com.yourname.chess.mc.board.PieceAnimator.busy(room.board)) continue;

            Premoves.Decision d = Premoves.next(room.match.game(), premoves.queue(key.room(), key.player()));
            if (d.cancel()) {
                String why = Premoves.cancelReason(room.match.game(), premoves.queue(key.room(), key.player()));
                premoves.clear(key.room(), key.player());
                premoveMessage(key.player(), why);
                continue;
            }
            premoves.pop(key.room(), key.player());
            try {
                applyMove(room, key.player(), d.move().from(), d.move().to(), d.move().promotion());
            } catch (RuntimeException e) { // TurnException, IllegalMoveException, or a bot's refusal (ChatGPT's false illegal call)
                premoves.clear(key.room(), key.player());
                premoveMessage(key.player(), "Premove cancelled.");
            }
        }
    }

    private void premoveMessage(UUID player, String text) {
        ServerPlayer p = server.getPlayerList().getPlayer(player);
        if (p != null) Play.bar(p, text);
    }

    // ---------------------------------------------------------------- clocks

    /**
     * Every tick: start or stop each timed match's clock to match its state (a pause for an absent player stops it,
     * a resume starts it, and so does loading a saved match), and end the game when somebody's time is up.
     */
    private void tickClocks() {
        long now = nowMs();
        for (MatchRoom room : snapshot()) {
            if (room.match.clock() == null || !rooms.containsKey(room.number)) continue;
            room.match.syncClock(now);
            Optional<Color> flagged = room.match.checkTimeout(now);
            flagged.ifPresent(loser -> announceTimeout(room, loser));
        }
    }

    /** A flag has just fallen (the match already says so): tell everyone, play the result, let the bots react. */
    private void announceTimeout(MatchRoom room, Color loser) {
        cancelBot(room);
        broadcast(room, resultText(room));
        if (botService != null) botService.onTimeout(room, loser);
        afterChange(room);
    }

    /**
     * Whether the clock of the side on move is below the urgent line (20 s): the action bar then updates ten times a
     * second and shows tenths.
     */
    public boolean clockUrgent(MatchRoom room) {
        if (room.match.clock() == null || room.match.phase() != ChessMatch.Phase.ACTIVE || room.match.isPaused()) return false;
        long left = room.match.clock().msUntilFlag(nowMs());
        return left >= 0 && left < TimeControl.URGENT_MS;
    }

    /** After a restart: bots whose turn it is start thinking again. */
    public void resumeBots() {
        for (MatchRoom room : rooms.values()) {
            updateCleanup(room);
            scheduleBot(room);
            schedulePonder(room);
        }
    }

    // ---------------------------------------------------------------- disconnects and reconnects

    private boolean isOnline(UUID id) {
        return server.getPlayerList().getPlayer(id) != null;
    }

    /**
     * Every few ticks: if the player whose turn it is has gone offline, pause the match; resume it when they are
     * back; and if somebody has been waiting for them for {@link #OFFLINE_GRACE_TICKS}, remove them from the
     * match (their team's rotation skips them; a team left empty forfeits). While nobody at all is online the
     * match just waits, so a server restart never costs anyone a game. See {@link AbsenceTimer}.
     */
    private void tickPresence() {
        long now = server.getTickCount();
        if (now % 5 != 0) return;
        for (MatchRoom room : snapshot()) {
            if (!rooms.containsKey(room.number)) continue;
            ChessMatch m = room.match;

            UUID offline = null;
            if (m.phase() == ChessMatch.Phase.ACTIVE) {
                Optional<ChessMatch.Turn> turn = m.currentTurn();
                if (turn.isPresent() && !room.isBot(turn.get().player()) && !isOnline(turn.get().player())) {
                    offline = turn.get().player();
                }
            }
            boolean someoneOnline = false;
            for (UUID u : room.humans()) {
                if (isOnline(u)) {
                    someoneOnline = true;
                    break;
                }
            }
            AbsenceTimer.Status st = room.absence.update(now, offline, someoneOnline);
            UUID before = room.waitingFor;
            room.waitingFor = st.waitingFor();
            room.removalTicksLeft = st.counting() ? st.ticksLeft() : -1;

            if (st.paused() && !m.isPaused()) {
                m.setPaused(true);
                m.syncClock(nowMs()); // the clock stops at the moment of the pause
                cancelBot(room); // the search (and any preparation) stops now; resuming schedules a fresh one
                broadcast(room, room.nameOf(st.waitingFor()) + " is offline. " + room.label()
                        + " is paused until they come back"
                        + (someoneOnline ? ", or they are removed after " + (OFFLINE_GRACE_TICKS / 20) + " seconds." : "."));
                save(room);
            } else if (!st.paused() && m.isPaused()) {
                m.setPaused(false);
                m.syncClock(nowMs());
                if (m.phase() == ChessMatch.Phase.ACTIVE) {
                    boolean back = before != null && m.hasPlayer(before) && isOnline(before);
                    broadcast(room, (back ? room.nameOf(before) + " is back. " : "") + room.label() + " continues.");
                    scheduleBot(room);
                }
                save(room);
            }

            if (st.counting() && (st.ticksLeft() == 1200 || st.ticksLeft() == 600 || st.ticksLeft() == 200)) {
                broadcast(room, room.nameOf(st.waitingFor()) + " is still offline. They will be removed from "
                        + room.label() + " in " + (st.ticksLeft() / 20) + " seconds.");
            }
            if (st.expired()) {
                removePlayer(room, st.waitingFor(),
                        "was offline for " + (OFFLINE_GRACE_TICKS / 20) + " seconds and was removed from the match");
            }
        }
    }

    /** A player disconnected: tell the others in their running match. (The pause itself is done by tickPresence.) */
    public void playerLeft(UUID id) {
        premoves.clearPlayer(id);
        Optional<MatchRoom> found = roomOf(id);
        if (found.isEmpty() || found.get().match.phase() != ChessMatch.Phase.ACTIVE) return;
        MatchRoom room = found.get();
        for (UUID u : room.humans()) {
            if (!u.equals(id)) say(u, room.nameOf(id) + " disconnected.");
        }
    }

    /**
     * A player connected: keep their remembered name current, welcome them back to a running match and tell the
     * others. Labels, highlights and long reach come back by themselves through Play's tick.
     */
    public void playerJoined(ServerPlayer player) {
        UUID id = player.getUUID();
        flight.onJoin(player, rooms.values()); // a stored inventory whose match is over goes back now
        Optional<MatchRoom> found = roomOf(id);
        if (found.isEmpty()) return;
        MatchRoom room = found.get();
        String name = player.getName().getString();
        if (!name.equals(room.names.put(id, name))) save(room);
        if (room.match.phase() != ChessMatch.Phase.ACTIVE) return;
        say(id, "Welcome back to " + room.label() + ".");
        for (UUID u : room.humans()) {
            if (!u.equals(id)) say(u, name + " reconnected.");
        }
    }

    // ---------------------------------------------------------------- persistence

    private Path file(int number) {
        return dir.resolve(number + ".json");
    }

    public void save(MatchRoom room) {
        ChessMatch m = room.match;
        Data d = new Data();
        d.number = room.number;
        d.host = room.host == null ? null : room.host.toString();
        d.isPublic = room.isPublic;
        for (UUID u : m.team(Color.WHITE)) d.white.add(u.toString());
        for (UUID u : m.team(Color.BLACK)) d.black.add(u.toString());
        d.whiteCursor = m.cursor(Color.WHITE);
        d.blackCursor = m.cursor(Color.BLACK);
        d.phase = m.phase().name();
        d.paused = m.isPaused();
        d.drawOfferedBy = m.drawOfferedBy() == null ? null : m.drawOfferedBy().name();
        d.startFen = m.game().startFen();
        d.mode = m.mode().id();
        d.moves = m.game().historyUci();
        d.status = m.game().status().name();
        d.winner = m.game().winner() == null ? null : m.game().winner().name();
        d.keep = room.keepBoard;
        d.timeInitialMs = m.timeControl().initialMs();
        d.timeIncrementMs = m.timeControl().incrementMs();
        if (m.clock() != null) {
            long now = nowMs();
            d.whiteMs = m.remainingMs(Color.WHITE, now);
            d.blackMs = m.remainingMs(Color.BLACK, now);
        }
        d.cleanupAtMillis = room.cleanupTick < 0 ? 0
                : Deadlines.toEpochMillis(System.currentTimeMillis(), room.cleanupTick - server.getTickCount());
        room.names.forEach((k, v) -> d.names.put(k.toString(), v));
        room.bots.forEach((k, v) -> d.bots.put(k.toString(), v));
        room.botProfiles.forEach((k, v) -> d.botProfiles.put(k.toString(), v));
        try {
            Path tmp = dir.resolve(room.number + ".json.tmp");
            Files.writeString(tmp, GSON.toJson(d));
            try {
                Files.move(tmp, file(room.number), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file(room.number), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.err.println("[chess] could not save match " + room.number + ": " + e);
        }
    }

    private void load() {
        try (var stream = Files.list(dir)) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                String name = p.getFileName().toString();
                if (!name.endsWith(".json")) continue;
                try {
                    loadOne(p);
                } catch (IOException | RuntimeException e) {
                    System.err.println("[chess] could not load match file " + name + ": " + e);
                }
            }
        } catch (IOException e) {
            System.err.println("[chess] could not list matches: " + e);
        }
    }

    private void loadOne(Path p) throws IOException {
        Data d = GSON.fromJson(Files.readString(p), Data.class);
        Optional<Board> board = boards.get(d.number);
        if (board.isEmpty()) {
            System.err.println("[chess] match " + d.number + " has no board; deleting its file.");
            Files.deleteIfExists(p);
            return;
        }
        ChessMatch match = new ChessMatch(UUID.nameUUIDFromBytes(("chess-match-" + d.number).getBytes()));
        for (String u : d.white) match.addPlayer(UUID.fromString(u), Color.WHITE);
        for (String u : d.black) match.addPlayer(UUID.fromString(u), Color.BLACK);

        com.yourname.chess.engine.GameMode mode = com.yourname.chess.engine.GameMode.fromId(d.mode);
        Game game;
        try {
            game = Game.replay(d.startFen, mode, d.moves);
        } catch (RuntimeException e) {
            System.err.println("[chess] match " + d.number + ": saved moves could not be replayed, starting over: " + e);
            game = new Game(mode);
        }
        if (d.status != null) {
            game.restoreResult(Game.Status.valueOf(d.status), d.winner == null ? null : Color.valueOf(d.winner));
        }
        if (d.timeInitialMs > 0) match.setTimeControl(new TimeControl(d.timeInitialMs, d.timeIncrementMs));
        match.restoreState(ChessMatch.Phase.valueOf(d.phase), d.paused, d.whiteCursor, d.blackCursor, game,
                d.drawOfferedBy == null ? null : Color.valueOf(d.drawOfferedBy));
        match.restoreClock(d.whiteMs, d.blackMs); // stopped; tickClocks starts it when the match is active and not paused

        MatchRoom room = new MatchRoom(d.number, match, board.get(), d.host == null ? null : UUID.fromString(d.host));
        room.isPublic = d.isPublic;
        room.resultFxDone = match.phase() == ChessMatch.Phase.FINISHED; // a restart must not replay old results
        if (match.phase() == ChessMatch.Phase.FINISHED) {
            room.keepBoard = d.keep;
            if (!d.keep && d.cleanupAtMillis > 0) {
                room.cleanupTick = server.getTickCount()
                        + Deadlines.ticksLeft(System.currentTimeMillis(), d.cleanupAtMillis, RESTART_MIN_CLEANUP_TICKS);
            }
        }
        d.names.forEach((k, v) -> room.names.put(UUID.fromString(k), v));
        d.bots.forEach((k, v) -> room.bots.put(UUID.fromString(k), v));
        if (d.botProfiles != null) d.botProfiles.forEach((k, v) -> room.botProfiles.put(UUID.fromString(k), v));
        board.get().setMatch(match);
        rooms.put(room.number, room);
    }

    /** Iterator-safe snapshot for commands that list matches. */
    public List<MatchRoom> snapshot() {
        return new ArrayList<>(rooms.values());
    }
}
