package com.yourname.chess.mc.template;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * Builder-only inspection of a saved piece: pastes it in front of the player, but ONLY into empty air,
 * so a preview can never overwrite someone's build. The pasted boxes are remembered in
 * {@code <world>/chess/previews.json} so {@code /chess piece preview clear} still works after a restart.
 * Clearing turns the box back to air.
 */
public final class PreviewManager {

    public static final class Box {
        public UUID owner;
        public String dimension;
        public int x, y, z, sx, sy, sz;
    }

    public static final class PreviewException extends Exception {
        public PreviewException(String message) {
            super(message);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type LIST_TYPE = new TypeToken<List<Box>>() {}.getType();
    private static final int FLAGS = 2 | 16; // send to clients, no neighbour reactions/drops

    private final Path file;
    private final List<Box> boxes = new ArrayList<>();

    public PreviewManager(Path worldRoot) {
        this.file = worldRoot.resolve("chess").resolve("previews.json");
        try {
            if (Files.isRegularFile(file)) {
                List<Box> loaded = GSON.fromJson(Files.readString(file), LIST_TYPE);
                if (loaded != null) boxes.addAll(loaded);
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[chess] could not read previews.json: " + e);
        }
    }

    /** Pastes the template ahead of the player. Replaces the player's previous preview, if any. */
    public String place(ServerLevel level, ServerPlayer player, StructureTemplate template) throws PreviewException {
        clear(player.level().getServer(), player.getUUID());

        Vec3i size = template.getSize();
        Direction facing = player.getDirection();
        BlockPos feet = player.blockPosition();
        // Put the near edge two blocks in front of the player, centred sideways.
        int distance = 2;
        int cx = feet.getX() + facing.getStepX() * (distance + (facing.getAxis() == Direction.Axis.X ? size.getX() / 2 : 0));
        int cz = feet.getZ() + facing.getStepZ() * (distance + (facing.getAxis() == Direction.Axis.Z ? size.getZ() / 2 : 0));
        BlockPos origin = new BlockPos(cx - size.getX() / 2, feet.getY(), cz - size.getZ() / 2);

        for (int dx = 0; dx < size.getX(); dx++) {
            for (int dy = 0; dy < size.getY(); dy++) {
                for (int dz = 0; dz < size.getZ(); dz++) {
                    if (!level.getBlockState(origin.offset(dx, dy, dz)).isAir()) {
                        throw new PreviewException("The preview area is not empty (blocks at "
                                + origin.getX() + ", " + origin.getY() + ", " + origin.getZ() + " and around). "
                                + "Move to open space; previews never overwrite blocks.");
                    }
                }
            }
        }

        template.placeInWorld(level, origin, origin, new StructurePlaceSettings(), level.getRandom(), 2);

        Box box = new Box();
        box.owner = player.getUUID();
        box.dimension = level.dimension().identifier().toString();
        box.x = origin.getX();
        box.y = origin.getY();
        box.z = origin.getZ();
        box.sx = size.getX();
        box.sy = size.getY();
        box.sz = size.getZ();
        boxes.add(box);
        save();
        return size.getX() + " x " + size.getY() + " x " + size.getZ();
    }

    /** Removes all of this player's previews (turns their boxes back to air). Returns how many were cleared. */
    public int clear(MinecraftServer server, UUID owner) {
        int cleared = 0;
        Iterator<Box> it = boxes.iterator();
        while (it.hasNext()) {
            Box b = it.next();
            if (!b.owner.equals(owner)) continue;
            ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(b.dimension)));
            if (level != null) {
                for (int dx = 0; dx < b.sx; dx++) {
                    for (int dy = 0; dy < b.sy; dy++) {
                        for (int dz = 0; dz < b.sz; dz++) {
                            level.setBlock(new BlockPos(b.x + dx, b.y + dy, b.z + dz), Blocks.AIR.defaultBlockState(), FLAGS);
                        }
                    }
                }
            }
            it.remove();
            cleared++;
        }
        if (cleared > 0) save();
        return cleared;
    }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(boxes, LIST_TYPE));
        } catch (IOException e) {
            System.err.println("[chess] could not write previews.json: " + e);
        }
    }
}
