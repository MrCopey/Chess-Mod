package com.yourname.chess.mc.gui;

import com.yourname.chess.match.TimeControl;
import com.yourname.chess.mc.fx.ChessFx;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A vanilla anvil window used as a text box: the player types a time such as 7+4 in the rename field and clicks
 * the item on the right. Server side only. No XP is used and, like {@link MenuScreen}, nothing can be taken,
 * moved or dropped. Clicking the paper on the left goes back.
 */
final class TimeAnvil extends AnvilMenu {

    private static final int PAPER_SLOT = 0;
    private static final int RESULT_SLOT = 2;

    private final BiConsumer<ServerPlayer, TimeControl> onChosen;
    private final Consumer<ServerPlayer> onBack;
    private String typed;

    private TimeAnvil(int id, Inventory inventory, String start,
                      BiConsumer<ServerPlayer, TimeControl> onChosen, Consumer<ServerPlayer> onBack) {
        super(id, inventory, ContainerLevelAccess.NULL);
        this.onChosen = onChosen;
        this.onBack = onBack;
        this.typed = start;
        inputSlots.setItem(0, named(Items.PAPER, start, ChatFormatting.WHITE));
        createResult();
    }

    static void open(ServerPlayer player, String start,
                     BiConsumer<ServerPlayer, TimeControl> onChosen, Consumer<ServerPlayer> onBack) {
        player.openMenu(new SimpleMenuProvider(
                (id, inventory, p) -> new TimeAnvil(id, inventory, start, onChosen, onBack),
                Component.literal("Type a time, e.g. 7+4")));
    }

    private static ItemStack named(Item item, String name, ChatFormatting colour) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.CUSTOM_NAME,
                Component.literal(name).withStyle(colour).withStyle(st -> st.withItalic(false)));
        return s;
    }

    private Optional<TimeControl> parsed() {
        return typed == null ? Optional.empty() : TimeControl.parse(typed.replace(" ", ""));
    }

    /** Replaces the anvil's own renaming: the right-hand item only previews the typed time. */
    @Override
    public void createResult() {
        resultSlots.setItem(0, parsed()
                .map(tc -> named(Items.EMERALD, "Use " + tc.label(), ChatFormatting.GREEN))
                .orElseGet(() -> named(Items.BARRIER, "Not a time. Try 7+4", ChatFormatting.RED)));
    }

    @Override
    public boolean setItemName(String name) {
        typed = name;
        createResult();
        // The vanilla client previews a rename (with a level cost) by itself: overwrite that with ours.
        sendAllDataToRemote();
        return true;
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (clickType != ClickType.PICKUP || !(player instanceof ServerPlayer sp)) return;
        if (slotId != PAPER_SLOT && slotId != RESULT_SLOT) return;
        ChessFx.play(sp, SoundEvents.UI_BUTTON_CLICK, 0.6f, 1.0f);
        if (slotId == PAPER_SLOT) {
            onBack.accept(sp);
            return;
        }
        Optional<TimeControl> time = parsed();
        if (time.isPresent()) {
            onChosen.accept(sp, time.get());
        } else {
            sp.sendSystemMessage(Component.literal("Type minutes (1-180), or minutes+seconds (0-60), like 7+4.")
                    .withStyle(ChatFormatting.RED));
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public void removed(Player player) {
        inputSlots.clearContent();
        resultSlots.clearContent();
        super.removed(player);
    }
}
