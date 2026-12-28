package com.yourname.chess.mc.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.yourname.chess.engine.Color;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.Perms;
import com.yourname.chess.mc.match.MatchManager;
import com.yourname.chess.mc.match.MatchRoom;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Player-facing commands. Only what the menus cannot do (plus /chess itself, which opens them) and what
 * chat buttons run: challenges, invitations, resigning, drawing, trades and a few host actions.
 * Everyone can use these; nothing here touches inventories, health, game mode or position.
 */
public final class MatchCommands {
    private MatchCommands() {}

    private static final int MAX_CHALLENGED = 8;

    /** Adds all player commands under {@code /chess}. */
    public static LiteralArgumentBuilder<CommandSourceStack> addTo(LiteralArgumentBuilder<CommandSourceStack> root) {
        return root
                .executes(MatchCommands::menu)
                .then(challengeNode())
                .then(Commands.literal("accept").executes(MatchCommands::accept))
                .then(Commands.literal("deny").executes(MatchCommands::deny))
                .then(Commands.literal("invite")
                        .then(Commands.argument("player", EntityArgument.player()).executes(MatchCommands::invite)))
                .then(Commands.literal("leave").executes(MatchCommands::leave))
                .then(Commands.literal("end").executes(MatchCommands::end))
                .then(Commands.literal("reset").executes(MatchCommands::reset))
                .then(Commands.literal("remove").executes(MatchCommands::remove))
                .then(Commands.literal("kick").then(Commands.argument("name", StringArgumentType.word())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(memberNames(c.getSource()), b))
                        .executes(MatchCommands::kick)))
                .then(Commands.literal("resign").executes(MatchCommands::resign))
                .then(Commands.literal("draw").executes(MatchCommands::drawOffer)
                        .then(Commands.literal("accept").executes(MatchCommands::drawAccept))
                        .then(Commands.literal("decline").executes(MatchCommands::drawDecline)))
                .then(Commands.literal("trade")
                        .then(Commands.literal("accept").executes(ctx -> tradeAnswer(ctx, true)))
                        .then(Commands.literal("decline").executes(ctx -> tradeAnswer(ctx, false))))
                .then(Commands.literal("keep").executes(MatchCommands::keep))
                .then(Commands.literal("moves").executes(MatchCommands::moves))
                .then(HistoryCommands.node());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> challengeNode() {
        ArgumentBuilder<CommandSourceStack, ?> chain = null;
        for (int i = MAX_CHALLENGED; i >= 1; i--) {
            RequiredArgumentBuilder<CommandSourceStack, ?> arg =
                    Commands.argument("p" + i, EntityArgument.player()).executes(MatchCommands::challenge);
            if (chain != null) arg.then(chain);
            chain = arg;
        }
        return Commands.literal("challenge").then(chain);
    }

    // ---------------------------------------------------------------- creating, inviting, joining

    private static int menu(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        com.yourname.chess.mc.gui.ChessMenus.open(player);
        return 1;
    }

