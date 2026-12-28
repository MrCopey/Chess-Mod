package com.yourname.chess.mc.match;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.GameMode;
import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.variant.Crazyhouse;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TurnException;
import com.yourname.chess.mc.ChessMod;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Crazy House: your pocket, shown as hotbar items. While you play in a Crazy House match (and are up at the sky board), slots 1 to 5
 * of your hotbar hold one item per piece type you can drop (Pawn, Knight, Bishop, Rook, Queen), and the item count is how many of
 * that piece are in your pocket. <b>Hold one and right-click an empty square</b> (in reach, or anywhere you can see it) to drop that
 * piece. While you hold one on your turn, the squares where it may legally go light up green.
 *
 * <p>The items are only a view of the game's pockets: they carry no state, the game decides what a drop means, and a stray or dropped
 * copy is simply taken away again. Only empty slots or slots that already hold one of these items are touched, so nothing else in an
 * inventory is replaced. UNCOMPILED: needs the Fabric jars.
 */
public final class DropItems {
    private DropItems() {}

    private static final String KEY = "chess_drop";
    private static final int SYNC_TICKS = 5;
    private static final double LOOK_RANGE = 192;

    private static final PieceType[] SLOTS = Crazyhouse.POCKET_TYPES; // slot i holds SLOTS[i]

    // ---------------------------------------------------------------- the items

