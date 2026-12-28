package com.yourname.chess.mixin;

import com.yourname.chess.mc.board.BoardProtection;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Block explosions (TNT, creepers, beds, respawn anchors, end crystals, ghast fireballs, wither skulls) work out
 * a list of block positions to destroy. This takes every position inside a chessboard's reserved volume out of
 * that list, so boards are never damaged. The same list also decides where explosion fire may start, so fire
 * from an explosion cannot start on a board either. Entities still take explosion damage as usual; only blocks
 * are protected.
 */
@Mixin(ServerExplosion.class)
public abstract class ServerExplosionMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Inject(method = "calculateExplodedPositions", at = @At("RETURN"), cancellable = true)
    private void chess$keepBoardsIntact(CallbackInfoReturnable<List<BlockPos>> cir) {
        List<BlockPos> original = cir.getReturnValue();
        if (original == null || original.isEmpty()) return;
        List<BlockPos> kept = new ArrayList<>(original.size());
        for (BlockPos pos : original) {
            if (!BoardProtection.isProtected(this.level, pos)) kept.add(pos);
        }
        if (kept.size() != original.size()) cir.setReturnValue(kept);
    }
}
