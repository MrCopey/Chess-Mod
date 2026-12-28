package com.yourname.chess.mc.board;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Last line of defence for boards. {@code mixin.LevelMixin} asks {@link #denies} before ANY block is written
 * in a world; blocks inside a board's reserved volume are refused unless the write comes from inside a
 * {@link #allow() bypass window}, which only this mod's own board code opens (the piece renderer and the
 * snapshot restore). That covers water and lava, fire, falling blocks, endermen, mobs that break blocks,
 * lightning and anything else that ends in a block write, in one place.
 *
 * <p>Side effect, on purpose: commands such as /setblock, /fill and /clone, and editing tools such as
 * WorldEdit, cannot change blocks inside a board either. Use /chess board remove first.
 */
public final class BoardGuard {
    private BoardGuard() {}

    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    /** Opens a bypass window for this thread; use in try-with-resources. Windows nest. */
    public static Window allow() {
        DEPTH.get()[0]++;
        return Window.INSTANCE;
    }

    public static boolean isAllowed() {
        return DEPTH.get()[0] > 0;
    }

    /** True when a block write at this position must be refused. Cheap when no board is near. */
    public static boolean denies(Level level, BlockPos pos) {
        return BoardProtection.isProtected(level, pos) && !isAllowed();
    }

    public static final class Window implements AutoCloseable {
        private static final Window INSTANCE = new Window();

        private Window() {}

        @Override
        public void close() {
            int[] d = DEPTH.get();
            if (d[0] > 0) d[0]--;
        }
    }
}
