package com.yourname.chess.match;

/**
 * Where a player in a match may fly (pure Java, no Minecraft types). The zone is the board's footprint plus a margin
 * to every side, from {@link #BELOW} blocks under the board floor upwards without limit (the world's build height
 * is the only top). A player outside it is brought back to the board.
 */
public final class FlightZone {
    private FlightZone() {}

    /** Blocks beyond the board's edge that are still allowed, on every side. */
    public static final double SIDE = 40;
    /** Blocks below the board floor that are still allowed. */
    public static final double BELOW = 5;

    /**
     * @param minX  minimum x of the board footprint (block coordinate)
     * @param minZ  minimum z of the board footprint
     * @param size  side length of the footprint in blocks
     * @param floorY y of the board's floor layer
     */
    public static boolean inside(int minX, int minZ, int size, int floorY, double x, double y, double z) {
        return inside(minX, minZ, size, floorY, x, y, z, SIDE, BELOW);
    }

    public static boolean inside(int minX, int minZ, int size, int floorY, double x, double y, double z,
                                 double side, double below) {
        if (x < minX - side || x > minX + size + side) return false;
        if (z < minZ - side || z > minZ + size + side) return false;
        return y >= floorY - below;
    }
}
