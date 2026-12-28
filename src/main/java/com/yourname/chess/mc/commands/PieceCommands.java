package com.yourname.chess.mc.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.PieceId;
import com.yourname.chess.mc.Perms;
import com.yourname.chess.mc.select.SelectionManager;
import com.yourname.chess.mc.select.SelectionTool;
import com.yourname.chess.mc.template.PieceExporter;
import com.yourname.chess.mc.template.PreviewManager;
import com.yourname.chess.mc.template.SetInfo;
import com.yourname.chess.mc.template.TemplateStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /chess piece ...}: build, save, preview and manage the 12 piece templates of the set you are editing
 * (builders only). Pick the set with {@code /chess set edit <id>}; until you do, it is the original set, chess_1.
 */
public final class PieceCommands {
    private PieceCommands() {}

    @FunctionalInterface
    private interface PieceAction {
        int run(CommandContext<CommandSourceStack> ctx, PieceId id) throws CommandSyntaxException;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("piece")
                .requires(Perms::isBuilder)
                .then(withPiece("create", PieceCommands::create))
                .then(Commands.literal("pos1").executes(ctx -> setPos(ctx, true)))
                .then(Commands.literal("pos2").executes(ctx -> setPos(ctx, false)))
                .then(withPiece("save", PieceCommands::save))
                .then(withPiece("preview", PieceCommands::preview)
                        .then(Commands.literal("clear").executes(PieceCommands::previewClear)))
                .then(Commands.literal("list").executes(PieceCommands::list))
                .then(withPiece("delete", PieceCommands::delete))
                .then(Commands.literal("reload").executes(PieceCommands::reload))
                .then(withPiece("export", PieceCommands::export)
                        .then(Commands.literal("all").executes(PieceCommands::exportAll)))
                .then(Commands.literal("verify").executes(PieceCommands::verify));
    }

