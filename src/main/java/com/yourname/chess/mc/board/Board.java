package com.yourname.chess.mc.board;

import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.match.ChessMatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;

import java.util.UUID;

/**
 * One chessboard in the world: where it is, how it is rotated, and the game shown on it.
 *
 * <p>The footprint is M x M blocks (M = 8 x squareSize + 2 x border) with its minimum corner at {@link #min}.
 * {@code min.y} is the floor layer (border, labels and squares); the {@link #height} layers above it are
 * reserved airspace for the pieces. The geometry itself lives in the pure {@link Geometry} class.
 */
public final class Board {
    public final int id;
    public final String dimension;
    public final BlockPos min;
    public final Rotation rotation;
    public final int squareSize;
    public final int height;
    /** Blocks of border (with the A-H and 1-8 labels) around the squares; 0 on boards from older versions. */
    public final int border;
    /** Who created it; null for boards made with the builder commands. */
    public final UUID owner;

    /** Which Chess Set (piece style) this board is built with, e.g. chess_1. Saved with the board. */
    private volatile String set = com.yourname.chess.match.SetIds.DEFAULT;

    private Game game;
    private ChessMatch match;
    /** What is physically built on the board right now (the renderer diffs this against the game). */
    final Piece[] displayed = new Piece[64];

    public Board(int id, String dimension, BlockPos min, Rotation rotation, int squareSize, int height,
                 int border, UUID owner, Game game) {
        this.id = id;
        this.dimension = dimension;
        this.min = min.immutable();
        this.rotation = rotation;
        this.squareSize = squareSize;
        this.height = height;
        this.border = border;
        this.owner = owner;
        setGame(game);
    }

    public String set() {
        return set;
    }

    public void setSet(String set) {
        this.set = set;
    }

    /** The game shown on this board: the match's game when a match is attached, otherwise the board's own. */
    public Game game() {
        return match != null ? match.game() : game;
    }

    public ChessMatch match() {
        return match;
    }

    /** Attaches a match; the world is assumed to already show the match's position. */
    public void setMatch(ChessMatch match) {
        this.match = match;
        if (match != null) {
            for (int sq = 0; sq < 64; sq++) displayed[sq] = match.game().position().pieceAt(sq);
        }
    }

    /** Replaces the game and assumes the world already shows that position (used on load). */
    public void setGame(Game game) {
        this.game = game;
        for (int sq = 0; sq < 64; sq++) displayed[sq] = game.position().pieceAt(sq);
    }

    /** Replaces the game without touching what is believed to be displayed (the renderer then syncs). */
    public void replaceGame(Game game) {
        this.game = game;
    }

    /** True when the renderer has a piece built on this square. */
    public boolean isOccupied(int sq) {
        return displayed[sq] != null;
    }

    /** Side length of the whole footprint (squares plus border) in blocks. */
    public int size() {
        return Geometry.footprint(squareSize, border);
    }

    /** Footprint corner at the top of the reserved airspace (inclusive). */
    public BlockPos max() {
        return min.offset(size() - 1, height, size() - 1);
    }

    public boolean contains(String dim, BlockPos pos) {
        if (!dimension.equals(dim)) return false;
        return pos.getX() >= min.getX() && pos.getX() < min.getX() + size()
                && pos.getZ() >= min.getZ() && pos.getZ() < min.getZ() + size()
                && pos.getY() >= min.getY() && pos.getY() <= min.getY() + height;
    }

    /** Same as {@link #contains} but ignores the dimension; a cheap first test before comparing names. */
    public boolean inBox(BlockPos pos) {
        return pos.getX() >= min.getX() && pos.getX() < min.getX() + size()
                && pos.getZ() >= min.getZ() && pos.getZ() < min.getZ() + size()
                && pos.getY() >= min.getY() && pos.getY() <= min.getY() + height;
    }

    public boolean overlaps(Board other) {
        if (!dimension.equals(other.dimension)) return false;
        return min.getX() < other.min.getX() + other.size() && other.min.getX() < min.getX() + size()
                && min.getZ() < other.min.getZ() + other.size() && other.min.getZ() < min.getZ() + size()
                && min.getY() <= other.min.getY() + other.height && other.min.getY() <= min.getY() + height;
    }

    /** Quarter turns clockwise, matching Minecraft's rotation order (none, 90, 180, counter-clockwise 90). */
    public int quarter() {
        return rotation.ordinal();
    }

    /** World position of the minimum corner of a square, at floor level. */
    public BlockPos squareMin(int sq) {
        int[] d = Geometry.squareMin(quarter(), squareSize, border, sq);
        return new BlockPos(min.getX() + d[0], min.getY(), min.getZ() + d[1]);
    }

    /** The square a block belongs to (the floor or the airspace above it), or -1 for the border / outside. */
    public int squareAt(BlockPos pos) {
        return Geometry.squareAt(quarter(), squareSize, border, pos.getX() - min.getX(), pos.getZ() - min.getZ());
    }

    /** Converts a footprint offset in the un-rotated frame into a world position at floor level. */
    public BlockPos worldAtLocal(int lx, int lz) {
        int[] d = Geometry.rotate(quarter(), size(), lx, lz);
        return new BlockPos(min.getX() + d[0], min.getY(), min.getZ() + d[1]);
    }
}
