package com.yourname.chess.mc.fx;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Game;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.match.ChessMatch;
import com.yourname.chess.mc.match.MatchRoom;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Sounds and on-screen titles for a match. Everything is sent privately to the players concerned (as packets),
 * so nothing is added to the world and nothing touches anyone's inventory.
 *
 * <ul>
 *   <li>Sounds go to the match's players wherever they are, and to anyone standing within
 *       {@link #HEAR_RANGE} blocks of the board.</li>
 *   <li>Titles go only to the match's players.</li>
 * </ul>
 * All sounds are vanilla ones, so a resource pack can change them.
 */
public final class ChessFx {
    private ChessFx() {}

    /** How far from the edge of the board a bystander still hears the game. */
    private static final double HEAR_RANGE = 48;

    // ---------------------------------------------------------------- public hooks

    /** A move was played (call before the board is redrawn). */
    public static void moved(MinecraftServer server, MatchRoom room, MoveRecord rec) {
        List<ServerPlayer> listeners = listeners(server, room);
        boolean finished = room.match.phase() == ChessMatch.Phase.FINISHED;

        for (ServerPlayer p : listeners) {
            if (rec.captured() != null || rec.enPassant()) {
                play(p, SoundEvents.ANVIL_LAND, 0.55f, 1.15f);
            } else if (rec.castling()) {
                play(p, SoundEvents.NETHERITE_BLOCK_PLACE, 1.0f, 0.8f);
            } else {
                play(p, SoundEvents.NETHERITE_BLOCK_PLACE, 1.0f, 1.0f);
            }
        }
        if (finished) return; // the result fanfare is played by finished()

        Optional<ChessMatch.Turn> next = room.match.currentTurn();
        if (next.isEmpty()) return;

        if (rec.check()) {
            for (ServerPlayer p : listeners) play(p, SoundEvents.BELL_BLOCK, 0.9f, 1.3f);
            for (UUID u : room.match.team(next.get().color())) {
                ServerPlayer p = online(server, room, u);
                if (p != null) {
                    title(p, Component.literal("CHECK!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
                            Component.literal("Your king is under attack").withStyle(ChatFormatting.GRAY),
                            4, 28, 10);
                }
            }
        }

        // A soft chime for the player who has to move now.
        ServerPlayer mover = online(server, room, next.get().player());
        if (mover != null) play(mover, SoundEvents.NOTE_BLOCK_CHIME, 0.7f, 1.7f);
    }

    /** The match has just started. */
    public static void started(MinecraftServer server, MatchRoom room) {
        for (ServerPlayer p : listeners(server, room)) play(p, SoundEvents.BEACON_ACTIVATE, 0.6f, 1.2f);
        for (UUID u : room.humans()) {
            ServerPlayer p = online(server, room, u);
            if (p == null) continue;
            Optional<Color> mine = room.match.colorOf(u);
            String side = mine.map(ChessFx::pretty).orElse("");
            title(p, Component.literal("GAME ON").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                    Component.literal(side.isEmpty() ? "Good luck!" : "You are playing " + side + ". Good luck!")
                            .withStyle(ChatFormatting.YELLOW),
                    8, 40, 12);
        }
    }

    /** The match has just ended (checkmate, resignation, draw, forfeit or the host ending it). */
    public static void finished(MinecraftServer server, MatchRoom room) {
        Game g = room.match.game();
        Game.Status status = g.status();
        Color winner = g.winner();
        boolean aborted = status == Game.Status.ABORTED;

        String reason = switch (status) {
            case CHECKMATE -> "Checkmate";
            case RESIGNED -> "Resignation";
            case STALEMATE -> "Stalemate";
            case DRAW_FIFTY_MOVE -> "Fifty-move rule";
            case DRAW_THREEFOLD -> "Threefold repetition";
            case DRAW_INSUFFICIENT_MATERIAL -> "Not enough material";
            case DRAW_AGREED -> "Draw agreed";
            case TIMEOUT -> "Out of time";
            case DRAW_TIMEOUT_INSUFFICIENT -> "Out of time, no mating material";
            case NO_MOVES_WIN -> "No pieces or moves left";
            case KING_EXPLODED -> "King blown up";
            case ABORTED -> "The match was ended";
            default -> "";
        };
        String subtitleText = reason + (winner != null ? "  ·  " + pretty(winner) + " wins" : "");

        for (ServerPlayer p : listeners(server, room)) {
            Optional<Color> mine = room.match.colorOf(p.getUUID());
            if (mine.isEmpty()) {
                play(p, SoundEvents.NOTE_BLOCK_CHIME, 0.8f, 1.0f); // a bystander: just a neutral chime
                continue;
            }
            if (aborted) {
                title(p, Component.literal("MATCH ENDED").withStyle(ChatFormatting.GRAY, ChatFormatting.BOLD),
                        Component.literal(subtitleText).withStyle(ChatFormatting.GRAY), 6, 50, 15);
            } else if (winner == null) {
                play(p, SoundEvents.NOTE_BLOCK_FLUTE, 0.9f, 1.0f);
                title(p, Component.literal("DRAW").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD),
                        Component.literal(subtitleText).withStyle(ChatFormatting.GRAY), 6, 70, 20);
            } else if (mine.get() == winner) {
                play(p, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
                title(p, Component.literal("VICTORY").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD),
                        Component.literal(subtitleText).withStyle(ChatFormatting.GRAY), 6, 70, 20);
            } else {
                play(p, SoundEvents.BEACON_DEACTIVATE, 0.9f, 1.0f);
                title(p, Component.literal("DEFEAT").withStyle(ChatFormatting.RED, ChatFormatting.BOLD),
                        Component.literal(subtitleText).withStyle(ChatFormatting.GRAY), 6, 70, 20);
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String pretty(Color c) {
        String n = c.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    private static ServerPlayer online(MinecraftServer server, MatchRoom room, UUID id) {
        if (room.isBot(id)) return null;
        return server.getPlayerList().getPlayer(id);
    }

    /** The match's online players, plus anyone close to the board in the same dimension. */
    private static List<ServerPlayer> listeners(MinecraftServer server, MatchRoom room) {
        List<ServerPlayer> out = new ArrayList<>();
        double cx = room.board.min.getX() + room.board.size() / 2.0;
        double cz = room.board.min.getZ() + room.board.size() / 2.0;
        double range = HEAR_RANGE + room.board.size() / 2.0;
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            boolean member = room.match.hasPlayer(p.getUUID());
            double dx = p.getX() - cx;
            double dz = p.getZ() - cz;
            boolean near = p.level().dimension().identifier().toString().equals(room.board.dimension)
                    && dx * dx + dz * dz <= range * range;
            if (member || near) out.add(p);
        }
        return out;
    }

    /** Plays a sound for one player only, centred on them (so it is not quieter far from the board). */
    public static void play(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
        play(player, BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), volume, pitch);
    }

    public static void play(ServerPlayer player, Holder<SoundEvent> sound, float volume, float pitch) {
        player.connection.send(new ClientboundSoundPacket(sound, SoundSource.MASTER,
                player.getX(), player.getY(), player.getZ(), volume, pitch, player.getRandom().nextLong()));
    }

    private static void title(ServerPlayer player, Component title, Component subtitle, int in, int stay, int out) {
        player.connection.send(new ClientboundSetTitlesAnimationPacket(in, stay, out));
        player.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        player.connection.send(new ClientboundSetTitleTextPacket(title));
    }
}
