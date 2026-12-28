package com.yourname.chess.mc.template;

/**
 * What the Chess Sets menu shows for one set: its name, its description and the block used as its icon.
 * Read from the {@code set_info.json} file inside the set's folder.
 *
 * @param bundled true when the set is shipped inside the mod JAR, false when it only exists in this world
 */
public record SetInfo(String id, String name, String description, String icon, boolean bundled) {
    public static final String DEFAULT_ICON = "minecraft:quartz_block";
}
