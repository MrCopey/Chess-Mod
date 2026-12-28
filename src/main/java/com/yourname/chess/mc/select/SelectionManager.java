package com.yourname.chess.mc.select;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Per-player two-corner selections. Selections are in memory only and are never saved: they exist just
 * to feed {@code /chess piece save}. The selection tool only works for players who ran
 * {@code /chess piece create} (a permission-checked command), so ordinary golden hoes are never affected.
 */
public final class SelectionManager {
    private SelectionManager() {}

    public static final class Selection {
        public String dimension;
        public BlockPos pos1;
        public BlockPos pos2;
    }

    /** The captured area: minimum corner plus size in blocks. */
    public record Area(BlockPos min, Vec3i size) {
        public long volume() {
            return (long) size.getX() * size.getY() * size.getZ();
        }
    }

    private static final Map<UUID, Selection> SELECTIONS = new HashMap<>();
    private static final Set<UUID> BUILDERS = new HashSet<>();

    public static void startSession(UUID player) {
        BUILDERS.add(player);
    }

    public static boolean hasSession(UUID player) {
        return BUILDERS.contains(player);
    }

    public static void forget(UUID player) {
        BUILDERS.remove(player);
        SELECTIONS.remove(player);
    }

    public static void setPos(UUID player, String dimension, BlockPos pos, boolean first) {
        Selection s = SELECTIONS.computeIfAbsent(player, k -> new Selection());
        // Switching dimension invalidates the other corner.
        if (s.dimension != null && !s.dimension.equals(dimension)) {
            s.pos1 = null;
            s.pos2 = null;
        }
        s.dimension = dimension;
        if (first) s.pos1 = pos.immutable();
        else s.pos2 = pos.immutable();
    }

    public static Optional<Selection> get(UUID player) {
        Selection s = SELECTIONS.get(player);
        return s == null || s.pos1 == null || s.pos2 == null ? Optional.empty() : Optional.of(s);
    }

    public static Optional<Selection> getPartial(UUID player) {
        return Optional.ofNullable(SELECTIONS.get(player));
    }

    public static Area areaOf(Selection s) {
        int minX = Math.min(s.pos1.getX(), s.pos2.getX());
        int minY = Math.min(s.pos1.getY(), s.pos2.getY());
        int minZ = Math.min(s.pos1.getZ(), s.pos2.getZ());
        int maxX = Math.max(s.pos1.getX(), s.pos2.getX());
        int maxY = Math.max(s.pos1.getY(), s.pos2.getY());
        int maxZ = Math.max(s.pos1.getZ(), s.pos2.getZ());
        return new Area(new BlockPos(minX, minY, minZ), new Vec3i(maxX - minX + 1, maxY - minY + 1, maxZ - minZ + 1));
    }
}
