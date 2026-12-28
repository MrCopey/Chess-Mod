package com.yourname.chess.mc.bots;

import com.yourname.chess.mc.board.Board;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.phys.Vec3;

import java.util.Random;

/**
 * Visual effects any bot can use. Bots have no body in the world, so lasers come from a point high above the
 * middle of the board. Nothing here damages anything: lightning is "visual only" (no fire, no damage) and the
 * laser is particles and a sound.
 */
public final class BotFx {
    private BotFx() {}

    /** How high above the board the "gaze" is. */
    private static final int ORIGIN_HEIGHT = 16;
    private static final DustParticleOptions RED = new DustParticleOptions(0xFF1818, 1.3f);

    public static Vec3 origin(Board board) {
        BlockPos min = board.min;
        return new Vec3(min.getX() + board.size() / 2.0, min.getY() + board.height + ORIGIN_HEIGHT,
                min.getZ() + board.size() / 2.0);
    }

    /** Centre of a square, a little above the floor (where a piece's body is). */
    public static Vec3 squareTarget(Board board, int square, double lift) {
        BlockPos c = board.squareMin(square);
        return new Vec3(c.getX() + board.squareSize / 2.0, c.getY() + lift, c.getZ() + board.squareSize / 2.0);
    }

    /** Enderman's teleport: portal particles and the enderman sound at the square the piece leaves and the one it reaches. Visual only. */
    public static void teleportPoof(ServerLevel level, Board board, int from, int to) {
        for (int sq : new int[]{from, to}) {
            Vec3 p = squareTarget(board, sq, 2.5);
            level.sendParticles(ParticleTypes.PORTAL, p.x, p.y, p.z, 60, 1.5, 2.0, 1.5, 0.6);
            level.playSound(null, p.x, p.y, p.z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.HOSTILE, 1.0f, sq == from ? 1.0f : 1.2f);
        }
    }

