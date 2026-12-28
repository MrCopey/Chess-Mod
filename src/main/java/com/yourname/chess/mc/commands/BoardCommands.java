package com.yourname.chess.mc.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.mc.ChessMod;
import com.yourname.chess.mc.Perms;
import com.yourname.chess.mc.board.Board;
import com.yourname.chess.mc.board.BoardManager;
import com.yourname.chess.mc.board.PieceRenderer;
import com.yourname.chess.mc.template.TemplateStore;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code /chess board ...}: builder tools for creating, inspecting and testing boards. Player-facing match
 * commands (challenge, accept, start, ...) arrive in Stage 5; {@code move} and {@code fen} here are
 * test tools that drive the engine directly so you can check movement, captures, castling, en passant
 * and promotion on the physical board.
 */
public final class BoardCommands {
    private BoardCommands() {}

    public static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("board")
                .requires(Perms::isBuilder)
                .then(Commands.literal("create")
                        .executes(ctx -> create(ctx, BoardManager.DEFAULT_SQUARE_SIZE))
                        .then(Commands.argument("squareSize", IntegerArgumentType.integer(5, 21))
                                .executes(ctx -> create(ctx, IntegerArgumentType.getInteger(ctx, "squareSize")))))
                .then(Commands.literal("list").executes(BoardCommands::list))
                .then(Commands.literal("remove").then(idArg().executes(BoardCommands::remove)))
                .then(Commands.literal("reset").then(idArg().executes(BoardCommands::reset)))
                .then(Commands.literal("redraw").then(idArg().executes(BoardCommands::redraw)))
                .then(Commands.literal("info").then(idArg().executes(BoardCommands::info)))
                .then(Commands.literal("move").then(idArg()
                        .then(Commands.argument("move", StringArgumentType.word()).executes(BoardCommands::move))))
                .then(Commands.literal("fen").then(idArg()
                        .then(Commands.argument("fen", StringArgumentType.greedyString()).executes(BoardCommands::fen))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, Integer> idArg() {
        return Commands.argument("id", IntegerArgumentType.integer(1)).suggests((ctx, builder) -> {
            BoardManager boards = ChessMod.boards();
            List<String> ids = new ArrayList<>();
            if (boards != null) boards.all().forEach(b -> ids.add(String.valueOf(b.id)));
            return SharedSuggestionProvider.suggest(ids, builder);
        });
    }

    // ---------------------------------------------------------------- commands

    private static int create(CommandContext<CommandSourceStack> ctx, int squareSize) throws CommandSyntaxException {
        ServerPlayer player = ctx.getSource().getPlayerOrException();
        BoardManager boards = ChessMod.boards();
        TemplateStore store = ChessMod.templates();
        if (boards == null || store == null) return fail(ctx, "Chess is not ready yet.");
        try {
            ServerLevel level = (ServerLevel) player.level();
            Board b = boards.create(level, player.blockPosition(), player.getDirection(), squareSize, store, null);
            List<String> warnings = PieceRenderer.sync(level, b, b.game().position(), store);
            StringBuilder sb = new StringBuilder("Created board #" + b.id + " (" + b.size() + " x " + b.size()
                    + ", squares " + squareSize + " x " + squareSize + ", " + b.height + " layers of airspace). "
                    + "White is on the side nearest you. Corner: " + b.min.getX() + ", " + b.min.getY() + ", " + b.min.getZ()
                    + ". Remove it with /chess board remove " + b.id + " to restore the original blocks.");
            warnings.forEach(w -> sb.append("\nNote: ").append(w));
            ok(ctx, sb.toString());
            return 1;
        } catch (BoardManager.BoardException e) {
            return fail(ctx, e.getMessage());
        }
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        BoardManager boards = ChessMod.boards();
        if (boards == null) return fail(ctx, "Chess is not ready yet.");
        if (boards.all().isEmpty()) {
            ok(ctx, "There are no boards in this world.");
            return 1;
        }
        StringBuilder sb = new StringBuilder("Boards:");
        for (Board b : boards.all()) {
            sb.append("\n  #").append(b.id).append("  ").append(b.dimension).append("  corner ")
                    .append(b.min.getX()).append(", ").append(b.min.getY()).append(", ").append(b.min.getZ())
                    .append("  ").append(b.size()).append(" x ").append(b.size())
                    .append("  rotation ").append(b.rotation.name().toLowerCase(Locale.ROOT))
                    .append("  ").append(b.game().status().name().toLowerCase(Locale.ROOT));
        }
        ok(ctx, sb.toString());
        return 1;
    }

    private static int remove(CommandContext<CommandSourceStack> ctx) {
        Optional<Board> b = find(ctx);
        if (b.isEmpty()) return fail(ctx, "No board with that id. Use /chess board list.");
        if (ChessMod.matches() != null) ChessMod.matches().forgetBoard(b.get().id);
        try {
            ChessMod.boards().remove(ctx.getSource().getServer(), b.get());
        } catch (BoardManager.BoardException e) {
            return fail(ctx, e.getMessage());
        }
        ok(ctx, "Removed board #" + b.get().id + " and restored the original blocks.");
        return 1;
    }

    private static int reset(CommandContext<CommandSourceStack> ctx) {
        Optional<Board> b = find(ctx);
        if (b.isEmpty()) return fail(ctx, "No board with that id. Use /chess board list.");
        if (b.get().match() != null) {
            return fail(ctx, "Board #" + b.get().id + " belongs to match #" + b.get().id
                    + ". Use the /chess commands for it (or /chess board remove " + b.get().id + " to delete both).");
        }
        b.get().replaceGame(new Game());
        return finishChange(ctx, b.get(), "Board #" + b.get().id + " reset to the starting position.");
    }

    private static int redraw(CommandContext<CommandSourceStack> ctx) {
        Optional<Board> b = find(ctx);
        if (b.isEmpty()) return fail(ctx, "No board with that id. Use /chess board list.");
        ServerLevel level = BoardManager.levelOf(ctx.getSource().getServer(), b.get());
        TemplateStore store = ChessMod.templates();
        if (level == null || store == null) return fail(ctx, "That board's dimension is not loaded.");
        List<String> warnings = PieceRenderer.redraw(level, b.get(), b.get().game().position(), store);
        report(ctx, "Redrew board #" + b.get().id + " from scratch.", warnings);
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> ctx) {
        Optional<Board> b = find(ctx);
        if (b.isEmpty()) return fail(ctx, "No board with that id. Use /chess board list.");
        Game g = b.get().game();
        StringBuilder sb = new StringBuilder("Board #" + b.get().id + "\n  Status: " + g.status().name().toLowerCase(Locale.ROOT));
        if (g.winner() != null) sb.append(", winner ").append(g.winner().name().toLowerCase(Locale.ROOT));
        sb.append("\n  To move: ").append(g.turn().name().toLowerCase(Locale.ROOT))
                .append(g.inCheck() ? " (in check)" : "")
                .append("\n  Moves played: ").append(g.history().size())
                .append("\n  Last move: ").append(g.lastMove().map(MoveRecord::san).orElse("none"))
                .append("\n  Captured by white: ").append(describe(g.capturedBy(Color.WHITE)))
                .append("\n  Captured by black: ").append(describe(g.capturedBy(Color.BLACK)))
                .append("\n  FEN: ").append(g.position().toFen());
        ok(ctx, sb.toString());
        return 1;
    }

    /** Test tool: plays one move (e.g. e2e4, e7e8q) on the board, whoever is to move, validated by the engine. */
    private static int move(CommandContext<CommandSourceStack> ctx) {
        Optional<Board> b = find(ctx);
        if (b.isEmpty()) return fail(ctx, "No board with that id. Use /chess board list.");
        if (b.get().match() != null) {
            return fail(ctx, "Board #" + b.get().id + " belongs to match #" + b.get().id
                    + ". Use the /chess commands for it (or /chess board remove " + b.get().id + " to delete both).");
        }
        String uci = StringArgumentType.getString(ctx, "move");
        Move m;
        try {
            m = Move.fromUci(uci.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fail(ctx, "Write moves like e2e4 (from-square, to-square), plus a letter for promotion: e7e8q.");
        }
        MoveRecord rec;
        try {
            rec = b.get().game().play(m.from(), m.to(), m.promotion());
        } catch (IllegalMoveException e) {
            return fail(ctx, e.getMessage());
        }
        Game g = b.get().game();
        String status = g.isOver()
                ? " Game over: " + g.status().name().toLowerCase(Locale.ROOT)
                        + (g.winner() != null ? ", " + g.winner().name().toLowerCase(Locale.ROOT) + " wins." : ".")
                : (g.inCheck() ? " Check!" : "");
        return finishChange(ctx, b.get(), "Played " + rec.san() + "." + status);
    }

    /** Test tool: sets up any position so you can test castling, en passant or promotion without playing a game. */
    private static int fen(CommandContext<CommandSourceStack> ctx) {
        Optional<Board> b = find(ctx);
        if (b.isEmpty()) return fail(ctx, "No board with that id. Use /chess board list.");
        if (b.get().match() != null) {
            return fail(ctx, "Board #" + b.get().id + " belongs to match #" + b.get().id
                    + ". Use the /chess commands for it (or /chess board remove " + b.get().id + " to delete both).");
        }
        Game g;
        try {
            g = new Game(StringArgumentType.getString(ctx, "fen"));
        } catch (RuntimeException e) {
            return fail(ctx, "That is not a valid FEN: " + e.getMessage());
        }
        if (g.position().kingSquare(Color.WHITE) < 0 || g.position().kingSquare(Color.BLACK) < 0) {
            return fail(ctx, "Both sides need a king.");
        }
        b.get().replaceGame(g);
        return finishChange(ctx, b.get(), "Board #" + b.get().id + " set to the given position.");
    }

    // ---------------------------------------------------------------- helpers

    private static Optional<Board> find(CommandContext<CommandSourceStack> ctx) {
        BoardManager boards = ChessMod.boards();
        return boards == null ? Optional.empty() : boards.get(IntegerArgumentType.getInteger(ctx, "id"));
    }

    /** Re-renders the board to match its game, saves it, and reports. */
    private static int finishChange(CommandContext<CommandSourceStack> ctx, Board board, String message) {
        ServerLevel level = BoardManager.levelOf(ctx.getSource().getServer(), board);
        TemplateStore store = ChessMod.templates();
        if (level == null || store == null) return fail(ctx, "That board's dimension is not loaded.");
        List<String> warnings = PieceRenderer.sync(level, board, board.game().position(), store);
        ChessMod.boards().save(board);
        report(ctx, message, warnings);
        return 1;
    }

    private static void report(CommandContext<CommandSourceStack> ctx, String message, List<String> warnings) {
        StringBuilder sb = new StringBuilder(message);
        warnings.forEach(w -> sb.append("\nNote: ").append(w));
        ok(ctx, sb.toString());
    }

    private static String describe(List<Piece> pieces) {
        if (pieces.isEmpty()) return "nothing";
        StringBuilder sb = new StringBuilder();
        for (Piece p : pieces) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(p.type().name().toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    private static void ok(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendSuccess(() -> Component.literal(message), false);
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String message) {
        ctx.getSource().sendFailure(Component.literal(message));
        return 0;
    }
}
