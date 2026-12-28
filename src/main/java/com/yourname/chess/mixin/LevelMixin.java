package com.yourname.chess.mixin;

import com.yourname.chess.mc.board.BoardGuard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Every block change in a world ends in {@code Level.setBlock}. This refuses the change when the position is
 * inside a chessboard (see {@link BoardGuard}), whoever or whatever asked: fluids, fire, falling blocks,
 * endermen, wither, lightning, other mods. {@code destroyBlock} is guarded too so that a refused break does
 * not still drop the block's items.
 */
@Mixin(Level.class)
public abstract class LevelMixin {
    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("HEAD"),
            cancellable = true)
    private void chess$guardSetBlock(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                     CallbackInfoReturnable<Boolean> cir) {
        if (BoardGuard.denies((Level) (Object) this, pos)) cir.setReturnValue(false);
    }

    @Inject(
            method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z",
            at = @At("HEAD"),
            cancellable = true)
    private void chess$guardDestroyBlock(BlockPos pos, boolean dropBlock, Entity breaker, int recursionLeft,
                                         CallbackInfoReturnable<Boolean> cir) {
        if (BoardGuard.denies((Level) (Object) this, pos)) cir.setReturnValue(false);
    }
}