    /**
     * Marloww's illegal move: a burst of electric sparks and enchanting glyphs on the square the piece leaves and the one it reaches,
     * with a short high-pitched crackle (the vanilla thunder sound, played quietly). Visual only.
     */
    public static void glitch(ServerLevel level, Board board, int from, int to) {
        for (int sq : new int[]{from, to}) {
            Vec3 p = squareTarget(board, sq, 2.5);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.x, p.y, p.z, 40, 1.2, 1.8, 1.2, 0.3);
            level.sendParticles(ParticleTypes.ENCHANT, p.x, p.y, p.z, 30, 1.5, 2.0, 1.5, 0.8);
            level.playSound(null, p.x, p.y, p.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.HOSTILE, 0.3f, sq == from ? 1.6f : 2.0f);
        }
    }

    /** ChatGPT's summon: a piece appears out of nowhere. Witch and enchant particles with the vanilla evoker spell sound. Visual only. */
    public static void summon(ServerLevel level, Board board, int square) {
        Vec3 p = squareTarget(board, square, 2.5);
        level.sendParticles(ParticleTypes.WITCH, p.x, p.y, p.z, 40, 1.2, 1.8, 1.2, 0.2);
        level.sendParticles(ParticleTypes.ENCHANT, p.x, p.y, p.z, 30, 1.5, 2.0, 1.5, 0.8);
        level.playSound(null, p.x, p.y, p.z, SoundEvents.EVOKER_CAST_SPELL, SoundSource.HOSTILE, 0.8f, 1.2f);
    }

    /**
     * Villager's accepted trade: happy-villager sparkles on every square that empties and the vanilla villager trade sound once.
     * Visual only.
     */
    public static void tradePoof(ServerLevel level, Board board, java.util.List<Integer> squares) {
        boolean first = true;
        for (int sq : squares) {
            Vec3 p = squareTarget(board, sq, 2.5);
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, p.x, p.y, p.z, 25, 1.2, 1.8, 1.2, 0.1);
            if (first) level.playSound(null, p.x, p.y, p.z, SoundEvents.VILLAGER_TRADE, SoundSource.NEUTRAL, 1.0f, 1.0f);
            first = false;
        }
    }

    /** Creeper's blast on a square: explosion particles and sound. Visual only (no block is touched, nobody is hurt). */
    public static void boom(ServerLevel level, Board board, int square, boolean big) {
        Vec3 p = squareTarget(board, square, 2.5);
        level.sendParticles(big ? ParticleTypes.EXPLOSION_EMITTER : ParticleTypes.EXPLOSION, p.x, p.y, p.z,
                big ? 1 : 6, 1.0, 1.0, 1.0, 0.0);
        level.sendParticles(ParticleTypes.SMOKE, p.x, p.y, p.z, 20, 1.2, 1.5, 1.2, 0.02);
        level.playSound(null, p.x, p.y, p.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, big ? 1.0f : 0.6f, 1.0f);
    }

    /** Warden's sonic boom on a square: the vanilla sonic boom particle and sound. Visual only. */
    public static void sonicBoom(ServerLevel level, Board board, int square) {
        Vec3 p = squareTarget(board, square, 2.5);
        level.sendParticles(ParticleTypes.SONIC_BOOM, p.x, p.y, p.z, 1, 0, 0, 0, 0);
        level.playSound(null, p.x, p.y, p.z, SoundEvents.WARDEN_SONIC_BOOM, SoundSource.HOSTILE, 0.8f, 1.0f);
    }

    /**
     * Skeleton's arrow: a line of crit particles from a point above and beside the square down onto it, the skeleton
     * shoot sound and an arrow hit. {@code sniper} makes it a long shot from high above with a red aiming dot, a
     * burst on impact and lower sounds. Visual only (no entity, nothing is hurt).
     */
    public static void arrowShot(ServerLevel level, Board board, int square, boolean sniper) {
        Vec3 to = squareTarget(board, square, 1.5);
        Vec3 from = sniper ? origin(board) : new Vec3(to.x - 4, to.y + 7, to.z - 4);
        int points = (int) Math.max(6, Math.min(sniper ? 90 : 40, Math.ceil(from.distanceTo(to) * 2.5)));
        for (int i = 0; i <= points; i++) {
            double t = (double) i / points;
            level.sendParticles(ParticleTypes.CRIT, from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t,
                    from.z + (to.z - from.z) * t, 1, 0, 0, 0, 0);
        }
        level.playSound(null, to.x, to.y, to.z, SoundEvents.SKELETON_SHOOT, SoundSource.HOSTILE, 1.0f, sniper ? 0.6f : 1.0f);
        level.playSound(null, to.x, to.y, to.z, SoundEvents.ARROW_HIT, SoundSource.HOSTILE, 1.0f, sniper ? 0.7f : 1.0f);
        if (sniper) {
            level.sendParticles(RED, to.x, to.y, to.z, 12, 0.3, 0.3, 0.3, 0);
            level.sendParticles(ParticleTypes.CRIT, to.x, to.y, to.z, 25, 0.4, 0.6, 0.4, 0.2);
        }
    }

    /** One harmless lightning bolt at a point. */
    public static void lightningAt(ServerLevel level, double x, double y, double z) {
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level, EntitySpawnReason.TRIGGERED);
        if (bolt == null) return;
        bolt.setPos(x, y, z);
        bolt.setVisualOnly(true);
        level.addFreshEntity(bolt);
    }

    /** 1 to 3 bolts landing in a ring around the board. */
    public static void lightningAroundBoard(ServerLevel level, Board board, Random random) {
        double cx = board.min.getX() + board.size() / 2.0;
        double cz = board.min.getZ() + board.size() / 2.0;
        int strikes = 1 + random.nextInt(3);
        for (int i = 0; i < strikes; i++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double dist = board.size() / 2.0 + 3 + random.nextDouble() * 8;
            lightningAt(level, cx + Math.cos(angle) * dist, board.min.getY(), cz + Math.sin(angle) * dist);
        }
    }

    /** A red beam of particles from the gaze point to a target, with a zap sound at the end. */
    public static void laser(ServerLevel level, Vec3 from, Vec3 to) {
        double len = from.distanceTo(to);
        int points = (int) Math.max(4, Math.min(80, Math.ceil(len * 2)));
        for (int i = 0; i <= points; i++) {
            double t = (double) i / points;
            level.sendParticles(RED, from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t,
                    from.z + (to.z - from.z) * t, 1, 0, 0, 0, 0);
        }
        level.sendParticles(ParticleTypes.FLAME, to.x, to.y, to.z, 6, 0.15, 0.15, 0.15, 0.02);
        level.playSound(null, to.x, to.y, to.z, SoundEvents.WARDEN_SONIC_BOOM, SoundSource.HOSTILE, 0.5f, 1.8f);
    }

    public static void laserAtSquare(ServerLevel level, Board board, int square) {
        laser(level, origin(board), squareTarget(board, square, 1.5));
    }

    public static void laserAtPlayer(ServerLevel level, Board board, ServerPlayer player) {
        Vec3 target = player.getEyePosition().subtract(0, 0.4, 0);
        laser(level, origin(board), target);
        level.playSound(null, target.x, target.y, target.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.HOSTILE, 0.8f, 1.2f);
    }
}
