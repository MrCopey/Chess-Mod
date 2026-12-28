package com.yourname.chess.mc;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.permissions.Permissions;

/**
 * Single place for permission checks. 1.21.11 replaced integer op levels with permission objects, so
 * if the constant below does not compile, this is the only file to fix.
 */
public final class Perms {
    private Perms() {}

    /** Who may build, save, preview and (later) export pieces: game-master level and above (op level 2). */
    public static boolean isBuilder(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }
}
