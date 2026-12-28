package com.yourname.chess.mc.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.yourname.chess.match.SetIds;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.Perms;
import com.yourname.chess.mc.template.SetInfo;
import com.yourname.chess.mc.template.TemplateStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /chess set ...}: the dev side of Chess Sets (builders only). A set is a style of the 12 pieces, kept in
 * its own folder chess_1, chess_2, ... with a {@code set_info.json}. Typical use:
 * <pre>
 *   /chess set create "2D Chess Pieces" "Flat pieces built in the 7 x 7 footprint." minecraft:white_concrete
 *   /chess piece create white pawn ... /chess piece save white pawn    (saves into the set you are editing)
 *   /chess piece export all                                            (copies into src/main/resources)
 * </pre>
 * Players choose a set from the menu ({@code /chess}); nothing here changes a match in progress.
 */
public final class SetCommands {
    private SetCommands() {}

    /** The set each builder is editing with /chess piece ... (not saved; the original set until they pick one). */
    private static final Map<UUID, String> EDITING = new HashMap<>();
    private static final UUID CONSOLE = new UUID(0, 0);

    public static String editing(CommandSourceStack source) {
        String id = EDITING.getOrDefault(key(source), SetIds.DEFAULT);
        TemplateStore store = ChessMod.templates();
        return store != null && store.exists(id) ? id : SetIds.DEFAULT;
    }

    private static UUID key(CommandSourceStack source) {
        return source.getEntity() != null ? source.getEntity().getUUID() : CONSOLE;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("set")
                .requires(Perms::isBuilder)
                .then(Commands.literal("list").executes(SetCommands::list))
                .then(Commands.literal("info").executes(SetCommands::info))
                .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .executes(ctx -> create(ctx, ""))
                                .then(Commands.argument("description", StringArgumentType.string())
                                        .executes(ctx -> create(ctx, SetInfo.DEFAULT_ICON))
                                        .then(Commands.argument("icon", StringArgumentType.word())
                                                .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                        List.of("minecraft:quartz_block", "minecraft:white_concrete",
                                                                "minecraft:black_concrete", "minecraft:gold_block"), b))
                                                .executes(ctx -> create(ctx, StringArgumentType.getString(ctx, "icon")))))))
                .then(Commands.literal("edit")
                        .then(Commands.argument("set", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(setIds(), b))
                                .executes(SetCommands::edit)))
                // greedyString takes everything after the word, spaces included, so no quotes are needed here
                .then(Commands.literal("name")
                        .then(Commands.argument("text", StringArgumentType.greedyString()).executes(ctx -> change(ctx, "name"))))
                .then(Commands.literal("describe")
                        .then(Commands.argument("text", StringArgumentType.greedyString()).executes(ctx -> change(ctx, "description"))))
                .then(Commands.literal("icon")
                        .then(Commands.argument("item", StringArgumentType.word()).executes(ctx -> change(ctx, "icon"))));
    }

    private static List<String> setIds() {
        TemplateStore store = ChessMod.templates();
        return store == null ? List.of() : store.sets().stream().map(SetInfo::id).toList();
    }

    // ---------------------------------------------------------------- actions

    private static int list(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        String current = editing(ctx.getSource());
        StringBuilder sb = new StringBuilder("Chess Sets:");
        for (SetInfo s : store.sets()) {
            sb.append("\n  ").append(s.id()).append("  \"").append(s.name()).append("\"  ")
                    .append(s.bundled() ? "[in the mod]" : "[this world only, not exported yet]")
                    .append(s.id().equals(current) ? "  <- you are editing this one" : "");
        }
        ok(ctx, sb.toString());
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        SetInfo s = store.info(editing(ctx.getSource()));
        ok(ctx, "You are editing " + s.id() + "\n  Name: " + s.name() + "\n  Description: " + s.description()
                + "\n  Menu block: " + s.icon());
        return 1;
    }

    private static int create(CommandContext<CommandSourceStack> ctx, String iconOrEmpty) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        String name = StringArgumentType.getString(ctx, "name").trim();
        if (name.isEmpty()) return fail(ctx, "The set needs a name.");
        String description = hasArg(ctx, "description") ? StringArgumentType.getString(ctx, "description").trim() : "";
        String icon = iconOrEmpty.isEmpty() ? SetInfo.DEFAULT_ICON : iconOrEmpty;
        String badIcon = checkIcon(icon);
        if (badIcon != null) return fail(ctx, badIcon);
        try {
            SetInfo made = store.createSet(name, description, icon);
            EDITING.put(key(ctx.getSource()), made.id());
            ok(ctx, "Created " + made.id() + " \"" + made.name() + "\" in this world and switched you to editing it.\n"
                    + "Build each piece (7 x 7 floor), then /chess piece create <colour> <piece> and /chess piece save <colour> <piece>. "
                    + "They are saved into " + made.id() + ". When all 12 are done, run /chess piece export all to copy the set, "
                    + "with its set_info.json, into src/main/resources. Pieces you skip use the original set's piece.");
            return 1;
        } catch (IOException e) {
            return fail(ctx, "Could not create the set: " + e.getMessage());
        }
    }

    private static boolean hasArg(CommandContext<CommandSourceStack> ctx, String name) {
        try {
            StringArgumentType.getString(ctx, name);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static int edit(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        String id = StringArgumentType.getString(ctx, "set");
        if (!store.exists(id)) {
            return fail(ctx, "There is no set called '" + id + "'. Use /chess set list, or /chess set create.");
        }
        EDITING.put(key(ctx.getSource()), id);
        SetInfo s = store.info(id);
        ok(ctx, "Now editing " + id + " \"" + s.name() + "\". /chess piece save, preview, list, delete and export all work on this set.");
        return 1;
    }

    private static int change(CommandContext<CommandSourceStack> ctx, String field) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        SetInfo s = store.info(editing(ctx.getSource()));
        String value = StringArgumentType.getString(ctx, field.equals("icon") ? "item" : "text").trim();
        if (value.isEmpty()) return fail(ctx, "That cannot be empty.");
        if (field.equals("icon")) {
            String bad = checkIcon(value);
            if (bad != null) return fail(ctx, bad);
        }
        SetInfo updated = new SetInfo(s.id(),
                field.equals("name") ? value : s.name(),
                field.equals("description") ? value : s.description(),
                field.equals("icon") ? value : s.icon(), s.bundled());
        try {
            store.writeInfo(updated);
        } catch (IOException e) {
            return fail(ctx, "Could not save: " + e.getMessage());
        }
        ok(ctx, "Updated " + s.id() + " in this world (" + field + ": " + value + "). Run /chess piece export all to copy it "
                + "into src/main/resources.");
        return 1;
    }

    /** Null when the icon is a real item, otherwise a message for the user. */
    private static String checkIcon(String icon) {
        Identifier id = Identifier.tryParse(icon);
        if (id == null || BuiltInRegistries.ITEM.getOptional(id).isEmpty()) {
            return "'" + icon + "' is not an item. Use something like minecraft:quartz_block.";
        }
        return null;
    }

    private static void ok(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendFailure(Component.literal(message));
        return 0;
    }
}
