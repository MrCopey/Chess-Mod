package com.yourname.chess.mixin;

import com.yourname.chess.mc.board.BoardProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Before a piston moves anything it asks this class which blocks it will push or destroy. If the answer touches
 * a chessboard's reserved volume (a block being moved, the square it would move into, a block it would crush,
 * or the spot the piston head goes), the whole push is refused: the piston simply does not move.
 *
 * <p>This stops pistons (and sticky pistons, slime and honey chains) from pushing blocks into a board or
 * pulling blocks out of one.
 */
@Mixin(PistonStructureResolver.class)
public abstract class PistonStructureResolverMixin {
    @Shadow
    @Final
    private Level level;

    @Shadow
    @Final
    private BlockPos startPos;

    @Inject(method = "resolve", at = @At("RETURN"), cancellable = true)
    private void chess$keepBoardsStill(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) return; // already refused
        PistonStructureResolver self = (PistonStructureResolver) (Object) this;
        Direction push = self.getPushDirection();

        if (BoardProtection.isProtected(this.level, this.startPos)) {
            cir.setReturnValue(false);
            return;
        }
        for (BlockPos pos : self.getToPush()) {
            if (BoardProtection.isProtected(this.level, pos)
                    || BoardProtection.isProtected(this.level, pos.relative(push))) {
                cir.setReturnValue(false);
                return;
            }
        }
        for (BlockPos pos : self.getToDestroy()) {
            if (BoardProtection.isProtected(this.level, pos)) {
                cir.setReturnValue(false);
                return;
            }
        }
    }
}
