package com.yourname.chess.mc;

import com.yourname.chess.mc.board.BoardManager;
import com.yourname.chess.mc.board.BoardProtection;
import com.yourname.chess.mc.commands.BoardCommands;
import com.yourname.chess.mc.commands.MatchCommands;
import com.yourname.chess.mc.match.MatchManager;
import com.yourname.chess.mc.commands.PieceCommands;
import com.yourname.chess.mc.select.SelectionManager;
import com.yourname.chess.mc.select.SelectionTool;
import com.yourname.chess.mc.template.PreviewManager;
import com.yourname.chess.mc.template.TemplateStore;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.world.level.storage.LevelResource;

public final class ChessMod implements ModInitializer {
    public static final String MOD_ID = "chess";

    private static TemplateStore templates;
    private static PreviewManager previews;
    private static BoardManager boards;
    private static MatchManager matches;
    private static com.yourname.chess.mc.bots.BotService bots;

    /** Null until the server has started. */
    public static TemplateStore templates() {
        return templates;
    }

    public static PreviewManager previews() {
        return previews;
    }

    public static BoardManager boards() {
        return boards;
    }

    public static MatchManager matches() {
        return matches;
    }

    /** Character bots (chat, abilities); null until the server has started. */
    public static com.yourname.chess.mc.bots.BotService bots() {
        return bots;
    }

    /** One line in the log saying which pieces ship inside this JAR, so a bad build is obvious. */
    private static void logBundledPieces() {
        try {
            StringBuilder sb = new StringBuilder();
            for (com.yourname.chess.mc.template.SetInfo set : templates.sets()) {
                if (!set.bundled()) continue;
                int bundled = 0;
                for (PieceId id : PieceId.all()) {
                    if (templates.bundled(set.id(), id).isPresent()) bundled++;
                }
                sb.append("\n  ").append(set.id()).append(" \"").append(set.name()).append("\": ")
                        .append(bundled).append(" of 12 pieces");
            }
            System.out.println("[chess] Chess Sets bundled in the mod:" + sb);
        } catch (RuntimeException e) {
            System.err.println("[chess] could not check bundled pieces: " + e);
        }
    }

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(MatchCommands.addTo(Commands.literal("chess")
                        .then(PieceCommands.build())
                        .then(com.yourname.chess.mc.commands.SetCommands.build())
                        .then(BoardCommands.build()))));

        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            java.nio.file.Path root = server.getWorldPath(LevelResource.ROOT);
            templates = new TemplateStore(root);
            previews = new PreviewManager(root);
            boards = new BoardManager(root);
            matches = new MatchManager(server, root, boards, templates);
            bots = new com.yourname.chess.mc.bots.BotService(server, matches);
            matches.setBotService(bots);
            logBundledPieces();
            UpdateChecker.start(server);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (matches != null) matches.resumeBots();
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (matches != null) {
                matches.tick();
                if (bots != null) bots.tick();
                com.yourname.chess.mc.match.Play.tick(server);
                com.yourname.chess.mc.match.PromotionChoice.tick(server);
                com.yourname.chess.mc.match.DropItems.tick(server);
            }
            com.yourname.chess.mc.board.PieceAnimator.tick(server);
        });
        // Before the worlds are saved: a piece still flying is built on its square, so the saved world is right.
        ServerLifecycleEvents.SERVER_STOPPING.register(com.yourname.chess.mc.board.PieceAnimator::finishAll);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            if (matches != null) matches.shutdown();
            if (bots != null) bots.shutdown();
            bots = null;
            com.yourname.chess.mc.match.Play.forget();
            com.yourname.chess.mc.board.PieceAnimator.forget();
            com.yourname.chess.mc.gui.ChessMenus.forgetAll();
            matches = null;
            templates = null;
            previews = null;
            boards = null;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            java.util.UUID id = handler.getPlayer().getUUID();
            SelectionManager.forget(id);
            com.yourname.chess.mc.gui.ChessMenus.forget(id);
            if (matches != null) matches.playerLeft(id);
            com.yourname.chess.mc.match.Play.playerLeft(id);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (matches != null) matches.playerJoined(handler.getPlayer());
            UpdateChecker.tell(handler.getPlayer());
        });

        SelectionTool.register();
        com.yourname.chess.mc.match.PromotionChoice.register(); // before BoardProtection, so its clicks are taken first
        com.yourname.chess.mc.match.DropItems.register(); // Crazy House pocket items: same reason
        com.yourname.chess.mc.match.Buttons.register();
        BoardProtection.register();
    }
}