    private static int challenge(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");

        List<ServerPlayer> targets = new ArrayList<>();
        for (int i = 1; i <= MAX_CHALLENGED; i++) {
            try {
                ServerPlayer t = EntityArgument.getPlayer(ctx, "p" + i);
                if (t.getUUID().equals(player.getUUID())) return fail(ctx, "You cannot challenge yourself.");
                if (targets.stream().noneMatch(x -> x.getUUID().equals(t.getUUID()))) targets.add(t);
            } catch (IllegalArgumentException noMore) {
                break;
            }
        }

        try {
            Optional<MatchRoom> existing = mm.activeRoomOf(player.getUUID());
            MatchRoom room;
            boolean created = false;
            if (existing.isPresent()) {
                room = existing.get();
                if (room.match.phase() != ChessMatch.Phase.LOBBY) {
                    return fail(ctx, "Your match has already started. Use /chess leave to quit it first.");
                }
            } else {
                room = mm.create(player, Perms.isBuilder(ctx.getSource()));
                created = true;
            }
            StringBuilder sent = new StringBuilder();
            for (ServerPlayer t : targets) {
                try {
                    mm.invite(room, player.getUUID(), t);
                    mm.say(t.getUUID(), player.getName().getString() + " invited you to " + room.label()
                            + ". Type /chess accept to join or /chess deny to refuse (expires in 2 minutes).");
                    if (sent.length() > 0) sent.append(", ");
                    sent.append(t.getName().getString());
                } catch (MatchManager.MatchException e) {
                    ctx.getSource().sendFailure(Component.literal(e.getMessage()));
                }
            }
            ok(ctx, (created ? room.label() + " created. " : "")
                    + (sent.length() > 0 ? "Invited: " + sent + ". " : "No invitations were sent. ")
                    + "Once everyone has joined, start it from Your Lobby in the /chess menu.");
            return 1;
        } catch (MatchManager.MatchException e) {
            return fail(ctx, e.getMessage());
        }
    }

    private static int accept(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");
        Optional<MatchRoom> room = mm.takeInvite(player.getUUID(), null);
        if (room.isEmpty()) return fail(ctx, "You have no pending invitation (they expire after 2 minutes).");
        try {
            Color team = mm.join(room.get(), player);
            mm.broadcast(room.get(), player.getName().getString() + " joined the " + MatchManager.colourName(team)
                    + " team of " + room.get().label() + ".");
            return 1;
        } catch (MatchManager.MatchException e) {
            return fail(ctx, e.getMessage());
        }
    }

    private static int deny(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");
        if (!mm.declineInvite(player.getUUID())) return fail(ctx, "You have no pending invitation.");
        ok(ctx, "Invitation declined.");
        return 1;
    }

    private static int invite(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");
        Optional<MatchRoom> room = mm.activeRoomOf(player.getUUID());
        if (room.isEmpty()) return fail(ctx, "You are not in a match. Create a lobby from the /chess menu first.");
        ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
        try {
            mm.invite(room.get(), player.getUUID(), target);
        } catch (MatchManager.MatchException e) {
            return fail(ctx, e.getMessage());
        }
        mm.say(target.getUUID(), player.getName().getString() + " invited you to " + room.get().label()
                + ". Type /chess accept to join or /chess deny to refuse (expires in 2 minutes).");
        ok(ctx, "Invited " + target.getName().getString() + ".");
        return 1;
    }

    private static int leave(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        MatchManager mm = ChessMod.matches();
        if (mm == null) return fail(ctx, "Chess is not ready yet.");
        Optional<MatchRoom> room = mm.roomOf(player.getUUID());
        if (room.isEmpty()) return fail(ctx, "You are not in a match.");
        boolean wasActive = room.get().match.phase() == ChessMatch.Phase.ACTIVE;
        mm.removePlayer(room.get(), player.getUUID(), "left " + room.get().label());
        ok(ctx, "You left " + room.get().label() + (wasActive ? " (your seat in the turn order is gone)." : "."));
        return 1;
    }

    private static int end(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Optional<MatchRoom> room = hostRoom(ctx);
        if (room.isEmpty()) return 0;
        if (room.get().match.phase() == ChessMatch.Phase.FINISHED) return fail(ctx, "That match is already over.");
        ChessMod.matches().end(room.get());
        return 1;
    }

    private static int reset(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Optional<MatchRoom> room = hostRoom(ctx);
        if (room.isEmpty()) return 0;
        ChessMod.matches().reset(room.get());
        return 1;
    }

    private static int remove(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Optional<MatchRoom> room = hostRoom(ctx);
        if (room.isEmpty()) return 0;
        String label = room.get().label();
        ChessMod.matches().disband(room.get());
        ok(ctx, label + " was closed and the board was removed. The original blocks are back.");
        return 1;
    }

