package com.yourname.chess.mc;

import com.google.gson.JsonParser;
import com.yourname.chess.match.Versions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Asks GitHub once, when the server starts, whether there is a newer release. If there is, it says so in the log and
 * to operators. Nothing is downloaded or installed. It runs in the background, and if GitHub cannot be reached the
 * only effect is one log line.
 */
public final class UpdateChecker {
    private UpdateChecker() {}

    private static final String LATEST = "https://api.github.com/repos/MrCopey/Chess-Mod/releases/latest";
    private static final String PAGE = "https://github.com/MrCopey/Chess-Mod/releases/latest";

    /** The newer version, or null. Only touched on the server thread. */
    private static String available;
    private static String current;

    public static void start(MinecraftServer server) {
        available = null;
        current = FabricLoader.getInstance().getModContainer(ChessMod.MOD_ID)
                .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse(null);
        if (current == null) return;

        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(LATEST))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Chess-Mod/" + current)
                .build();
        client.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenAccept(response -> {
                    if (response.statusCode() != 200) {
                        System.out.println("[chess] update check skipped: GitHub answered " + response.statusCode());
                        return;
                    }
                    String latest = JsonParser.parseString(response.body()).getAsJsonObject().get("tag_name").getAsString();
                    if (!Versions.isNewer(latest, current)) {
                        System.out.println("[chess] up to date (version " + current + ")");
                        return;
                    }
                    server.execute(() -> {
                        available = latest.replaceFirst("^[vV]", "");
                        System.out.println("[chess] version " + available + " is available (you have " + current + "): " + PAGE);
                        server.getPlayerList().getPlayers().forEach(UpdateChecker::tell);
                    });
                })
                .exceptionally(e -> {
                    System.out.println("[chess] update check failed: " + e.getMessage());
                    return null;
                });
    }

    /** Tells an operator about a newer version, if one was found. Does nothing for everyone else. */
    public static void tell(ServerPlayer player) {
        if (available == null || !Perms.isBuilder(player.createCommandSourceStack())) return;
        player.sendSystemMessage(Component.literal("[Chess] Version " + available + " is available (you have "
                + current + "). ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal("[Download]").withStyle(s -> s.withColor(ChatFormatting.AQUA)
                        .withUnderlined(true).withClickEvent(new ClickEvent.OpenUrl(URI.create(PAGE))))));
    }
}