    private static ItemStack create(PieceType type, int count) {
        Item base = switch (type) {
            case PAWN -> Items.IRON_NUGGET;
            case KNIGHT -> Items.IRON_HORSE_ARMOR;
            case BISHOP -> Items.AMETHYST_SHARD;
            case ROOK -> Items.BRICK;
            default -> Items.NETHER_STAR;
        };
        ItemStack stack = new ItemStack(base, count);
        CompoundTag tag = new CompoundTag();
        tag.putString(KEY, type.name());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Drop " + name(type))
                .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD).withStyle(s -> s.withItalic(false)));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("In your pocket: " + count).withStyle(ChatFormatting.GRAY).withStyle(s -> s.withItalic(false)),
                Component.literal("Hold it and right-click an empty square").withStyle(ChatFormatting.GRAY)
                        .withStyle(s -> s.withItalic(false)))));
        return stack;
    }

    /** Which piece this item drops, or null if it is not one of ours. */
    public static PieceType typeOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.copyTag();
        if (!tag.contains(KEY)) return null;
        try {
            return PieceType.valueOf(tag.getStringOr(KEY, ""));
        } catch (IllegalArgumentException e) {
            return PieceType.PAWN; // a damaged tag: still ours, so it is still removed
        }
    }

    private static String name(PieceType t) {
        String n = t.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    // ---------------------------------------------------------------- right-clicks

    public static void register() {
        // Registered before BoardProtection (which turns board clicks into piece clicks), so a click with one of our items is ours.
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            return handle(player, hand, null);
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            return handle(player, hand, hit.getBlockPos());
        });
    }

    private static InteractionResult handle(Player player, InteractionHand hand, BlockPos clicked) {
        PieceType type = typeOf(player.getItemInHand(hand));
        if (type == null) return InteractionResult.PASS;
        if (!(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
        if (hand != InteractionHand.MAIN_HAND) return InteractionResult.SUCCESS; // one click arrives per hand
        BlockPos pos = clicked;
        if (pos == null) { // a click on the air: look along the line of sight, like clicking a piece from far away
            HitResult hit = sp.pick(LOOK_RANGE, 1.0f, false);
            if (hit.getType() == HitResult.Type.BLOCK) pos = ((BlockHitResult) hit).getBlockPos();
        }
        if (pos == null) {
            Play.bar(sp, "Aim at an empty square of the board.");
            return InteractionResult.SUCCESS;
        }
        drop(sp, pos, type);
        return InteractionResult.SUCCESS;
    }

    private static void drop(ServerPlayer p, BlockPos pos, PieceType type) {
        MatchManager mm = ChessMod.matches();
        if (mm == null || !(p.level() instanceof ServerLevel level)) return;
        String dim = level.dimension().identifier().toString();
        MatchRoom room = null;
        for (MatchRoom r : mm.all()) {
            if (r.board.contains(dim, pos)) {
                room = r;
                break;
            }
        }
        if (room == null || room.match.mode() != GameMode.CRAZYHOUSE || room.match.phase() != ChessMatch.Phase.ACTIVE) {
            Play.bar(p, "Aim at an empty square of your board.");
            return;
        }
        UUID id = p.getUUID();
        Optional<ChessMatch.Turn> turn = room.match.currentTurn();
        if (room.match.colorOf(id).isEmpty()) {
            Play.bar(p, "You are not playing in this match.");
            return;
        }
        if (turn.isEmpty() || !turn.get().player().equals(id)) {
            Play.bar(p, turn.isPresent() && !room.match.isPaused()
                    ? "Wait for " + room.nameOf(turn.get().player()) + " to move before you drop a piece."
                    : "Not your turn.");
            return;
        }
        int sq = room.board.squareAt(pos);
        if (sq < 0) {
            Play.bar(p, "Aim at an empty square of the board.");
            return;
        }
        try {
            mm.applyCrazyDrop(room, id, type, sq);
        } catch (TurnException | IllegalMoveException e) {
            Play.bar(p, e.getMessage());
        }
    }

    // ---------------------------------------------------------------- squares to highlight

    /** The squares where the piece in the player's main hand may be dropped now (empty when they hold none of ours). */
    static List<Integer> heldDropSquares(ServerPlayer p, Game game) {
        PieceType held = typeOf(p.getMainHandItem());
        if (held == null || game.mode() != GameMode.CRAZYHOUSE) return List.of();
        List<Integer> out = new java.util.ArrayList<>();
        for (var m : game.legalDrops()) if (m.promotion() == held) out.add(m.to());
        return out;
    }

    // ---------------------------------------------------------------- keeping the hotbar in step with the pockets

    /** Every few ticks: put each player's pocket into their hotbar, or take the items away when they should not have them. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % SYNC_TICKS != 0) return;
        MatchManager mm = ChessMod.matches();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            Optional<MatchRoom> found = mm == null ? Optional.empty() : mm.roomOf(p.getUUID());
            Color mine = null;
            Game game = null;
            if (found.isPresent()) {
                MatchRoom room = found.get();
                if (room.match.mode() == GameMode.CRAZYHOUSE && room.match.phase() == ChessMatch.Phase.ACTIVE
                        && !room.match.game().isOver() && mm.isUpAtBoard(p.getUUID())) {
                    mine = room.match.colorOf(p.getUUID()).orElse(null);
                    game = room.match.game();
                }
            }
            sync(p, game, mine);
        }
    }

    private static void sync(ServerPlayer p, Game game, Color mine) {
        Inventory inv = p.getInventory();
        // Stray copies (anywhere but their own slot) and all items outside a Crazy House game are removed.
        for (int i = 0; i < inv.getContainerSize(); i++) {
            PieceType t = typeOf(inv.getItem(i));
            if (t == null) continue;
            boolean mineSlot = game != null && i < SLOTS.length && SLOTS[i] == t;
            if (!mineSlot) inv.setItem(i, ItemStack.EMPTY);
        }
        if (game == null || mine == null) return;
        for (int i = 0; i < SLOTS.length; i++) {
            int count = game.pocket(mine, SLOTS[i]);
            ItemStack now = inv.getItem(i);
            boolean ours = typeOf(now) != null;
            if (count == 0) {
                if (ours) inv.setItem(i, ItemStack.EMPTY);
            } else if (now.isEmpty() || ours) {
                if (!ours || now.getCount() != count) inv.setItem(i, create(SLOTS[i], count));
            }
        }
    }
}