    private static int kick(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Optional<MatchRoom> room = hostRoom(ctx);
        if (room.isEmpty()) return 0;
        String name = StringArgumentType.getString(ctx, "name");
        for (UUID u : room.get().humans()) {
            if (room.get().nameOf(u).equalsIgnoreCase(name)) {
                ChessMod.matches().removePlayer(room.get(), u, "was removed by the host");
                return 1;
            }
        }
        return fail(ctx, "Nobody called " + name + " is in " + room.get().label() + ".");
    }

    /** /chess moves: shows the click-to-copy move list (PGN) of your match, finished or not. */
    private static int moves(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<MatchRoom> room = needRoom(ctx, player);
        if (room.isEmpty()) return 0;
        if (room.get().match.game().history().isEmpty()) return fail(ctx, "No moves have been played yet.");
        player.sendSystemMessage(ChessMod.matches().moveListMessage(room.get()));
        return 1;
    }

    private static int keep(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Optional<MatchRoom> room = hostRoom(ctx);
        if (room.isEmpty()) return 0;
        try {
            ChessMod.matches().keep(room.get());
            return 1;
        } catch (MatchManager.MatchException e) {
            return fail(ctx, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- resigning, drawing, trading

    private interface Action {
        void run(MatchManager mm, MatchRoom room, UUID player) throws MatchManager.MatchException;
    }

    /** Runs a match action for the calling player's own match and reports any refusal as a command failure. */
    private static int act(CommandContext<CommandSourceStack> ctx, Action action) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<MatchRoom> room = needRoom(ctx, player);
        if (room.isEmpty()) return 0;
        try {
            action.run(ChessMod.matches(), room.get(), player.getUUID());
            return 1;
        } catch (MatchManager.MatchException e) {
            return fail(ctx, e.getMessage());
        }
    }

    private static int resign(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return act(ctx, MatchManager::resign);
    }

    private static int drawOffer(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return act(ctx, MatchManager::offerDraw);
    }

    private static int drawAccept(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return act(ctx, MatchManager::acceptDraw);
    }

    private static int drawDecline(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return act(ctx, MatchManager::declineDraw);
    }

    /** /chess trade accept|decline: answers the Villager's open offer (also run by the chat buttons). */
    private static int tradeAnswer(CommandContext<CommandSourceStack> ctx, boolean accept) throws CommandSyntaxException {
        return act(ctx, (mm, room, player) -> mm.answerTrade(room, player, accept));
    }

    // ---------------------------------------------------------------- helpers

    private static Optional<MatchRoom> needRoom(CommandContext<CommandSourceStack> ctx, ServerPlayer player) {
        MatchManager mm = ChessMod.matches();
        if (mm == null) {
            fail(ctx, "Chess is not ready yet.");
            return Optional.empty();
        }
        Optional<MatchRoom> room = mm.roomOf(player.getUUID());
        if (room.isEmpty()) fail(ctx, "You are not in a match. Open /chess to play a bot or create a lobby.");
        return room;
    }

    /** The caller's match, but only if they are its host or an op. */
    private static Optional<MatchRoom> hostRoom(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        Optional<MatchRoom> room = needRoom(ctx, player);
        if (room.isEmpty()) return room;
        boolean allowed = player.getUUID().equals(room.get().host) || Perms.isBuilder(ctx.getSource());
        if (!allowed) {
            fail(ctx, "Only the host (" + (room.get().host == null ? "nobody" : room.get().nameOf(room.get().host))
                    + ") or an op can do that.");
            return Optional.empty();
        }
        return room;
    }

    private static List<String> memberNames(CommandSourceStack source) {
        List<String> out = new ArrayList<>();
        MatchManager mm = ChessMod.matches();
        if (mm == null || source.getEntity() == null) return out;
        mm.roomOf(source.getEntity().getUUID()).ifPresent(r -> r.humans().forEach(u -> out.add(r.nameOf(u))));
        return out;
    }

    private static void ok(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendFailure(Component.literal(message));
        return 0;
    }
}
