package com.yourname.chess.mc.match;

import com.yourname.chess.mc.ChessMod;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/**
 * The two hotbar items players get when a game ends: a green Rematch and a red Leave. Right-clicking one
 * (in the air or on a block) does the action. They are ordinary items tagged with custom data, so they carry
 * no game state; the match decides what a click means, and a stray button is simply taken away.
 */
public final class Buttons {
    private Buttons() {}

    public enum Kind { REMATCH, LEAVE }

    private static final String REMATCH_KEY = "chess_rematch";
    private static final String LEAVE_KEY = "chess_leave";
    private static final int REMATCH_SLOT = 7;
    private static final int LEAVE_SLOT = 8;

    public static ItemStack create(Kind kind) {
        boolean rematch = kind == Kind.REMATCH;
        ItemStack stack = new ItemStack(rematch ? Items.LIME_DYE : Items.RED_DYE);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(rematch ? REMATCH_KEY : LEAVE_KEY, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(rematch ? "Rematch" : "Leave")
                .withStyle(rematch ? ChatFormatting.GREEN : ChatFormatting.RED, ChatFormatting.BOLD));
        return stack;
    }

    /** Which button this stack is, or null if it is not one of ours. */
    public static Kind kindOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.copyTag();
        if (tag.contains(REMATCH_KEY)) return Kind.REMATCH;
        if (tag.contains(LEAVE_KEY)) return Kind.LEAVE;
        return null;
    }

    /** Gives the buttons (Rematch only if there is someone to play against), replacing any older ones. */
    public static void give(ServerPlayer player, boolean withRematch) {
        clear(player);
        if (withRematch) place(player, create(Kind.REMATCH), REMATCH_SLOT);
        place(player, create(Kind.LEAVE), LEAVE_SLOT);
        player.sendSystemMessage(Component.literal(withRematch
                ? "Right-click the green Rematch item to play again (colours swap), or the red Leave item to leave."
                : "Right-click the red Leave item to leave.").withStyle(ChatFormatting.GRAY));
    }

    private static void place(ServerPlayer player, ItemStack stack, int preferredSlot) {
        Inventory inv = player.getInventory();
        if (inv.getItem(preferredSlot).isEmpty()) {
            inv.setItem(preferredSlot, stack);
        } else if (!inv.add(stack)) {
            player.drop(stack, false);
        }
    }

    public static boolean hasAny(ServerPlayer player) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (kindOf(inv.getItem(i)) != null) return true;
        }
        return false;
    }

    /** Removes every chess button from the player's inventory. */
    public static void clear(ServerPlayer player) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (kindOf(inv.getItem(i)) != null) inv.setItem(i, ItemStack.EMPTY);
        }
    }

    public static void register() {
        // As with the selection tool: the client must return PASS so the click is sent to the server,
        // which does the real work and answers SUCCESS (so nothing else happens, like dyeing).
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
        Kind kind = kindOf(player.getItemInHand(hand));
        if (kind == null) return InteractionResult.PASS;
        if (player instanceof ServerPlayer sp) {
            MatchManager mm = ChessMod.matches();
            if (mm != null) mm.pressButton(sp, kind == Kind.REMATCH);
        }
        return InteractionResult.SUCCESS;
    }
}
