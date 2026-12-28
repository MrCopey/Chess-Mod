package com.yourname.chess.mc.bots;

import com.yourname.chess.bots.Abilities;
import com.yourname.chess.bots.BotMemory;
import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.bots.BotRoster;
import com.yourname.chess.bots.Commentator;
import com.yourname.chess.bots.GameEvent;
import com.yourname.chess.bots.MoveFacts;
import com.yourname.chess.bots.Speedrun;
import com.yourname.chess.bots.Wrath;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.Analyzer;
import com.yourname.chess.engine.bot.ChatGptCheat;
import com.yourname.chess.engine.bot.Clutch;
import com.yourname.chess.mc.board.BoardManager;
import com.yourname.chess.mc.match.Buttons;
import com.yourname.chess.mc.match.MatchManager;
import com.yourname.chess.mc.match.MatchRoom;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The Minecraft side of the character bots: it turns what happens in a match into chat lines and effects.
 * Everything character-specific comes from the bot's profile and dialogue files (see {@code BotRoster}); this
 * class has no per-bot code. Judging moves runs on a background thread; chat and effects run on the server thread.
 */
public final class BotService {
    private final MinecraftServer server;
    private final MatchManager matches;
    private final BotRoster roster;
    private final Random random = new Random();
    private final ExecutorService analysis = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "chess-commentary");
        t.setDaemon(true);
        return t;
    });

    private record Job(UUID bot, Future<MoveFacts> future) {}

    private static final class WrathRun {
        final MatchRoom room;
        final BotProfile profile;
        final List<Wrath.Step> steps;
        final long startTick;
        int next;

        WrathRun(MatchRoom room, BotProfile profile, List<Wrath.Step> steps, long startTick) {
            this.room = room;
            this.profile = profile;
            this.steps = steps;
            this.startTick = startTick;
        }
    }

    private final Map<Integer, Deque<Job>> jobs = new HashMap<>();
    private final Map<UUID, BotMemory> memory = new HashMap<>();
    private final Map<Integer, WrathRun> wraths = new HashMap<>();
    /** Dream's speedrun timer, one boss bar per room while it is on. */
    private final Map<Integer, ServerBossEvent> bars = new HashMap<>();

    public BotService(MinecraftServer server, MatchManager matches) {
        this.server = server;
        this.matches = matches;
        this.roster = BotRoster.load(BotService::readResource);
    }

    private static String readResource(String path) {
        try (InputStream in = BotService.class.getResourceAsStream("/data/chess/bots/" + path)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    public BotRoster roster() {
        return roster;
    }

    public void shutdown() {
        analysis.shutdownNow();
        jobs.clear();
        wraths.clear();
        for (ServerBossEvent b : bars.values()) b.removeAllPlayers();
        bars.clear();
    }

    private BotMemory memoryOf(UUID bot) {
        return memory.computeIfAbsent(bot, k -> new BotMemory());
    }

    private Optional<BotRoster.Entry> entryOf(MatchRoom room, UUID bot) {
        String id = room.botProfiles.get(bot);
        return id == null ? Optional.empty() : roster.get(id);
    }

    public boolean wrathActive(MatchRoom room) {
        return wraths.containsKey(room.number);
    }

    // ---------------------------------------------------------------- chat

    /** A bot says something. Shown exactly like a player's chat line: {@code <Evil Levy> message}. */
    public void say(MatchRoom room, BotProfile profile, String line) {
        Component msg = Component.translatable("chat.type.text", Component.literal(profile.name()), Component.literal(line));
        for (UUID u : room.humans()) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) p.sendSystemMessage(msg);
        }
        BotMemory mem = memoryOf(botIdOf(room, profile));
        mem.lastSpokeMillis = System.currentTimeMillis();
        scheduleIdle(profile, mem);
    }

    private UUID botIdOf(MatchRoom room, BotProfile profile) {
        for (Map.Entry<UUID, String> e : room.botProfiles.entrySet()) {
            if (e.getValue().equals(profile.id())) return e.getKey();
        }
        return new UUID(0, 0);
    }

    private void scheduleIdle(BotProfile profile, BotMemory mem) {
        int span = Math.max(1, profile.idleMaxSeconds() - profile.idleMinSeconds());
        mem.nextIdleMillis = System.currentTimeMillis() + 1000L * (profile.idleMinSeconds() + random.nextInt(span));
    }

    // ---------------------------------------------------------------- hooks called by MatchManager

    /** A game has started (also a rematch): the bots forget the last game and introduce themselves. */
    public void onStarted(MatchRoom room) {
        hideBar(room);
        wraths.remove(room.number);
        falseRefusals.remove(room.number);
        jobs.remove(room.number);
        for (UUID bot : new ArrayList<>(room.botProfiles.keySet())) {
            Optional<BotRoster.Entry> e = entryOf(room, bot);
            if (e.isEmpty()) continue;
            BotMemory mem = memoryOf(bot);
            mem.reset();
            mem.introduced = true;
            String line = e.get().dialogue().pick(GameEvent.INTRODUCTION, random);
            if (line != null) say(room, e.get().profile(), line);
            scheduleIdle(e.get().profile(), mem);
        }
    }

    /** A move was just played. The judging happens in the background; the reaction arrives in {@link #tick}. */
    public void onMove(MatchRoom room, MoveRecord rec) {
        if (room.botProfiles.isEmpty()) return;
        maybeFalseCheck(room, rec); // ChatGPT: announces check after a move near the enemy king even when there is none
        if (rec.move().isSummon()) { // ChatGPT: a summoned piece is not a chess move; it gets its own line
            reactToSummon(room, rec);
            return;
        }
        if (rec.move().isIllegal()) { // Marloww: not analysed, but a capture still gets its line (own piece, queen, ...)
            reactToIllegal(room, rec);
            return;
        }
        if (rec.move().isDrop() || rec.move().isTeleport() || rec.move().isExplosion() || rec.move().isTrade()) return; // an ability is not a chess move: nothing to judge or comment on
        Game g = room.match.game();
        String startFen = g.startFen();
        List<String> moves = new ArrayList<>(g.historyUci());
        boolean over = g.isOver();
        for (UUID bot : room.botProfiles.keySet()) {
            Optional<Color> color = room.match.colorOf(bot);
            if (color.isEmpty() || entryOf(room, bot).isEmpty()) continue;
            Color botColor = color.get();
            Future<MoveFacts> f = analysis.submit(() -> judge(startFen, moves, rec, botColor, over));
            jobs.computeIfAbsent(room.number, k -> new ArrayDeque<>()).add(new Job(bot, f));
        }
    }

    /**
     * ChatGPT only: after its own move or summon that left no check but landed within two squares of the enemy king, with chance 0.6
     * it says a {@code check} line anyway (the spec's false check). A real check is left to the ordinary commentary.
     */
    private void maybeFalseCheck(MatchRoom room, MoveRecord rec) {
        if (wrathActive(room)) return;
        for (UUID bot : new ArrayList<>(room.botProfiles.keySet())) {
            Optional<Color> color = room.match.colorOf(bot);
            Optional<BotRoster.Entry> entry = entryOf(room, bot);
            if (color.isEmpty() || entry.isEmpty() || color.get() != rec.mover()) continue;
            BotProfile profile = entry.get().profile();
            if (!profile.has(Abilities.FALSE_CHECK) || memoryOf(bot).muted || !entry.get().dialogue().has(GameEvent.CHECK)) continue;
            if (!ChatGptCheat.claimsFalseCheck(room.match.game().position(), rec.move(), random)) continue;
            String line = entry.get().dialogue().pick(GameEvent.CHECK, random);
            if (line != null) say(room, profile, line);
        }
    }

    /** A bot just summoned a piece: it always says a {@code summoning} line ({@code summoning_a_queen} for a queen). */
    private void reactToSummon(MatchRoom room, MoveRecord rec) {
        if (wrathActive(room)) return;
        for (UUID bot : new ArrayList<>(room.botProfiles.keySet())) {
            Optional<Color> color = room.match.colorOf(bot);
            Optional<BotRoster.Entry> entry = entryOf(room, bot);
            if (color.isEmpty() || entry.isEmpty() || color.get() != rec.mover() || memoryOf(bot).muted) continue;
            GameEvent ev = rec.piece() == PieceType.QUEEN && entry.get().dialogue().has(GameEvent.SUMMONING_A_QUEEN)
                    ? GameEvent.SUMMONING_A_QUEEN : GameEvent.SUMMONING;
            String line = entry.get().dialogue().pick(ev, random);
            if (line != null) say(room, entry.get().profile(), line);
        }
    }

    /** The ply and squares of the last move ChatGPT falsely refused, per room: the same move is refused again, any other goes through. */
    private final Map<Integer, int[]> falseRefusals = new HashMap<>();

    /**
     * A human is about to play {@code from}-{@code to}. ChatGPT may falsely call this legal move illegal ({@link ChatGptCheat#callsIllegal}):
     * it says a {@code calling_a_move_illegal} line and the returned text refuses the move (nothing is played, the clock keeps running).
     * Trying the same move again is refused again; any other move goes through. Null = play it.
     */
    public String falseIllegalCall(MatchRoom room, UUID player, int from, int to) {
        if (room.botProfiles.containsKey(player) || room.match.game().isOver()) return null;
        Optional<Color> color = room.match.colorOf(player);
        if (color.isEmpty() || room.match.game().turn() != color.get()) return null;
        Position before = room.match.game().position();
        boolean legal = false;
        for (Move m : before.legalMoves()) if (m.from() == from && m.to() == to) legal = true;
        if (!legal) return null; // an actually illegal move gets the ordinary refusal
        int ply = room.match.game().history().size();
        int[] last = falseRefusals.get(room.number);
        for (UUID bot : new ArrayList<>(room.botProfiles.keySet())) {
            Optional<Color> botColor = room.match.colorOf(bot);
            Optional<BotRoster.Entry> entry = entryOf(room, bot);
            if (botColor.isEmpty() || entry.isEmpty() || botColor.get() == color.get()) continue;
            BotProfile profile = entry.get().profile();
            if (!profile.has(Abilities.FALSE_ILLEGAL) || memoryOf(bot).muted) continue;
            boolean again = last != null && last[0] == ply && last[1] == from && last[2] == to;
            if (last != null && last[0] == ply && !again) {
                falseRefusals.remove(room.number); // another move after the false call: let it through
                return null;
            }
            if (!again && !ChatGptCheat.callsIllegal(before, botColor.get(), random)) return null;
            falseRefusals.put(room.number, new int[]{ply, from, to});
            if (!again) {
                String line = entry.get().dialogue().pick(GameEvent.CALLING_A_MOVE_ILLEGAL, random);
                if (line != null) say(room, profile, line);
            }
            return profile.name() + " says that move is illegal. Choose a different move.";
        }
        return null;
    }

    /** A bot just played an illegal move: it may say a capture line right away (see {@link Commentator#reactIllegal}). */
    private void reactToIllegal(MatchRoom room, MoveRecord rec) {
        if (wrathActive(room)) return;
        for (UUID bot : new ArrayList<>(room.botProfiles.keySet())) {
            Optional<Color> color = room.match.colorOf(bot);
            Optional<BotRoster.Entry> entry = entryOf(room, bot);
            if (color.isEmpty() || entry.isEmpty()) continue;
            Commentator.reactIllegal(entry.get().profile(), entry.get().dialogue(), memoryOf(bot), rec, color.get(),
                    room.match.game().status() == Game.Status.CHECKMATE, random)
                    .ifPresent(s -> say(room, entry.get().profile(), s.line()));
        }
    }

    private static MoveFacts judge(String startFen, List<String> moves, MoveRecord rec, Color botColor, boolean over) {
        Analyzer.Result result = null;
        if (!over) {
            Position pos = Position.fromFen(startFen);
            for (int i = 0; i < moves.size() - 1; i++) pos = pos.play(Move.fromUci(moves.get(i)));
            result = Analyzer.analyse(pos, rec.move(), 60_000, 8);
        }
        return MoveFacts.build(startFen, moves, rec, botColor, result);
    }

    /**
     * The game just finished. If a bot there has the stalemate ability and the game is a stalemate, its sequence
     * starts and this returns true (so the caller leaves out rematch buttons).
     */
    public boolean onFinished(MatchRoom room) {
        hideBar(room);
        if (room.match.game().status() != Game.Status.STALEMATE) return false;
        for (UUID bot : room.botProfiles.keySet()) {
            Optional<BotRoster.Entry> e = entryOf(room, bot);
            if (e.isEmpty() || !e.get().profile().has(Abilities.STALEMATE_WRATH)) continue;
            BotMemory mem = memoryOf(bot);
            mem.muted = true;
            jobs.remove(room.number);
            List<Wrath.Step> steps = Wrath.plan(room.match.game().position(), room.humans());
            wraths.put(room.number, new WrathRun(room, e.get().profile(), steps, server.getTickCount()));
            return true;
        }
        return false;
    }

    /**
     * A flag really fell. The bot whose clock ran out says a {@code timeout} line; when the game was won on time,
     * the bots on the winning side say a {@code timeout_won} line. (In a draw by time only the bot that ran out speaks.)
     */
    public void onTimeout(MatchRoom room, Color loser) {
        boolean won = room.match.game().status() == Game.Status.TIMEOUT;
        for (UUID bot : new ArrayList<>(room.botProfiles.keySet())) {
            Optional<Color> color = room.match.colorOf(bot);
            Optional<BotRoster.Entry> e = entryOf(room, bot);
            if (color.isEmpty() || e.isEmpty()) continue;
            boolean ranOut = color.get() == loser;
            if (!ranOut && !won) continue;
            if (memoryOf(bot).muted) continue;
            String line = e.get().dialogue().pick(ranOut ? GameEvent.TIMEOUT : GameEvent.TIMEOUT_WON, random);
            if (line != null) say(room, e.get().profile(), line);
        }
    }

    public void roomClosed(MatchRoom room) {
        hideBar(room);
        jobs.remove(room.number);
        wraths.remove(room.number);
        falseRefusals.remove(room.number);
        for (UUID bot : room.botProfiles.keySet()) memory.remove(bot);
    }

    // ---------------------------------------------------------------- per tick

    public void tick() {
        deliverReactions();
        runWraths();
        if (server.getTickCount() % 20 == 0) {
            idleChatter();
            updateBars();
        }
    }

    private void deliverReactions() {
        if (jobs.isEmpty()) return;
        for (Map.Entry<Integer, Deque<Job>> e : new ArrayList<>(jobs.entrySet())) {
            MatchRoom room = matches.get(e.getKey()).orElse(null);
            Deque<Job> q = e.getValue();
            if (room == null) {
                jobs.remove(e.getKey());
                continue;
            }
            while (!q.isEmpty() && q.peek().future().isDone()) {
                Job job = q.poll();
                MoveFacts facts;
                try {
                    facts = job.future().get();
                } catch (Exception ex) {
                    System.err.println("[chess] commentary failed: " + ex);
                    continue;
                }
                react(room, job.bot(), facts);
            }
            if (q.isEmpty()) jobs.remove(e.getKey());
        }
    }

    private void react(MatchRoom room, UUID bot, MoveFacts facts) {
        Optional<BotRoster.Entry> entry = entryOf(room, bot);
        if (entry.isEmpty() || wrathActive(room)) return;
        BotProfile profile = entry.get().profile();
        BotMemory mem = memoryOf(bot);
        updateSpeedrun(room, profile, mem, facts); // before commenting, so the first frantic line is already frantic
        Optional<Commentator.Spoken> spoken = Commentator.react(profile, entry.get().dialogue(), mem, facts, random);
        if (spoken.isEmpty()) return;
        say(room, profile, spoken.get().line());
        GameEvent ev = spoken.get().event();
        if (profile.has(Abilities.LIGHTNING) && profile.lightningEvents().contains(ev)
                && random.nextDouble() < profile.lightningChance()) {
            ServerLevel level = BoardManager.levelOf(server, room.board);
            if (level != null) BotFx.lightningAroundBoard(level, room.board, random);
        }
    }

    // ---------------------------------------------------------------- Dream: Clutch and Speedrun

    /**
     * Dream's Clutch search just produced {@code move} (played from {@code before}). He boasts only if it really got
     * him out of danger (no checkmate in one for the opponent afterwards); otherwise the game just continues.
     */
    public void onClutch(MatchRoom room, UUID bot, Position before, Move move) {
        Optional<BotRoster.Entry> e = entryOf(room, bot);
        if (e.isEmpty() || wrathActive(room) || memoryOf(bot).muted || !Clutch.survives(before, move)) return;
        String line = e.get().dialogue().pick(GameEvent.SUCCESSFUL_CLUTCH, random);
        if (line == null) return;
        int n = Clutch.hunters(before);
        say(room, e.get().profile(), line.replace("[hunter_count]", Integer.toString(n)).replace("[S]", n == 1 ? "" : "S"));
    }

    /** Delay in ticks before this bot's move is shown: shorter every move while its speedrun is on. */
    public int speedrunDelay(UUID bot, int normalTicks) {
        BotMemory mem = memory.get(bot);
        return mem == null || !mem.speedrun ? normalTicks : Speedrun.delayTicks(normalTicks, mem.speedrunMoves);
    }

    private void updateSpeedrun(MatchRoom room, BotProfile profile, BotMemory mem, MoveFacts facts) {
        if (!profile.has(Abilities.SPEEDRUN) || !facts.analysed() || mem.muted) return;
        boolean on = Speedrun.active(mem.speedrun, facts.botEvalAfter());
        if (on && !mem.speedrun) {
            mem.speedrun = true;
            mem.speedrunStartMs = System.currentTimeMillis();
            mem.speedrunMoves = 0;
            showBar(room, profile, mem);
        } else if (!on && mem.speedrun) {
            mem.speedrun = false;
            hideBar(room);
        }
        if (mem.speedrun && facts.byBot()) mem.speedrunMoves++;
    }

    /** The speedrun timer: a vanilla boss bar (no client install needed). */
    private void showBar(MatchRoom room, BotProfile profile, BotMemory mem) {
        hideBar(room);
        ServerBossEvent bar = new ServerBossEvent(Component.literal(profile.name() + " SPEEDRUN 0:00"),
                BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
        bar.setProgress(1.0f);
        bars.put(room.number, bar);
        fillBar(room, bar);
    }

    private void fillBar(MatchRoom room, ServerBossEvent bar) {
        for (UUID u : room.humans()) {
            ServerPlayer p = server.getPlayerList().getPlayer(u);
            if (p != null) bar.addPlayer(p);
        }
    }

    private void hideBar(MatchRoom room) {
        hideBar(room.number);
    }

    private void hideBar(int roomNumber) {
        ServerBossEvent bar = bars.remove(roomNumber);
        if (bar != null) bar.removeAllPlayers();
    }

    /** Once a second: advance every speedrun timer, and drop the bar when the match is no longer running. */
    private void updateBars() {
        if (bars.isEmpty()) return;
        for (Map.Entry<Integer, ServerBossEvent> e : new ArrayList<>(bars.entrySet())) {
            MatchRoom room = matches.get(e.getKey()).orElse(null);
            BotMemory mem = null;
            BotProfile profile = null;
            if (room != null) {
                for (UUID bot : room.botProfiles.keySet()) {
                    BotMemory m = memory.get(bot);
                    Optional<BotRoster.Entry> en = entryOf(room, bot);
                    if (m != null && m.speedrun && en.isPresent()) {
                        mem = m;
                        profile = en.get().profile();
                    }
                }
            }
            if (room == null || mem == null || room.match.phase() != com.yourname.chess.match.ChessMatch.Phase.ACTIVE) {
                hideBar(e.getKey());
                continue;
            }
            e.getValue().setName(Component.literal(profile.name() + " SPEEDRUN "
                    + Speedrun.timer(System.currentTimeMillis() - mem.speedrunStartMs)));
            fillBar(room, e.getValue());
        }
    }

    private void idleChatter() {
        long now = System.currentTimeMillis();
        for (MatchRoom room : matches.snapshot()) {
            if (room.botProfiles.isEmpty() || wrathActive(room)) continue;
            if (room.match.phase() != com.yourname.chess.match.ChessMatch.Phase.ACTIVE || room.match.isPaused()) continue;
            boolean anyoneThere = false;
            for (UUID u : room.humans()) if (server.getPlayerList().getPlayer(u) != null) anyoneThere = true;
            if (!anyoneThere) continue;
            for (UUID bot : room.botProfiles.keySet()) {
                Optional<BotRoster.Entry> e = entryOf(room, bot);
                if (e.isEmpty()) continue;
                BotMemory mem = memoryOf(bot);
                if (mem.muted || mem.nextIdleMillis == 0 || now < mem.nextIdleMillis) continue;
                String line = e.get().dialogue().pick(GameEvent.UNPROMPTED_THINKING_DIALOGUE, random);
                if (line != null) say(room, e.get().profile(), line);
                else scheduleIdle(e.get().profile(), mem);
            }
        }
    }

    // ---------------------------------------------------------------- stalemate sequence

    private void runWraths() {
        if (wraths.isEmpty()) return;
        long now = server.getTickCount();
        for (WrathRun run : new ArrayList<>(wraths.values())) {
            MatchRoom room = run.room;
            if (matches.get(room.number).orElse(null) != room
                    || room.match.phase() != com.yourname.chess.match.ChessMatch.Phase.FINISHED) {
                wraths.remove(room.number);
                continue;
            }
            ServerLevel level = BoardManager.levelOf(server, room.board);
            while (run.next < run.steps.size() && run.steps.get(run.next).tick() <= now - run.startTick) {
                Wrath.Step step = run.steps.get(run.next++);
                play(run, level, step);
                if (matches.get(room.number).orElse(null) != room) break; // the last kick took the board down
            }
            if (run.next >= run.steps.size()) wraths.remove(room.number);
        }
    }

    private void play(WrathRun run, ServerLevel level, Wrath.Step step) {
        MatchRoom room = run.room;
        switch (step.kind()) {
            case CHAT -> say(room, run.profile, step.text());
            case LASER_PIECE -> {
                if (level != null) BotFx.laserAtSquare(level, room.board, step.square());
            }
            case LASER_PLAYER -> {
                ServerPlayer p = server.getPlayerList().getPlayer(step.player());
                if (p != null && level != null) BotFx.laserAtPlayer(level, room.board, p);
            }
            case KICK -> {
                UUID id = step.player();
                if (!room.match.hasPlayer(id)) return;
                String name = room.nameOf(id);
                String text = run.profile.kickMessage().replace("{player}", name).replace("{bot}", run.profile.name());
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p != null) Buttons.clear(p);
                matches.removePlayerWithMessage(room, id, text);
            }
            default -> { }
        }
    }
}
