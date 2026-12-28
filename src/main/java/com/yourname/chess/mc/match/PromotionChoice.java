package com.yourname.chess.mc.match;

import com.yourname.chess.engine.IllegalMoveException;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.match.TurnException;
import com.yourname.chess.mc.ChessMod;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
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

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Choosing what a pawn becomes. When a player clicks a square that would promote their pawn, the move is not played
 * yet. They are given four real items (Queen, Rook, Bishop, Knight); right-clicking one plays the move with that
 * piece and all four items disappear. There is no saved preference: every promotion asks.
 *
 * <p>The items only ever go into EMPTY slots (nothing is replaced or moved), and only when there are at least four
 * free, otherwise the player is told to make room and the move is not played. Every chess item is tagged, and every
 * second all online players are swept: if someone has them but is not choosing right now (they clicked elsewhere,
 * the game ended, the turn changed, they left and came back, the server restarted), they are removed. An item that
 * is used with no promotion waiting just vanishes. Nothing else in anyone's inventory is touched.
 */
public final class PromotionChoice {
    private PromotionChoice() {}

    private static final String KEY = "chess_promote";
    private static final PieceType[] ORDER = {PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT};
    /** Giveaway also lets a pawn become a king. */
    private static final PieceType[] ORDER_GIVEAWAY = {PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT,
            PieceType.KING};

    private static PieceType[] orderFor(MatchRoom room) {
        return room.match.mode() == com.yourname.chess.engine.GameMode.GIVEAWAY ? ORDER_GIVEAWAY : ORDER;
    }
    /** Hotbar slots 3 to 6 are tried first, so the items appear where the player is looking. */
    private static final int FIRST_SLOT = 2;
    private static final int SWEEP_TICKS = 20;

    private record Pending(int room, int from, int to) {}

    private static final Map<UUID, Pending> pending = new HashMap<>();

    // ---------------------------------------------------------------- the items

