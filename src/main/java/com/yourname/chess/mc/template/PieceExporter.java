package com.yourname.chess.mc.template;

import com.yourname.chess.mc.PieceId;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Copies saved world templates into files that become part of the mod JAR.
 *
 * <p>Where they go:
 * <ul>
 *   <li>In a development run ({@code ./gradlew runClient}) the game folder is {@code <project>/run}, so the
 *       project's {@code src/main/resources} is right next to it and is written to directly.</li>
 *   <li>Otherwise (a normal install) they go to {@code <game folder>/chess_export/}, with the same
 *       {@code data/chess/structures/pieces/} layout, ready to drag into {@code src/main/resources}.</li>
 * </ul>
 * The saved file is copied byte for byte, so nothing is lost or re-encoded.
 */
public final class PieceExporter {
    private PieceExporter() {}

    public record Target(Path piecesDir, boolean intoProjectSources) {}

    public static Target target() {
        Path game = FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
        Path project = game.getParent();
        if (FabricLoader.getInstance().isDevelopmentEnvironment() && project != null
                && Files.isDirectory(project.resolve("src").resolve("main"))) {
            return new Target(project.resolve("src/main/resources/data/chess/structures/pieces"), true);
        }
        return new Target(game.resolve("chess_export/data/chess/structures/pieces"), false);
    }

    /** Exports one piece of a set into {@code <pieces>/<set>/}. Empty if the piece has no saved world template. */
    public static java.util.Optional<Path> export(TemplateStore store, String set, PieceId id, Target target) throws IOException {
        java.util.Optional<Path> source = store.worldFile(set, id);
        if (source.isEmpty()) return java.util.Optional.empty();
        Path folder = target.piecesDir().resolve(set);
        Files.createDirectories(folder);
        Path out = folder.resolve(id.fileName() + ".nbt");
        Files.copy(source.get(), out, StandardCopyOption.REPLACE_EXISTING);
        return java.util.Optional.of(out);
    }

    /** Exports the set's set_info.json (name, description, icon) next to its pieces, if the world has one. */
    public static java.util.Optional<Path> exportInfo(TemplateStore store, String set, Target target) throws IOException {
        java.util.Optional<Path> source = store.worldInfoFile(set);
        if (source.isEmpty()) return java.util.Optional.empty();
        Path folder = target.piecesDir().resolve(set);
        Files.createDirectories(folder);
        Path out = folder.resolve(TemplateStore.INFO_FILE);
        Files.copy(source.get(), out, StandardCopyOption.REPLACE_EXISTING);
        return java.util.Optional.of(out);
    }
}