    /** literal &lt;colour&gt; &lt;piece&gt; with tab completion, resolved into a {@link PieceId}. */
    private static LiteralArgumentBuilder<CommandSourceStack> withPiece(String literal, PieceAction action) {
        return Commands.literal(literal).then(
                Commands.argument("colour", StringArgumentType.word())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(PieceId.colourNames(), b))
                        .then(Commands.argument("piece", StringArgumentType.word())
                                .suggests((c, b) -> SharedSuggestionProvider.suggest(PieceId.pieceNames(), b))
                                .executes(ctx -> {
                                    String colour = StringArgumentType.getString(ctx, "colour");
                                    String piece = StringArgumentType.getString(ctx, "piece");
                                    Optional<PieceId> id = PieceId.parse(colour, piece);
                                    if (id.isEmpty()) {
                                        return fail(ctx, "Unknown piece '" + colour + " " + piece
                                                + "'. Colours: white, black. Pieces: pawn, knight, bishop, rook, queen, king.");
                                    }
                                    return action.run(ctx, id.get());
                                })));
    }

    // ---------------------------------------------------------------- actions

    private static int create(CommandContext<CommandSourceStack> ctx, PieceId id) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        SelectionManager.startSession(player.getUUID());
        boolean given = player.getInventory().add(SelectionTool.create());
        ok(ctx, "Building " + id.fileName() + " for " + setLabel(ctx) + ". "
                + (given ? "You received the Chess Selection Tool (a golden hoe). " : "Your inventory is full, so no tool was given; use /chess piece pos1 and pos2 instead. ")
                + "Left-click a block for corner 1, right-click for corner 2 (or stand in a block and run "
                + "/chess piece pos1 / pos2). Then run /chess piece save " + id.color().name().toLowerCase()
                + " " + id.type().name().toLowerCase() + ".");
        return 1;
    }

    private static int setPos(CommandContext<CommandSourceStack> ctx, boolean first) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        SelectionManager.startSession(player.getUUID());
        SelectionTool.handleClick(player, (ServerLevel) player.level(), player.blockPosition(), first);
        return 1;
    }

    private static int save(CommandContext<CommandSourceStack> ctx, PieceId id) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");

        Optional<SelectionManager.Selection> sel = SelectionManager.get(player.getUUID());
        if (sel.isEmpty()) return fail(ctx, "Set both corners first (selection tool, or /chess piece pos1 and pos2).");
        ServerLevel level = (ServerLevel) player.level();
        if (!level.dimension().identifier().toString().equals(sel.get().dimension)) {
            return fail(ctx, "Your selection is in a different dimension.");
        }

        SelectionManager.Area area = SelectionManager.areaOf(sel.get());
        Vec3i size = area.size();
        if (size.getX() > TemplateStore.MAX_EDGE || size.getY() > TemplateStore.MAX_EDGE || size.getZ() > TemplateStore.MAX_EDGE) {
            return fail(ctx, "Selection is " + dims(size) + "; no side may exceed " + TemplateStore.MAX_EDGE + " blocks.");
        }
        if (area.volume() > TemplateStore.MAX_VOLUME) {
            return fail(ctx, "Selection has " + area.volume() + " blocks; the limit is " + TemplateStore.MAX_VOLUME + ".");
        }

        try {
            StructureTemplate template = store.capture(level, area.min(), size);
            store.save(setOf(ctx), id, template);
        } catch (IOException | RuntimeException e) {
            return fail(ctx, "Could not save " + id.fileName() + ": " + e.getMessage());
        }
        String warn = footprintWarning(size);
        ok(ctx, "Saved " + id.fileName() + " (" + dims(size) + ") in " + setLabel(ctx) + " of this world. Nothing was changed in the world. "
                + "Use /chess piece preview to inspect it." + warn);
        return 1;
    }

    private static int preview(CommandContext<CommandSourceStack> ctx, PieceId id) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        PreviewManager previews = ChessMod.previews();
        TemplateStore store = ChessMod.templates();
        if (store == null || previews == null) return fail(ctx, "Chess is not ready yet.");

        Optional<TemplateStore.Loaded> loaded;
        try {
            loaded = store.get(setOf(ctx), id);
        } catch (IllegalStateException e) {
            return fail(ctx, e.getMessage());
        }
        if (loaded.isEmpty()) {
            return fail(ctx, id.fileName() + " has not been saved yet in " + setLabel(ctx) + " and none is bundled in the mod.");
        }
        try {
            String size = previews.place((ServerLevel) player.level(), player, loaded.get().template());
            ok(ctx, "Previewing " + id.fileName() + " of " + setLabel(ctx) + " (" + size + ", from the "
                    + (loaded.get().source() == TemplateStore.Source.WORLD ? "world" : "mod JAR")
                    + "). Run /chess piece preview clear to remove it.");
            return 1;
        } catch (PreviewManager.PreviewException e) {
            return fail(ctx, e.getMessage());
        }
    }

    private static int previewClear(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        PreviewManager previews = ChessMod.previews();
        if (previews == null) return fail(ctx, "Chess is not ready yet.");
        int n = previews.clear(ctx.getSource().getServer(), player.getUUID());
        ok(ctx, n == 0 ? "You have no active preview." : "Preview removed.");
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        StringBuilder sb = new StringBuilder("Pieces of " + setLabel(ctx) + ":");
        for (Map.Entry<PieceId, Optional<TemplateStore.Loaded>> e : store.status(setOf(ctx)).entrySet()) {
            sb.append("\n  ").append(e.getKey().fileName()).append(": ");
            if (e.getValue().isEmpty()) {
                sb.append("not saved (the original set's piece is used instead)");
            } else {
                TemplateStore.Loaded l = e.getValue().get();
                sb.append(dims(l.template().getSize())).append(l.source() == TemplateStore.Source.WORLD ? "  [world]" : "  [bundled in mod]");
            }
        }
        ok(ctx, sb.toString());
        return 1;
    }

    private static int delete(CommandContext<CommandSourceStack> ctx, PieceId id) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        try {
            if (!store.delete(setOf(ctx), id)) return fail(ctx, id.fileName() + " has no saved world template in " + setLabel(ctx) + " to delete.");
        } catch (IOException e) {
            return fail(ctx, "Could not delete: " + e.getMessage());
        }
        ok(ctx, "Deleted the world template for " + id.fileName() + ". A bundled version, if any, is used again.");
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        store.reload();
        long found = store.status(setOf(ctx)).values().stream().filter(Optional::isPresent).count();
        ok(ctx, "Reloaded. " + found + " of 12 pieces available in " + setLabel(ctx) + ".");
        return 1;
    }


    // ---------------------------------------------------------------- export and verify

    private static String footprintWarning(Vec3i size) {
        int f = TemplateStore.FOOTPRINT;
        if (size.getX() == f && size.getZ() == f) return "";
        return "\nWARNING: pieces are expected to be " + f + " x " + f + " on the floor, but this one is "
                + size.getX() + " x " + size.getZ() + ", so it will not sit centred in a square.";
    }

    private static int export(CommandContext<CommandSourceStack> ctx, PieceId id) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        PieceExporter.Target target = PieceExporter.target();
        try {
            String set = setOf(ctx);
            Optional<java.nio.file.Path> out = PieceExporter.export(store, set, id, target);
            if (out.isEmpty()) {
                return fail(ctx, id.fileName() + " has no saved world template in " + setLabel(ctx) + " to export. Save it first "
                        + "(/chess piece save), or it may already be bundled.");
            }
            PieceExporter.exportInfo(store, set, target);
            ok(ctx, "Exported " + id.fileName() + " to " + out.get() + "\n" + nextSteps(target));
            return 1;
        } catch (IOException e) {
            return fail(ctx, "Export failed: " + e.getMessage());
        }
    }

    private static int exportAll(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        PieceExporter.Target target = PieceExporter.target();
        StringBuilder missing = new StringBuilder();
        int done = 0;
        String set = setOf(ctx);
        try {
            for (PieceId id : PieceId.all()) {
                if (PieceExporter.export(store, set, id, target).isPresent()) done++;
                else missing.append(missing.length() == 0 ? "" : ", ").append(id.fileName());
            }
            PieceExporter.exportInfo(store, set, target);
        } catch (IOException e) {
            return fail(ctx, "Export failed after " + done + " pieces: " + e.getMessage());
        }
        ok(ctx, "Exported " + done + " of 12 pieces of " + setLabel(ctx) + " to " + target.piecesDir().resolve(set)
                + (missing.length() > 0 ? "\nNo saved world template for: " + missing : "")
                + "\n" + nextSteps(target));
        return done > 0 ? 1 : 0;
    }

    private static String nextSteps(PieceExporter.Target target) {
        return target.intoProjectSources()
                ? "These are now in your project's src/main/resources (data/chess/structures/pieces/<set>/). Run ./gradlew build to bundle them into the JAR."
                : "Copy the 'data' folder from chess_export into the project's src/main/resources, then run ./gradlew build.";
    }

    /** Checks what is bundled inside this running mod JAR (every set), ignoring world copies. */
    private static int verify(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        if (store == null) return fail(ctx, "Chess is not ready yet.");
        StringBuilder sb = new StringBuilder("Chess Sets bundled in this mod:");
        for (SetInfo set : store.sets()) {
            if (!set.bundled()) continue;
            int bundled = 0, badSize = 0;
            StringBuilder detail = new StringBuilder();
            for (PieceId id : PieceId.all()) {
                try {
                    Optional<StructureTemplate> t = store.bundled(set.id(), id);
                    if (t.isEmpty()) {
                        detail.append("\n    ").append(id.fileName()).append(": MISSING");
                    } else {
                        bundled++;
                        Vec3i s = t.get().getSize();
                        if (s.getX() != TemplateStore.FOOTPRINT || s.getZ() != TemplateStore.FOOTPRINT) {
                            badSize++;
                            detail.append("\n    ").append(id.fileName()).append(": floor is ").append(s.getX()).append(" x ")
                                    .append(s.getZ()).append(", not ").append(TemplateStore.FOOTPRINT).append(" x ").append(TemplateStore.FOOTPRINT);
                        }
                    }
                } catch (IllegalStateException e) {
                    detail.append("\n    ").append(id.fileName()).append(": CORRUPT: ").append(e.getMessage());
                }
            }
            sb.append("\n  ").append(set.id()).append(" \"").append(set.name()).append("\": ").append(bundled)
                    .append(" of 12 bundled").append(badSize > 0 ? ", " + badSize + " with a wrong floor size" : "");
            sb.append(detail);
        }
        ok(ctx, sb.toString());
        return 1;
    }

    // ---------------------------------------------------------------- the set being edited

    private static String setOf(CommandContext<CommandSourceStack> ctx) {
        return SetCommands.editing(ctx.getSource());
    }

    private static String setLabel(CommandContext<CommandSourceStack> ctx) {
        TemplateStore store = ChessMod.templates();
        String id = setOf(ctx);
        return store == null ? id : id + " \"" + store.info(id).name() + "\"";
    }

    // ---------------------------------------------------------------- helpers

    private static String dims(Vec3i v) {
        return v.getX() + " x " + v.getY() + " x " + v.getZ();
    }

    private static void ok(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendFailure(Component.literal(message));
        return 0;
    }
}
