package com.yourname.chess.mc.gui;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.GameMode;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.SetIds;
import com.yourname.chess.match.TimeControl;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.Perms;
import com.yourname.chess.mc.gui.MenuScreen.Button;
import com.yourname.chess.mc.match.MatchManager;
import com.yourname.chess.mc.match.MatchRoom;
import com.yourname.chess.mc.template.SetInfo;
import com.yourname.chess.mc.template.TemplateStore;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * The chess menus, opened with {@code /chess}.
 *
 * <pre>
 *   Main menu
 *    |- Play a Bot   -> Bots page -> Elo Bots / Custom Bots -> game setup (side, time, Play)
 *    |- Create Lobby (chess sets, side, public/private, time, create)
 *    |- Join Match   (open public lobbies)
 *    |- Chess Sets   (pick the piece style)
 *    '- Your Lobby   (start, add or remove a bot, time, switch side, public/private, invite, leave or close)
 *
 * The Time button (game setup, Create Lobby, Your Lobby) opens the time page: the presets in
 * {@link TimeControl#PRESETS}, or any other time typed into an anvil ({@link TimeAnvil}).
 * </pre>
 *
 * Every page has black glass panes on its top and bottom rows (Chess Sets and Join Match: bottom only).
 * Menus are vanilla chest windows (see {@link MenuScreen}); they only call the same {@link MatchManager}
 * methods that the commands use, so all the rules stay in one place.
 */
public final class ChessMenus {
    private ChessMenus() {}

    // ---------------------------------------------------------------- per-player choices

    private enum Side { WHITE, BLACK, RANDOM }

    private static final class Prefs {
        Side side = Side.RANDOM;
        boolean isPublic = true;
        /** The rules for lobbies this player creates (never used for Play a Bot, which is always standard chess). */
        GameMode mode = GameMode.STANDARD;
    }

    private static final Map<UUID, Prefs> PREFS = new HashMap<>();

    private static Prefs prefs(ServerPlayer p) {
        return PREFS.computeIfAbsent(p.getUUID(), k -> new Prefs());
    }

    public static void forget(UUID id) {
        PREFS.remove(id);
    }

    public static void forgetAll() {
        PREFS.clear();
    }

    private static Color resolve(Side s) {
        return switch (s) {
            case WHITE -> Color.WHITE;
            case BLACK -> Color.BLACK;
            case RANDOM -> ThreadLocalRandom.current().nextBoolean() ? Color.WHITE : Color.BLACK;
        };
    }

    // ---------------------------------------------------------------- the bots on offer

    private record EloBot(int elo, String title, Item icon) {}

    /** The regular bots, one per level of the bot ladder. */
    private static final List<EloBot> ELO_BOTS = List.of(
            new EloBot(400, "Beginner", Items.COPPER_INGOT),
            new EloBot(800, "Casual", Items.IRON_INGOT),
            new EloBot(1200, "Club player", Items.GOLD_INGOT),
            new EloBot(1600, "Strong", Items.LAPIS_LAZULI),
            new EloBot(2000, "Expert", Items.DIAMOND),
            new EloBot(2400, "Master", Items.NETHERITE_INGOT));

    // ---------------------------------------------------------------- small building blocks

    private static MutableComponent t(String s, ChatFormatting... formats) {
        return Component.literal(s).withStyle(formats).withStyle(st -> st.withItalic(false));
    }

    private static ItemStack icon(Item item, Component name, boolean glint, Component... lore) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.CUSTOM_NAME, name);
        if (lore.length > 0) s.set(DataComponents.LORE, new ItemLore(List.of(lore)));
        if (glint) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return s;
    }

    private static Component line(String s) {
        return t(s, ChatFormatting.GRAY);
    }

    private static void put(Map<Integer, Button> m, int slot, ItemStack icon, Consumer<ServerPlayer> action) {
        m.put(slot, new Button(icon, action));
    }

    private static void back(Map<Integer, Button> m, int slot, Consumer<ServerPlayer> target) {
        put(m, slot, icon(Items.ARROW, t("Back", ChatFormatting.YELLOW), false), target);
    }

    /** A page with black panes on the top and bottom rows. */
    private static void openMenu(ServerPlayer p, Component title, int rows, Map<Integer, Button> m) {
        openMenu(p, title, rows, m, true);
    }

    /**
     * Opens a page. Empty slots of the bottom row (and of the top row if {@code topPanes}) get a black glass pane;
     * the middle rows stay empty. Close goes bottom-right and Back buttons go bottom-left on every page.
     */
    private static void openMenu(ServerPlayer p, Component title, int rows, Map<Integer, Button> m, boolean topPanes) {
        m.putIfAbsent(rows * 9 - 1, new Button(icon(Items.BARRIER, t("Close", ChatFormatting.RED), false), ServerPlayer::closeContainer));
        Button pane = new Button(icon(Items.BLACK_STAINED_GLASS_PANE, Component.literal(" "), false), null);
        for (int col = 0; col < 9; col++) {
            if (topPanes) m.putIfAbsent(col, pane);
            m.putIfAbsent((rows - 1) * 9 + col, pane);
        }
        MenuScreen.open(p, title, rows, m);
    }

    private static void say(ServerPlayer p, Component c) {
        p.sendSystemMessage(c);
    }

    private static void error(ServerPlayer p, String message) {
        say(p, Component.literal(message).withStyle(ChatFormatting.RED));
    }

    private static MatchManager manager(ServerPlayer p) {
        MatchManager mm = ChessMod.matches();
        if (mm == null) error(p, "Chess is not ready yet.");
        return mm;
    }

    private static Component suggest(String text, String command) {
        return Component.literal(text).withStyle(Style.EMPTY
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.SuggestCommand(command)));
    }

    private static String colourName(Color c) {
        return MatchManager.colourName(c);
    }

    private static String pretty(Color c) {
        String n = colourName(c);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    private static boolean isHost(ServerPlayer p, MatchRoom room) {
        return p.getUUID().equals(room.host) || Perms.isBuilder(p.createCommandSourceStack());
    }

    // ---------------------------------------------------------------- entry point

    /** Opens the main menu. */
    public static void open(ServerPlayer p) {
        mainMenu(p);
    }

    // ---------------------------------------------------------------- main menu

    private static void mainMenu(ServerPlayer p) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Map<Integer, Button> m = new HashMap<>();

        put(m, 11, icon(Items.ARMOR_STAND, t("Play a Bot", ChatFormatting.GOLD, ChatFormatting.BOLD), false,
                line("Start a game against a bot"), line("right away.")), ChessMenus::botsPage);
        put(m, 13, icon(Items.WRITABLE_BOOK, t("Create Lobby", ChatFormatting.GREEN, ChatFormatting.BOLD), false,
                line("Host a game for your friends."), line("Pick your side and who can join.")),
                ChessMenus::createPage);
        put(m, 15, icon(Items.COMPASS, t("Join Match", ChatFormatting.AQUA, ChatFormatting.BOLD), false,
                line("See the open lobbies")), ChessMenus::joinPage);

        put(m, 31, setButton(p), x -> setsPage(x, 0));

        Optional<MatchRoom> mine = mm.activeRoomOf(p.getUUID());
        if (mine.isPresent()) {
            MatchRoom room = mine.get();
            if (room.match.phase() == ChessMatch.Phase.LOBBY) {
                put(m, 22, icon(Items.OAK_SIGN, t("Your Lobby: " + room.label(), ChatFormatting.YELLOW, ChatFormatting.BOLD),
                        true, line("White: " + room.teamNames(Color.WHITE)), line("Black: " + room.teamNames(Color.BLACK)),
                        line("Click to manage it")), ChessMenus::lobbyPage);
            } else {
                put(m, 22, icon(Items.OAK_SIGN, t("You are in " + room.label(), ChatFormatting.YELLOW, ChatFormatting.BOLD),
                        false, line("Phase: " + room.match.phase().name().toLowerCase(Locale.ROOT)),
                        line("Use /chess resign or /chess leave")), null);
            }
        }
        openMenu(p, Component.literal("Chess"), 5, m);
    }

    // ---------------------------------------------------------------- side selection (shared)

    /** One button that cycles White, Black, Random on each click. */
    private static void sideButton(Map<Integer, Button> m, int slot, ServerPlayer p, Consumer<ServerPlayer> reopen) {
        Side side = prefs(p).side;
        Item item = switch (side) {
            case WHITE -> Items.WHITE_CONCRETE;
            case BLACK -> Items.BLACK_CONCRETE;
            case RANDOM -> Items.ENDER_EYE;
        };
        String name = switch (side) {
            case WHITE -> "White";
            case BLACK -> "Black";
            case RANDOM -> "Random";
        };
        Side next = Side.values()[(side.ordinal() + 1) % Side.values().length];
        put(m, slot, icon(item, t("Side: " + name, ChatFormatting.WHITE, ChatFormatting.BOLD), false,
                line("Click to change")), x -> {
                    prefs(x).side = next;
                    reopen.accept(x);
                });
    }

    // ---------------------------------------------------------------- game mode (shared)

    private static Item modeItem(GameMode mode) {
        return switch (mode) {
            case STANDARD -> Items.BOOK;
            case GIVEAWAY -> Items.CHEST;
            case CRAZYHOUSE -> Items.HOPPER;
            case ATOMIC -> Items.TNT;
        };
    }

    /** The button that shows the chosen rules and (when {@code onClick} is not null) cycles to the next mode. */
    private static ItemStack modeButton(GameMode mode, boolean clickable, String extraLine) {
        List<Component> lore = new ArrayList<>();
        lore.add(line(mode.rules()));
        if (!mode.allowsBots()) lore.add(line("Players only: no bots in this mode."));
        if (extraLine != null) lore.add(line(extraLine));
        if (clickable) lore.add(line("Click to change"));
        return icon(modeItem(mode), t("Mode: " + mode.displayName(), ChatFormatting.GOLD, ChatFormatting.BOLD), false,
                lore.toArray(new Component[0]));
    }

    // ---------------------------------------------------------------- game setup (Play a Bot)

    /** Shown after picking a bot: choose side and time, then Play. Laid out like Create Lobby. */
    private static void setupPage(ServerPlayer p, ItemStack bot, Consumer<ServerPlayer> play,
                                  Consumer<ServerPlayer> from) {
        Consumer<ServerPlayer> here = x -> setupPage(x, bot, play, from);
        Map<Integer, Button> m = new HashMap<>();
        put(m, 20, bot, null);
        sideButton(m, 22, p, here);
        put(m, 24, timeButton(p, false), x -> timePage(x, false, here));
        put(m, 31, icon(Items.EMERALD, t("Play", ChatFormatting.GREEN, ChatFormatting.BOLD), true,
                line("Time: " + shownTime(p, false).label()), line("Start the game.")), play);
        back(m, 45, from);
        openMenu(p, Component.literal("Chess · New Game"), 6, m);
    }

    // ---------------------------------------------------------------- bots

    /** The Bots page: two options and a way back. */
    private static void botsPage(ServerPlayer p) {
        Map<Integer, Button> m = new HashMap<>();
        put(m, 11, icon(Items.GOLD_INGOT, t("Elo Bots", ChatFormatting.GOLD, ChatFormatting.BOLD), false,
                line("The regular bots, from"), line("Beginner (400) to Master (2400).")),
                x -> eloPage(x, false));
        put(m, 15, icon(Items.NETHER_STAR, t("Custom Bots", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD), false,
                line("Special bots with their own"), line("style of play.")), ChessMenus::customPage);
        back(m, 18, ChessMenus::mainMenu);
        openMenu(p, Component.literal("Chess · Bots"), 3, m);
    }

    /**
     * The regular Elo bots. In normal mode a click starts a game against that bot; in "add" mode (opened from
     * your lobby) a click adds that bot to your lobby instead.
     */
    private static void eloPage(ServerPlayer p, boolean addToLobby) {
        Map<Integer, Button> m = new HashMap<>();
        // Six bots: columns 1-3 and 5-7, so the row is centred.
        int[] slots = {10, 11, 12, 14, 15, 16};
        for (int i = 0; i < ELO_BOTS.size(); i++) {
            EloBot bot = ELO_BOTS.get(i);
            Component name = t(bot.title() + " · " + bot.elo(), ChatFormatting.GOLD, ChatFormatting.BOLD);
            if (addToLobby) {
                put(m, slots[i], icon(bot.icon(), name, false, line("Click to add this bot"), line("to your lobby")),
                        x -> addBotToLobby(x, bot.elo()));
            } else {
                ItemStack chosen = icon(bot.icon(), name, false, line("Elo is a rough label,"), line("not a rated score"));
                put(m, slots[i], icon(bot.icon(), name, false, line("Click to set up a game"),
                        line("against this bot"), line("Elo is a rough label,"), line("not a rated score")),
                        x -> setupPage(x, chosen, y -> playBot(y, bot.elo()), y -> eloPage(y, false)));
            }
        }
        if (addToLobby) {
            put(m, 22, icon(Items.NETHER_STAR, t("Custom bots", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD), false,
                    line("Special bots with their"), line("own style of play")), x -> customPage(x, true, 0));
        }
        if (addToLobby) back(m, 18, ChessMenus::lobbyPage);
        else back(m, 18, ChessMenus::botsPage);
        openMenu(p, Component.literal("Chess · Elo Bots"), 3, m);
    }

    /** Three rows of nine: all 22 bots fit on one page. */
    private static final int CUSTOM_PER_PAGE = 27;

    private static Item customIcon(String id) {
        return switch (id) {
            case "evil_levy" -> Items.LIGHTNING_ROD;
            case "marloww" -> Items.COMMAND_BLOCK;
            case "chatgpt" -> Items.KNOWLEDGE_BOOK;
            case "dream" -> Items.COMPASS;
            case "villager" -> Items.EMERALD;
            case "notch" -> Items.GRASS_BLOCK;
            case "creeper" -> Items.CREEPER_HEAD;
            case "enderman" -> Items.ENDER_PEARL;
            case "warden" -> Items.SCULK_SENSOR;
            case "skeleton" -> Items.SKELETON_SKULL;
            case "zombie" -> Items.ZOMBIE_HEAD;
            case "mr_random" -> Items.DISPENSER;
            case "grandma" -> Items.COOKIE;
            case "the_king" -> Items.GOLDEN_HELMET;
            case "the_pawn" -> Items.IRON_NUGGET;
            case "the_coward" -> Items.SHIELD;
            case "the_copycat" -> Items.PAINTING;
            case "the_intern" -> Items.BOOK;
            case "the_tryhard" -> Items.DIAMOND_SWORD;
            case "the_afk" -> Items.RED_BED;
            case "the_gambler" -> Items.GOLD_NUGGET;
            case "stockfish" -> Items.COMPARATOR;
            default -> Items.NETHER_STAR;
        };
    }

    /** Splits text into short grey lore lines. */
    private static Component[] wrapped(String text, int width) {
        List<Component> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : text.split(" ")) {
            if (cur.length() > 0 && cur.length() + w.length() + 1 > width) {
                out.add(line(cur.toString()));
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(w);
        }
        if (cur.length() > 0) out.add(line(cur.toString()));
        return out.toArray(new Component[0]);
    }

    /**
     * The character bots, read from the bot roster (every bot with a profile shows up here automatically).
     * Normal mode: a click starts a game. "Add" mode (from your lobby): a click adds the bot to the lobby.
     */
    private static void customPage(ServerPlayer p) {
        customPage(p, false, 0);
    }

    private static void customPage(ServerPlayer p, boolean addToLobby, int page) {
        Map<Integer, Button> m = new HashMap<>();
        var bots = ChessMod.bots();
        List<com.yourname.chess.bots.BotRoster.Entry> entries = new ArrayList<>();
        if (bots != null) {
            for (String id : bots.roster().ids()) bots.roster().get(id).ifPresent(entries::add);
        }
        if (entries.isEmpty()) {
            put(m, 22, icon(Items.BARRIER, t("No custom bots yet", ChatFormatting.GRAY, ChatFormatting.BOLD), false,
                    line("Custom bots will appear here.")), null);
        }
        int pages = Math.max(1, (entries.size() + CUSTOM_PER_PAGE - 1) / CUSTOM_PER_PAGE);
        int pg = Math.max(0, Math.min(page, pages - 1));
        int slot = 9;
        for (int i = pg * CUSTOM_PER_PAGE; i < Math.min(entries.size(), (pg + 1) * CUSTOM_PER_PAGE); i++) {
            var profile = entries.get(i).profile();
            List<Component> lore = new ArrayList<>();
            lore.add(t("Elo " + profile.elo() + " (a rough label)", ChatFormatting.GOLD));
            if (!profile.blurb().isEmpty()) {
                lore.add(Component.empty());
                lore.addAll(List.of(wrapped(profile.blurb(), 30)));
            }
            String id = profile.id();
            Component name = t(profile.name(), ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD);
            ItemStack chosen = icon(customIcon(id), name, false, lore.toArray(new Component[0]));
            lore.add(Component.empty());
            lore.add(t(addToLobby ? "Click to add this bot to your lobby" : "Click to set up a game against it",
                    ChatFormatting.GREEN));
            put(m, slot++, icon(customIcon(id), name, false, lore.toArray(new Component[0])),
                    addToLobby ? x -> addCustomBotToLobby(x, id)
                            : x -> setupPage(x, chosen, y -> playCustomBot(y, id), y -> customPage(y, false, pg)));
        }
        if (pages > 1) {
            if (pg > 0) {
                put(m, 48, icon(Items.ARROW, t("Previous page", ChatFormatting.YELLOW), false),
                        x -> customPage(x, addToLobby, pg - 1));
            }
            put(m, 49, icon(Items.PAPER, t("Page " + (pg + 1) + " of " + pages, ChatFormatting.GRAY), false,
                    line(entries.size() + " bots")), null);
            if (pg < pages - 1) {
                put(m, 50, icon(Items.ARROW, t("Next page", ChatFormatting.YELLOW), false),
                        x -> customPage(x, addToLobby, pg + 1));
            }
        }
        if (addToLobby) back(m, 45, ChessMenus::lobbyPage);
        else back(m, 45, ChessMenus::botsPage);
        openMenu(p, Component.literal("Chess · Custom Bots"), 6, m);
    }

    private static void playCustomBot(ServerPlayer p, String id) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        var entry = ChessMod.bots() == null ? Optional.<com.yourname.chess.bots.BotRoster.Entry>empty()
                : ChessMod.bots().roster().get(id);
        if (entry.isEmpty()) {
            error(p, "That bot is not available.");
            return;
        }
        Color mine = resolve(prefs(p).side);
        p.closeContainer();
        try {
            MatchRoom room = mm.create(p, Perms.isBuilder(p.createCommandSourceStack()));
            if (mine == Color.BLACK) mm.switchTeam(room, p.getUUID(), Color.BLACK);
            mm.addBotProfile(room, entry.get().profile(), mine.opposite());
            mm.start(room);
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
    }

    private static void addCustomBotToLobby(ServerPlayer p, String id) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Optional<MatchRoom> room = mm.activeRoomOf(p.getUUID());
        if (room.isEmpty() || !isHost(p, room.get())) {
            error(p, "Only the host of a lobby can add bots.");
            p.closeContainer();
            return;
        }
        var entry = ChessMod.bots() == null ? Optional.<com.yourname.chess.bots.BotRoster.Entry>empty()
                : ChessMod.bots().roster().get(id);
        if (entry.isEmpty()) {
            error(p, "That bot is not available.");
            return;
        }
        try {
            UUID botId = mm.addBotProfile(room.get(), entry.get().profile(), null);
            mm.broadcast(room.get(), room.get().nameOf(botId) + " joined the "
                    + colourName(room.get().match.colorOf(botId).orElse(Color.BLACK)) + " team.");
            lobbyPage(p);
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
            p.closeContainer();
        }
    }

    private static void playBot(ServerPlayer p, int elo) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Color mine = resolve(prefs(p).side);
        p.closeContainer();
        try {
            MatchRoom room = mm.create(p, Perms.isBuilder(p.createCommandSourceStack()));
            if (mine == Color.BLACK) mm.switchTeam(room, p.getUUID(), Color.BLACK);
            mm.addBot(room, elo, mine.opposite());
            mm.start(room);
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
    }

    private static void addBotToLobby(ServerPlayer p, int elo) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Optional<MatchRoom> room = mm.activeRoomOf(p.getUUID());
        if (room.isEmpty() || !isHost(p, room.get())) {
            error(p, "Only the host of a lobby can add bots.");
            p.closeContainer();
            return;
        }
        try {
            UUID id = mm.addBot(room.get(), elo, null);
            mm.broadcast(room.get(), room.get().nameOf(id) + " joined the "
                    + colourName(room.get().match.colorOf(id).orElse(Color.BLACK)) + " team.");
            lobbyPage(p);
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
            p.closeContainer();
        }
    }

    // ---------------------------------------------------------------- time control

    private static Item timeIcon(TimeControl tc) {
        if (tc.isUnlimited()) return Items.LIME_DYE;
        return switch (tc.category()) {
            case "Bullet" -> Items.FIREWORK_ROCKET;
            case "Blitz" -> Items.CLOCK;
            default -> Items.RECOVERY_COMPASS;
        };
    }

    /** The time control this player would get for a game they start now (their lobby's, or the one they picked). */
    private static TimeControl shownTime(ServerPlayer p, boolean forLobby) {
        MatchManager mm = ChessMod.matches();
        if (mm == null) return TimeControl.UNLIMITED;
        if (forLobby) {
            Optional<MatchRoom> room = mm.activeRoomOf(p.getUUID());
            if (room.isPresent()) return room.get().match.timeControl();
        }
        return mm.timePref(p.getUUID());
    }

    /** The button that opens the time page; its name shows the current choice. */
    private static ItemStack timeButton(ServerPlayer p, boolean forLobby) {
        TimeControl tc = shownTime(p, forLobby);
        return icon(Items.CLOCK, t("Time: " + tc.label(), ChatFormatting.AQUA, ChatFormatting.BOLD), false,
                line(tc.isUnlimited() ? "No clock." : "Each side has " + (tc.initialMs() / 60_000) + " min"
                        + (tc.incrementMs() > 0 ? ", +" + (tc.incrementMs() / 1000) + " s a move." : ".")),
                line("Click to change"));
    }

    /**
     * Picks a time control. {@code forLobby}: sets the time of the lobby you host (and remembers it);
     * otherwise it is remembered for the games and lobbies you create next. Either way it then goes back to
     * {@code back}. Bots follow the same clock: they play on it like anybody else.
     */
    private static void timePage(ServerPlayer p, boolean forLobby, Consumer<ServerPlayer> returnTo) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        TimeControl current = shownTime(p, forLobby);
        Map<Integer, Button> m = new HashMap<>();

        // Slots in PRESETS order: 1+0 sits on row 4; 3+0 to 5+3 on row 3; 10+0, 10+5 on row 4; Unlimited on row 3.
        int[] slots = {29, 20, 21, 22, 23, 32, 33, 24};
        int next = 0;
        for (TimeControl tc : TimeControl.PRESETS) {
            boolean on = tc.equals(current);
            List<Component> lore = new ArrayList<>();
            if (tc.isUnlimited()) {
                lore.add(line("No clock. Take all the time you like."));
            } else {
                lore.add(line(tc.category()));
                lore.add(line((tc.initialMs() / 60_000) + " minute" + (tc.initialMs() / 60_000 == 1 ? "" : "s") + " each side"));
                lore.add(line(tc.incrementMs() > 0 ? "+" + (tc.incrementMs() / 1000) + " seconds after every move"
                        : "no time added per move"));
            }
            lore.add(line(on ? "Selected" : "Click to choose"));
            ChatFormatting colour = tc.isUnlimited() ? ChatFormatting.GREEN : ChatFormatting.GOLD;
            put(m, slots[next++], icon(timeIcon(tc), t(tc.label(), colour, ChatFormatting.BOLD), on, lore.toArray(new Component[0])),
                    x -> chooseTime(x, tc, forLobby, returnTo));
        }
        boolean custom = !TimeControl.PRESETS.contains(current);
        String start = current.isUnlimited() ? "7+4" : current.label();
        Consumer<ServerPlayer> here = x -> timePage(x, forLobby, returnTo);
        put(m, 30, icon(Items.PAPER, t("Another time?", ChatFormatting.YELLOW), custom,
                line(custom ? "Selected: " + current.label() : "Click to type your own"),
                line("(minutes + seconds per move)")),
                x -> TimeAnvil.open(x, start, (y, tc) -> chooseTime(y, tc, forLobby, returnTo), here));
        back(m, 45, returnTo);
        openMenu(p, Component.literal("Chess · Time"), 6, m);
    }

    private static void chooseTime(ServerPlayer p, TimeControl tc, boolean forLobby, Consumer<ServerPlayer> returnTo) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        if (forLobby) {
            Optional<MatchRoom> room = myLobby(p, true);
            if (room.isEmpty()) return;
            try {
                mm.setTimeControl(room.get(), tc);
            } catch (MatchManager.MatchException e) {
                error(p, e.getMessage());
                p.closeContainer();
                return;
            }
        } else {
            mm.setTimePref(p.getUUID(), tc);
        }
        returnTo.accept(p);
    }

    // ---------------------------------------------------------------- create lobby

    private static void createPage(ServerPlayer p) {
        Prefs pr = prefs(p);
        Map<Integer, Button> m = new HashMap<>();
        put(m, 19, setButton(p), x -> setsPage(x, 0));
        sideButton(m, 21, p, ChessMenus::createPage);
        put(m, 23, icon(pr.isPublic ? Items.OAK_DOOR : Items.IRON_DOOR,
                t(pr.isPublic ? "Public lobby" : "Private lobby",
                        pr.isPublic ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD), false,
                line(pr.isPublic ? "Anyone can find it under" : "Only people you invite"),
                line(pr.isPublic ? "Join Match" : "can join"), line("Click to change")), x -> {
                    prefs(x).isPublic = !prefs(x).isPublic;
                    createPage(x);
                });
        put(m, 25, timeButton(p, false), x -> timePage(x, false, ChessMenus::createPage));
        put(m, 29, modeButton(pr.mode, true, null), x -> {
            prefs(x).mode = prefs(x).mode.nextSelectable();
            createPage(x);
        });

        String sideText = switch (pr.side) {
            case WHITE -> "White";
            case BLACK -> "Black";
            case RANDOM -> "a random side";
        };
        put(m, 31, icon(Items.EMERALD, t("Create Lobby", ChatFormatting.GREEN, ChatFormatting.BOLD), true,
                line("You play " + sideText), line(pr.isPublic ? "Public" : "Private"),
                line("Time: " + shownTime(p, false).label()),
                line("Mode: " + pr.mode.displayName()),
                line("A board is built high in the sky.")), ChessMenus::createLobby);
        back(m, 45, ChessMenus::mainMenu);
        openMenu(p, Component.literal("Chess · Create Lobby"), 6, m);
    }

    private static void createLobby(ServerPlayer p) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Prefs pr = prefs(p);
        Color mine = resolve(pr.side);
        p.closeContainer();
        try {
            MatchRoom room = mm.create(p, Perms.isBuilder(p.createCommandSourceStack()));
            if (mine == Color.BLACK) mm.switchTeam(room, p.getUUID(), Color.BLACK);
            if (pr.mode != GameMode.STANDARD) mm.setMode(room, pr.mode);
            if (!pr.isPublic) {
                room.isPublic = false;
                mm.save(room);
            }
            MutableComponent msg = Component.literal(room.label() + " created. You play " + pretty(mine) + ". ")
                    .withStyle(ChatFormatting.GREEN);
            if (!pr.isPublic) {
                msg.append(suggest("[Invite a player]", "/chess invite ")).append(Component.literal(" "));
            }
            msg.append(suggest("[Open lobby menu]", "/chess"));
            say(p, msg);
            if (pr.isPublic) {
                say(p, Component.literal("Anyone can join it from the Join Match menu.")
                        .withStyle(ChatFormatting.GRAY));
            }
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- join

    private static void joinPage(ServerPlayer p) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Map<Integer, Button> m = new HashMap<>();
        int slot = 0;
        for (MatchRoom room : mm.snapshot()) {
            if (room.match.phase() != ChessMatch.Phase.LOBBY || !room.isPublic) continue;
            if (slot >= 45) break; // one page is plenty for now
            int number = room.number;
            put(m, slot++, icon(Items.WHITE_BANNER, t(room.label(), ChatFormatting.AQUA, ChatFormatting.BOLD), false,
                    line("Host: " + (room.host == null ? "nobody" : room.nameOf(room.host))),
                    line("White: " + room.teamNames(Color.WHITE)), line("Black: " + room.teamNames(Color.BLACK)),
                    line("Time: " + MatchManager.describe(room.match.timeControl())),
                    line("Mode: " + room.match.mode().displayName()),
                    line("Click to join")), x -> joinLobby(x, number));
        }
        if (slot == 0) {
            put(m, 22, icon(Items.BARRIER, t("No open lobbies", ChatFormatting.GRAY, ChatFormatting.BOLD), false,
                    line("Create one from the main menu!")), null);
        }
        back(m, 45, ChessMenus::mainMenu);
        openMenu(p, Component.literal("Chess · Join Match"), 6, m, false);
    }

    private static void joinLobby(ServerPlayer p, int number) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Optional<MatchRoom> room = mm.get(number);
        if (room.isEmpty() || !room.get().isPublic) {
            error(p, "That lobby is no longer open.");
            joinPage(p);
            return;
        }
        p.closeContainer();
        try {
            Color team = mm.join(room.get(), p);
            mm.broadcast(room.get(), p.getName().getString() + " joined the " + colourName(team)
                    + " team of " + room.get().label() + ".");
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- chess sets

    private static final int SET_PAGE_SIZE = 45;

    /** The item shown for a set: the block from its set_info.json, or a quartz block if that name is not an item. */
    private static Item iconItem(String name) {
        Identifier id = Identifier.tryParse(name);
        Item item = id == null ? null : BuiltInRegistries.ITEM.getValue(id);
        return item == null || item == Items.AIR ? Items.QUARTZ_BLOCK : item;
    }

    /** The set this player would get right now: their lobby's set if they host one, else their saved choice. */
    private static String currentSet(ServerPlayer p) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return SetIds.DEFAULT;
        MatchManager mm = ChessMod.matches();
        if (mm != null) {
            Optional<MatchRoom> room = mm.roomOf(p.getUUID());
            if (room.isPresent() && p.getUUID().equals(room.get().host)) return room.get().board.set();
        }
        return store.preferred(p.getUUID());
    }

    /** The "Chess Sets" button shown on other pages, with the current set in its description. */
    private static ItemStack setButton(ServerPlayer p) {
        TemplateStore store = ChessMod.templates();
        String name = store == null ? "Original" : store.info(currentSet(p)).name();
        return icon(Items.ENDER_CHEST, t("Chess Sets", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD), false,
                line("Choose how the pieces look."), line("Current: " + name));
    }

    /** One page of sets. Hovering a set shows its name and description, then "Click To Use". */
    private static void setsPage(ServerPlayer p, int page) {
        MatchManager mm = manager(p);
        TemplateStore store = ChessMod.templates();
        if (mm == null || store == null) return;
        List<SetInfo> all = store.sets();
        int pages = Math.max(1, (all.size() + SET_PAGE_SIZE - 1) / SET_PAGE_SIZE);
        int pg = Math.max(0, Math.min(page, pages - 1));
        String current = currentSet(p);

        Map<Integer, Button> m = new HashMap<>();
        int from = pg * SET_PAGE_SIZE;
        for (int i = from; i < Math.min(all.size(), from + SET_PAGE_SIZE); i++) {
            SetInfo set = all.get(i);
            boolean selected = set.id().equals(current);
            List<Component> lore = new java.util.ArrayList<>();
            for (String l : SetIds.wrap(set.description(), 34)) lore.add(line(l));
            lore.add(Component.empty());
            lore.add(t("Click To Use", ChatFormatting.GREEN, ChatFormatting.BOLD));
            if (selected) lore.add(t("Currently selected", ChatFormatting.YELLOW));
            ItemStack stack = icon(iconItem(set.icon()), t(set.name(), ChatFormatting.WHITE, ChatFormatting.BOLD),
                    selected, lore.toArray(new Component[0]));
            put(m, i - from, stack, x -> chooseSet(x, set.id(), pg));
        }
        int rows = 6;
        back(m, 45, ChessMenus::mainMenu);
        if (pg > 0) {
            put(m, 48, icon(Items.ARROW, t("Previous page", ChatFormatting.YELLOW), false), x -> setsPage(x, pg - 1));
        }
        put(m, 49, icon(Items.PAPER, t("Page " + (pg + 1) + " of " + pages, ChatFormatting.GRAY), false,
                line(all.size() + " sets")), null);
        if (pg < pages - 1) {
            put(m, 50, icon(Items.ARROW, t("Next page", ChatFormatting.YELLOW), false), x -> setsPage(x, pg + 1));
        }
        put(m, 53, icon(Items.BARRIER, t("Close", ChatFormatting.RED), false), ServerPlayer::closeContainer);
        openMenu(p, Component.literal("Chess Sets"), rows, m, false);
    }

    private static void chooseSet(ServerPlayer p, String setId, int page) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        try {
            say(p, Component.literal(mm.useSet(p, setId)).withStyle(ChatFormatting.GREEN));
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
        setsPage(p, page);
    }

    // ---------------------------------------------------------------- your lobby

    private static void lobbyPage(ServerPlayer p) {
        MatchManager mm = manager(p);
        if (mm == null) return;
        Optional<MatchRoom> found = mm.activeRoomOf(p.getUUID());
        if (found.isEmpty() || found.get().match.phase() != ChessMatch.Phase.LOBBY) {
            mainMenu(p);
            return;
        }
        MatchRoom room = found.get();
        boolean host = isHost(p, room);
        Color mine = room.match.colorOf(p.getUUID()).orElse(Color.WHITE);
        Map<Integer, Button> m = new HashMap<>();

        put(m, 4, icon(Items.OAK_SIGN, t(room.label(), ChatFormatting.YELLOW, ChatFormatting.BOLD), false,
                line("White: " + room.teamNames(Color.WHITE)), line("Black: " + room.teamNames(Color.BLACK)),
                line(room.isPublic ? "Public" : "Invite only"),
                line("Time: " + MatchManager.describe(room.match.timeControl())),
                line("Mode: " + room.match.mode().displayName())), null);

        if (host) {
            put(m, 10, icon(Items.LIME_CONCRETE, t("Start match", ChatFormatting.GREEN, ChatFormatting.BOLD), true,
                    line("Needs a player on each side.")), ChessMenus::startLobby);
            if (room.match.mode().allowsBots()) {
                put(m, 11, icon(Items.ARMOR_STAND, t("Add a bot", ChatFormatting.GOLD, ChatFormatting.BOLD), false,
                        line("Pick a bot for the lobby.")), x -> eloPage(x, true));
            } else {
                put(m, 11, icon(Items.BARRIER, t("Add a bot", ChatFormatting.DARK_GRAY, ChatFormatting.BOLD), false,
                        line("Bots only play standard chess."), line("Not available in " + room.match.mode().displayName() + ".")),
                        null);
            }
            put(m, 12, icon(Items.RED_CONCRETE, t("Remove a bot", ChatFormatting.RED, ChatFormatting.BOLD), false,
                    line("Removes the most recent bot.")), ChessMenus::removeBotFromLobby);
        }
        put(m, 13, icon(mine == Color.WHITE ? Items.BLACK_CONCRETE : Items.WHITE_CONCRETE,
                t("Switch to " + pretty(mine.opposite()), ChatFormatting.WHITE, ChatFormatting.BOLD), false,
                line("You are on the " + colourName(mine) + " team.")), ChessMenus::switchSide);
        if (host) {
            put(m, 14, icon(room.isPublic ? Items.OAK_DOOR : Items.IRON_DOOR,
                    t(room.isPublic ? "Public: click for invite only" : "Invite only: click for public",
                            ChatFormatting.AQUA, ChatFormatting.BOLD), false), ChessMenus::toggleVisibility);
        }
        put(m, 15, icon(Items.PAPER, t("Invite a player", ChatFormatting.AQUA, ChatFormatting.BOLD), false,
                line("Puts the command in chat")), ChessMenus::inviteHint);
        put(m, 16, icon(Items.OAK_DOOR, t("Leave lobby", ChatFormatting.RED, ChatFormatting.BOLD), false),
                ChessMenus::leaveLobby);
        if (host) {
            put(m, 17, icon(Items.TNT, t("Close lobby", ChatFormatting.DARK_RED, ChatFormatting.BOLD), false,
                    line("Removes the board.")), ChessMenus::closeLobby);
        }
        if (host) put(m, 9, setButton(p), x -> setsPage(x, 0));
        if (host) put(m, 22, timeButton(p, true), x -> timePage(x, true, ChessMenus::lobbyPage));
        if (host) {
            String why = room.bots.isEmpty() ? null : "Remove the bots first to change it.";
            put(m, 23, modeButton(room.match.mode(), room.bots.isEmpty(), why), ChessMenus::cycleLobbyMode);
        }
        back(m, 18, ChessMenus::mainMenu);
        openMenu(p, Component.literal("Chess · Your Lobby"), 3, m);
    }

    private static Optional<MatchRoom> myLobby(ServerPlayer p, boolean hostOnly) {
        MatchManager mm = manager(p);
        if (mm == null) return Optional.empty();
        Optional<MatchRoom> room = mm.activeRoomOf(p.getUUID());
        if (room.isEmpty() || room.get().match.phase() != ChessMatch.Phase.LOBBY) {
            error(p, "You are not in a lobby.");
            p.closeContainer();
            return Optional.empty();
        }
        if (hostOnly && !isHost(p, room.get())) {
            error(p, "Only the host can do that.");
            p.closeContainer();
            return Optional.empty();
        }
        return room;
    }

    private static void startLobby(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, true);
        if (room.isEmpty()) return;
        p.closeContainer();
        try {
            ChessMod.matches().start(room.get());
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
    }

    private static void cycleLobbyMode(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, true);
        if (room.isEmpty()) return;
        try {
            ChessMod.matches().setMode(room.get(), room.get().match.mode().nextSelectable());
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
        lobbyPage(p);
    }

    private static void removeBotFromLobby(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, true);
        if (room.isEmpty()) return;
        try {
            Optional<String> removed = ChessMod.matches().removeBot(room.get(), null);
            if (removed.isEmpty()) {
                error(p, "There is no bot in this lobby.");
            } else {
                say(p, Component.literal(removed.get() + " was removed.").withStyle(ChatFormatting.GRAY));
            }
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
        lobbyPage(p);
    }

    private static void switchSide(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, false);
        if (room.isEmpty()) return;
        MatchManager mm = ChessMod.matches();
        Color now = room.get().match.colorOf(p.getUUID()).orElse(Color.WHITE);
        try {
            mm.switchTeam(room.get(), p.getUUID(), now.opposite());
            mm.broadcast(room.get(), p.getName().getString() + " switched to the "
                    + colourName(now.opposite()) + " team.");
        } catch (MatchManager.MatchException e) {
            error(p, e.getMessage());
        }
        lobbyPage(p);
    }

    private static void toggleVisibility(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, true);
        if (room.isEmpty()) return;
        room.get().isPublic = !room.get().isPublic;
        ChessMod.matches().save(room.get());
        lobbyPage(p);
    }

    private static void inviteHint(ServerPlayer p) {
        p.closeContainer();
        say(p, Component.literal("Invite someone: ").withStyle(ChatFormatting.GRAY)
                .append(suggest("[/chess invite <player>]", "/chess invite ")));
    }

    private static void leaveLobby(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, false);
        if (room.isEmpty()) return;
        p.closeContainer();
        ChessMod.matches().removePlayer(room.get(), p.getUUID(), "left " + room.get().label());
        say(p, Component.literal("You left " + room.get().label() + ".").withStyle(ChatFormatting.GRAY));
    }

    private static void closeLobby(ServerPlayer p) {
        Optional<MatchRoom> room = myLobby(p, true);
        if (room.isEmpty()) return;
        p.closeContainer();
        String label = room.get().label();
        ChessMod.matches().disband(room.get());
        say(p, Component.literal(label + " was closed and the board was removed. The original blocks are back.")
                .withStyle(ChatFormatting.GRAY));
    }
}
