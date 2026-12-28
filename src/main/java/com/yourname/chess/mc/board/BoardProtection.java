package com.yourname.chess.mc.board;

import com.yourname.chess.mc.ChessMod;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;

/**
 * Nobody can break, place or use blocks inside a board's reserved volume (floor, pieces and the airspace
 * above them). Only {@code /chess board remove} changes it back.
 *
 * <p>Player actions are handled by the events below. Everything else (explosions, pistons, fluids, fire,
 * entities, other mods) is handled by mixins: {@code ServerExplosionMixin}, {@code PistonStructureResolverMixin}
 * and, as the catch-all, {@code LevelMixin} with {@link BoardGuard}, which refuses any block write inside a
 * board unless it comes from this mod's own renderer or snapshot restore.
 */
public final class BoardProtection {
    private BoardProtection() {}

    public static boolean isProtected(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel sl)) return false;
        BoardManager boards = ChessMod.boards();
        return boards != null && boards.isProtected(sl, pos);
    }

    public static void register() {
        // Breaking (survival and creative). Returning false cancels the break.
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !isProtected(level, pos));

        // Server-side only: if the client also cancelled, the click packet would never reach the server.
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            // Left-click on a board block: cancels the player's premoves (see Play.onAttack).
            if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
                com.yourname.chess.mc.match.Play.onAttack(sp, pos);
            }
            return isProtected(level, pos) ? InteractionResult.FAIL : InteractionResult.PASS;
        });

        // Right-click on empty air (target out of normal reach): click the board square you are looking at.
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            if (player instanceof net.minecraft.server.level.ServerPlayer sp
                    && com.yourname.chess.mc.match.Play.onAirClick(sp, hand)) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });

        // Placing blocks against, or into, the protected volume; using blocks inside it.
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level.isClientSide()) return InteractionResult.PASS;
            BlockPos clicked = hit.getBlockPos();
            // Click-to-move: a right-click inside a match board selects or moves a piece.
            if (player instanceof net.minecraft.server.level.ServerPlayer sp
                    && com.yourname.chess.mc.match.Play.onClick(sp, clicked, hand)) {
                return InteractionResult.FAIL;
            }
            if (isProtected(level, clicked) || isProtected(level, clicked.relative(hit.getDirection()))) {
                return InteractionResult.FAIL;
            }
            return InteractionResult.PASS;
        });
    }
}