    private static ItemStack create(PieceType type) {
        Item base = switch (type) {
            case QUEEN -> Items.NETHER_STAR;
            case ROOK -> Items.BRICK;
            case BISHOP -> Items.AMETHYST_SHARD;
            case KING -> Items.GOLDEN_HELMET;
            default -> Items.IRON_HORSE_ARMOR;
        };
        ItemStack stack = new ItemStack(base);
        CompoundTag tag = new CompoundTag();
        tag.putString(KEY, type.name());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Promote to " + name(type))
                .withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD).withStyle(s -> s.withItalic(false)));
        stack.set(DataComponents.LORE, new ItemLore(List.of(
                Component.literal("Right-click to promote").withStyle(ChatFormatting.GRAY).withStyle(s -> s.withItalic(false)))));
        stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return stack;
    }

    /** Which piece this item promotes to, or null if it is not one of ours. */
    public static PieceType typeOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.copyTag();
        if (!tag.contains(KEY)) return null;
        try {
            return PieceType.valueOf(tag.getStringOr(KEY, ""));
        } catch (IllegalArgumentException e) {
            return PieceType.QUEEN; // a damaged tag: still ours, so it is still removed
        }
    }

    private static String name(PieceType t) {
        String n = t.name().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    private static int freeSlots(Inventory inv) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) n++;
        }
        return n;
    }

    /** Removes every chess promotion item from the player's inventory; returns how many were removed. */
    private static int removeItems(ServerPlayer p) {
        Inventory inv = p.getInventory();
        int removed = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (typeOf(inv.getItem(i)) != null) {
                inv.setItem(i, ItemStack.EMPTY);
                removed++;
            }
        }
        return removed;
    }

    private static boolean hasItems(ServerPlayer p) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (typeOf(inv.getItem(i)) != null) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- starting and cancelling

    /**
     * The player clicked a promoting move. Gives them the four items and waits for their choice.
     *
     * @return false (and tells the player why) if there is no room; the move is then not played
     */
    public static boolean begin(ServerPlayer p, MatchRoom room, int from, int to) {
        cancel(p);
        Inventory inv = p.getInventory();
        PieceType[] order = orderFor(room);
        if (freeSlots(inv) < order.length) {
            p.displayClientMessage(Component.literal(
                    "Free up " + order.length + " inventory slots to choose a promotion piece, then click the square again."), true);
            return false;
        }
        int next = FIRST_SLOT;
        for (PieceType type : order) {
            ItemStack stack = create(type);
            while (next < 36 && !inv.getItem(next).isEmpty()) next++;
            if (next < 36) {
                inv.setItem(next++, stack);
            } else {
                // Cannot happen after the free-slot check; the first empty slot from the start is the safe fallback.
                for (int i = 0; i < 36; i++) {
                    if (inv.getItem(i).isEmpty()) {
                        inv.setItem(i, stack);
                        break;
                    }
                }
            }
        }
        pending.put(p.getUUID(), new Pending(room.number, from, to));
        p.displayClientMessage(Component.literal(
                order.length == 5
                        ? "Promotion! Right-click Queen, Rook, Bishop, Knight or King in your inventory bar. Click elsewhere to cancel."
                        : "Promotion! Right-click Queen, Rook, Bishop or Knight in your inventory bar. Click elsewhere to cancel."), true);
        return true;
    }

    /** Takes the items away and forgets the waiting promotion (nothing is played). */
    public static void cancel(ServerPlayer p) {
        if (pending.remove(p.getUUID()) != null) removeItems(p);
    }

    public static boolean isChoosing(UUID id) {
        return pending.containsKey(id);
    }

    // ---------------------------------------------------------------- right-clicks

    public static void register() {
        // Client side returns PASS so the click reaches the server, which answers SUCCESS to swallow it.
        // Registered before BoardProtection so a click on a promotion item never counts as a click on the board.
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            return handle(player, hand);
        });
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            return handle(player, hand);
        });
    }

    private static InteractionResult handle(Player player, InteractionHand hand) {
        PieceType type = typeOf(player.getItemInHand(hand));
        if (type == null) return InteractionResult.PASS;
        if (!(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;

        Pending wait = pending.remove(sp.getUUID());
        removeItems(sp); // all four go, whichever one was used
        if (wait == null) {
            sp.displayClientMessage(Component.literal("There was no promotion waiting, so that item was removed."), true);
            return InteractionResult.SUCCESS;
        }
        MatchManager mm = ChessMod.matches();
        Optional<MatchRoom> room = mm == null ? Optional.empty() : mm.get(wait.room());
        if (room.isEmpty() || !stillValid(sp, room.get())) {
            sp.displayClientMessage(Component.literal("That promotion is no longer possible."), true);
            return InteractionResult.SUCCESS;
        }
        try {
            mm.applyMove(room.get(), sp.getUUID(), wait.from(), wait.to(), type);
        } catch (TurnException | IllegalMoveException e) {
            sp.displayClientMessage(Component.literal(e.getMessage()), true);
        }
        return InteractionResult.SUCCESS;
    }

    // ---------------------------------------------------------------- cleanup

    private static boolean stillValid(ServerPlayer p, MatchRoom room) {
        if (room.match.phase() != ChessMatch.Phase.ACTIVE || room.match.isPaused()) return false;
        Optional<ChessMatch.Turn> turn = room.match.currentTurn();
        return turn.isPresent() && turn.get().player().equals(p.getUUID());
    }

    /** Every second: drop waiting promotions that are no longer valid, and remove stray items from everyone. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % SWEEP_TICKS != 0) return;
        MatchManager mm = ChessMod.matches();
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            UUID id = p.getUUID();
            online.add(id);
            Pending wait = pending.get(id);
            if (wait != null) {
                Optional<MatchRoom> room = mm == null ? Optional.empty() : mm.get(wait.room());
                if (room.isEmpty() || !stillValid(p, room.get())) {
                    pending.remove(id);
                    removeItems(p);
                }
            } else if (hasItems(p)) {
                removeItems(p); // left over from a crash, a restart, or an old game
            }
        }
        pending.keySet().retainAll(online);
    }
}
