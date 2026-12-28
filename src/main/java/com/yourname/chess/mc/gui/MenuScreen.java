package com.yourname.chess.mc.gui;

import com.yourname.chess.mc.fx.ChessFx;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

import java.util.Map;
import java.util.function.Consumer;

/**
 * A menu made from a plain vanilla chest window. It exists only on the server, so players need no client mod.
 *
 * <p>The icons live in a private container that belongs to the menu alone. Every click is ignored except a
 * normal click on one of the menu's buttons: nothing can be picked up, dragged, shift-clicked, swapped or
 * dropped, in the menu or in the player's own inventory (which the window also shows). So opening a menu can
 * never change anyone's inventory.
 */
public final class MenuScreen extends ChestMenu {

    /** One clickable icon. {@code action} may be null for an icon that only shows information. */
    public record Button(ItemStack icon, Consumer<ServerPlayer> action) {}

    private final int rows;
    private final Map<Integer, Button> buttons;

    private MenuScreen(int id, Inventory inventory, Container container, int rows, Map<Integer, Button> buttons) {
        super(typeFor(rows), id, inventory, container, rows);
        this.rows = rows;
        this.buttons = buttons;
    }

    private static MenuType<ChestMenu> typeFor(int rows) {
        return switch (rows) {
            case 1 -> MenuType.GENERIC_9x1;
            case 2 -> MenuType.GENERIC_9x2;
            case 3 -> MenuType.GENERIC_9x3;
            case 4 -> MenuType.GENERIC_9x4;
            case 5 -> MenuType.GENERIC_9x5;
            default -> MenuType.GENERIC_9x6;
        };
    }

    /** Opens a menu with the given title and buttons (slot number to button) for one player. */
    public static void open(ServerPlayer player, Component title, int rows, Map<Integer, Button> buttons) {
        SimpleContainer container = new SimpleContainer(rows * 9);
        buttons.forEach((slot, b) -> {
            if (slot >= 0 && slot < rows * 9) container.setItem(slot, b.icon().copy());
        });
        player.openMenu(new SimpleMenuProvider(
                (id, inventory, p) -> new MenuScreen(id, inventory, container, rows, buttons), title));
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        // Only a plain click on one of our own buttons does anything. Everything else is dropped on the floor.
        if (clickType != ClickType.PICKUP || slotId < 0 || slotId >= rows * 9) return;
        Button b = buttons.get(slotId);
        if (b == null || b.action() == null || !(player instanceof ServerPlayer sp)) return;
        ChessFx.play(sp, SoundEvents.UI_BUTTON_CLICK, 0.6f, 1.0f);
        try {
            b.action().accept(sp);
        } catch (RuntimeException e) {
            System.err.println("[chess] menu action failed: " + e);
            sp.sendSystemMessage(Component.literal("Something went wrong with that button."));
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
}
