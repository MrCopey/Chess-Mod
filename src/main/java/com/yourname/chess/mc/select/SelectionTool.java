package com.yourname.chess.mc.select;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

/**
 * The "chess selection tool": a golden hoe (not an axe or stick, which WorldEdit and Litematica use) carrying a marker tag. Left-click a block = corner 1,
 * right-click a block = corner 2. Both clicks are fully cancelled (no breaking, no stripping logs).
 * The marker lets the client cancel vanilla behaviour too, so the axe never damages the build.
 */
public final class SelectionTool {
    private SelectionTool() {}

    private static final String KEY = "chess_selector";

    public static ItemStack create() {
        ItemStack stack = new ItemStack(Items.GOLDEN_HOE);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean(KEY, true);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Chess Selection Tool"));
        return stack;
    }

    public static boolean isSelector(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().contains(KEY);
    }

    public static void register() {
        // IMPORTANT: on the client these callbacks must return PASS. Anything else stops the client from
        // sending the click to the server, so the server would never see it. The server does the real work
        // and returns FAIL/SUCCESS, and Fabric then re-sends the block so any client-side prediction
        // (a block briefly vanishing, a log briefly stripping) is undone immediately.
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            if (!isSelector(player.getMainHandItem())) return InteractionResult.PASS;
            if (player instanceof ServerPlayer sp) {
                handleClick(sp, (ServerLevel) level, pos, true);
            }
            return InteractionResult.FAIL;
        });

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            if (!isSelector(player.getMainHandItem())) return InteractionResult.PASS;
            if (hand != InteractionHand.MAIN_HAND) return InteractionResult.FAIL;
            if (player instanceof ServerPlayer sp) {
                handleClick(sp, (ServerLevel) level, hit.getBlockPos(), false);
            }
            return InteractionResult.SUCCESS;
        });

        // Draw the selection outline every half second for builders holding the axe.
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 10 != 0) return;
            for (ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (!SelectionManager.hasSession(p.getUUID()) || !isSelector(p.getMainHandItem())) continue;
                SelectionManager.get(p.getUUID()).ifPresent(sel -> {
                    ServerLevel level = (ServerLevel) p.level();
                    if (level.dimension().identifier().toString().equals(sel.dimension)) {
                        drawOutline(level, SelectionManager.areaOf(sel));
                    }
                });
            }
        });
    }

    public static void handleClick(ServerPlayer player, ServerLevel level, BlockPos pos, boolean first) {
        if (!SelectionManager.hasSession(player.getUUID())) {
            player.sendSystemMessage(Component.literal("Run /chess piece create <colour> <piece> first to use this axe."));
            return;
        }
        SelectionManager.setPos(player.getUUID(), level.dimension().identifier().toString(), pos, first);
        player.sendSystemMessage(Component.literal("Corner " + (first ? "1" : "2") + " set to "
                + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + describeSize(player)));
    }

    public static String describeSize(ServerPlayer player) {
        return SelectionManager.get(player.getUUID())
                .map(s -> {
                    SelectionManager.Area a = SelectionManager.areaOf(s);
                    return " (selection " + a.size().getX() + " x " + a.size().getY() + " x " + a.size().getZ() + ")";
                })
                .orElse("");
    }

    private static void drawOutline(ServerLevel level, SelectionManager.Area area) {
        double x0 = area.min().getX(), y0 = area.min().getY(), z0 = area.min().getZ();
        double x1 = x0 + area.size().getX(), y1 = y0 + area.size().getY(), z1 = z0 + area.size().getZ();
        double[] xs = {x0, x1}, ys = {y0, y1}, zs = {z0, z1};
        for (double y : ys) for (double z : zs) edge(level, x0, y, z, x1, y, z);
        for (double x : xs) for (double z : zs) edge(level, x, y0, z, x, y1, z);
        for (double x : xs) for (double y : ys) edge(level, x, y, z0, x, y, z1);
    }

    private static void edge(ServerLevel level, double ax, double ay, double az, double bx, double by, double bz) {
        double len = Math.max(Math.abs(bx - ax), Math.max(Math.abs(by - ay), Math.abs(bz - az)));
        int points = (int) Math.min(16, Math.max(2, Math.ceil(len)));
        for (int i = 0; i <= points; i++) {
            double t = (double) i / points;
            level.sendParticles(ParticleTypes.END_ROD, ax + (bx - ax) * t, ay + (by - ay) * t, az + (bz - az) * t,
                    1, 0, 0, 0, 0);
        }
    }
}
