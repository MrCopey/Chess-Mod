package com.yourname.chess.mc.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.yourname.chess.engine.Position;
import com.yourname.chess.match.GameRecord;
import com.yourname.chess.match.HistoryQuery;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.Perms;
import com.yourname.chess.mc.match.MatchManager;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerPlayer;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Staff-only game history: {@code /chess history}. Lists saved games (newest first), searches them with plain
 * words, and shows one game in detail with a click-to-copy move list (PGN).
 *
 * <pre>
 *   /chess history                       newest games
 *   /chess history find Steve vs Alex 7d who, against whom, roughly when
 *   /chess history page 2                next page of the last list
 *   /chess history show 17               details and move list of game #17
 * </pre>
 */
public final class HistoryCommands {
    private HistoryCommands() {}

    private static final int PAGE_SIZE = 8;
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    /** Each staff member's most recent search, so "page 2" and the Next/Prev buttons continue it. */
    private static final Map<UUID, HistoryQuery> LAST = new HashMap<>();
    private static final UUID CONSOLE = new UUID(0, 0);

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("history")
                .requires(Perms::isBuilder)
                .executes(ctx -> list(ctx, HistoryQuery.all(), 1))
                .then(Commands.literal("find")
                        .then(Commands.argument("who", StringArgumentType.greedyString())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(recentNames(), b))
                                .executes(HistoryCommands::find)))
                .then(Commands.literal("page")
                        .then(Commands.argument("n", IntegerArgumentType.integer(1))
                                .executes(HistoryCommands::page)))
                .then(Commands.literal("show")
                        .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(recentIds(), b))
                                .executes(HistoryCommands::show)));
    }

    // ---------------------------------------------------------------- commands

    private static int find(CommandContext<CommandSourceStack> ctx) {
        try {
            return list(ctx, HistoryQuery.parse(StringArgumentType.getString(ctx, "who")), 1);
        } catch (HistoryQuery.QueryException e) {
            return fail(ctx, e.getMessage() + " Example: /chess history find Steve vs Alex 7d");
        }
    }

    private static int page(CommandContext<CommandSourceStack> ctx) {
        HistoryQuery q = LAST.getOrDefault(keyOf(ctx), HistoryQuery.all());
        return list(ctx, q, IntegerArgumentType.getInteger(ctx, "n"));
    }

    private static int list(CommandContext<CommandSourceStack> ctx, HistoryQuery query, int page) {
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");
        LAST.put(keyOf(ctx), query);

        long now = System.currentTimeMillis();
        List<GameRecord> found = query.run(mm.history().all(), now);
        if (found.isEmpty()) {
            return fail(ctx, "No saved games match (" + query.describe() + ").");
        }
        int pages = HistoryQuery.pageCount(found.size(), PAGE_SIZE);
        int shown = Math.max(1, Math.min(page, pages));

        send(ctx, Component.literal("Chess history: " + query.describe() + " - " + found.size() + " game(s), page "
                + shown + "/" + pages + " (times are server time, " + ZoneId.systemDefault().getId() + ")")
                .withStyle(ChatFormatting.GOLD));
        for (GameRecord r : HistoryQuery.page(found, shown, PAGE_SIZE)) send(ctx, row(r, now));

        MutableComponent nav = Component.literal("");
        if (shown > 1) nav.append(button("[< Newer]", "/chess history page " + (shown - 1), "Previous page"));
        if (shown > 1 && shown < pages) nav.append(Component.literal("  "));
        if (shown < pages) nav.append(button("[Older >]", "/chess history page " + (shown + 1), "Next page"));
        if (shown > 1 || shown < pages) send(ctx, nav);
        send(ctx, Component.literal("Click a game, or type /chess history show <number>, for details.")
                .withStyle(ChatFormatting.DARK_GRAY));
        return found.size();
    }

    private static int show(CommandContext<CommandSourceStack> ctx) {
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");
        int id = IntegerArgumentType.getInteger(ctx, "id");
        Optional<GameRecord> found = mm.history().get(id);
        if (found.isEmpty()) return fail(ctx, "There is no saved game #" + id + ". Use /chess history to see the list.");
        GameRecord r = found.get();
        long now = System.currentTimeMillis();

        send(ctx, Component.literal("Game #" + r.id).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
                .append(Component.literal("  (played in match #" + r.matchNumber + ")").withStyle(ChatFormatting.GRAY)));
        send(ctx, field("Finished: ", TIME.format(Instant.ofEpochMilli(r.endedAtMillis)) + " "
                + ZoneId.systemDefault().getId() + " (" + HistoryQuery.ago(now, r.endedAtMillis) + ")"));
        send(ctx, field("White: ", sideComponent(r.white)));
        send(ctx, field("Black: ", sideComponent(r.black)));
        send(ctx, field("Result: ", r.resultTag() + "  " + r.resultText()));
        send(ctx, field("Time: ", r.timeControlText()));
        if (r.modeEnum() != com.yourname.chess.engine.GameMode.STANDARD) send(ctx, field("Mode: ", r.modeEnum().displayName()));
        send(ctx, field("Length: ", r.moveCount() + " move(s), " + r.moves.size() + " half-moves"
                + (Position.START_FEN.equals(r.startFen) ? "" : ", started from a custom position")));

        try {
            send(ctx, field("Moves: ", r.moveText()));
            send(ctx, copyButton(r.pgn()));
        } catch (RuntimeException e) {
            send(ctx, Component.literal("The saved moves of this game could not be read: " + e.getMessage())
                    .withStyle(ChatFormatting.RED));
        }
        return 1;
    }

    // ---------------------------------------------------------------- building blocks

    private static Component row(GameRecord r, long now) {
        MutableComponent line = Component.literal("#" + r.id + " ").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
                .append(Component.literal(TIME.format(Instant.ofEpochMilli(r.endedAtMillis))
                        + " (" + HistoryQuery.ago(now, r.endedAtMillis) + ")  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(r.whiteNames()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" (W) vs ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(r.blackNames()).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" (B)  ").withStyle(ChatFormatting.GRAY))
                .append(Component.literal(r.resultTag()).withStyle(ChatFormatting.AQUA))
                .append(Component.literal("  " + r.moveCount() + " moves").withStyle(ChatFormatting.GRAY));
        return line.withStyle(Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand("/chess history show " + r.id))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("Click for details and the move list"))));
    }

    /** Names of one side, with the players' ids available by hovering (names can change, ids cannot). */
    private static Component sideComponent(List<GameRecord.Player> side) {
        MutableComponent out = Component.literal("");
        for (int i = 0; i < side.size(); i++) {
            GameRecord.Player p = side.get(i);
            if (i > 0) out.append(Component.literal(" & "));
            String tip = p.uuid != null ? "ID: " + p.uuid : "Bot (about Elo " + p.botElo + ")";
            out.append(Component.literal(p.name == null ? "?" : p.name).withStyle(Style.EMPTY
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(tip)))));
        }
        if (side.isEmpty()) out.append(Component.literal("nobody"));
        return out;
    }

    private static Component field(String label, String value) {
        return field(label, Component.literal(value));
    }

    private static Component field(String label, Component value) {
        return Component.literal(label).withStyle(ChatFormatting.GRAY).append(value);
    }

    private static Component button(String text, String command, String hover) {
        return Component.literal(text).withStyle(Style.EMPTY
                .withColor(ChatFormatting.AQUA)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(hover))));
    }

    private static Component copyButton(String pgn) {
        return Component.literal("[Click to copy the move list]").withStyle(Style.EMPTY
                .withColor(ChatFormatting.AQUA)
                .withBold(true)
                .withUnderlined(true)
                .withClickEvent(new ClickEvent.CopyToClipboard(pgn))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(
                        "Copies the whole game in standard PGN format.\nPaste it into a chess move-checker website."))));
    }

    // ---------------------------------------------------------------- helpers

    private static UUID keyOf(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer p = ctx.getSource().getPlayer();
        return p == null ? CONSOLE : p.getUUID();
    }

    private static List<String> recentIds() {
        List<String> out = new ArrayList<>();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return out;
        List<GameRecord> all = HistoryQuery.all().run(mm.history().all(), System.currentTimeMillis());
        for (int i = 0; i < Math.min(20, all.size()); i++) out.add(String.valueOf(all.get(i).id));
        return out;
    }

    /** Human names from recent games, to help typing a search. */
    private static List<String> recentNames() {
        List<String> out = new ArrayList<>();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return out;
        List<GameRecord> all = HistoryQuery.all().run(mm.history().all(), System.currentTimeMillis());
        for (int i = 0; i < Math.min(100, all.size()); i++) {
            for (List<GameRecord.Player> side : List.of(all.get(i).white, all.get(i).black)) {
                for (GameRecord.Player p : side) {
                    if (p.uuid != null && p.name != null && !out.contains(p.name)) out.add(p.name);
                }
            }
        }
        return out;
    }

    private static void send(CommandContext<CommandSourceStack> ctx, Component message) {
        ctx.getSource().sendSuccess(() -> message, false);
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendFailure(Component.literal(message));
        return 0;
    }
}
