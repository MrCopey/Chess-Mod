package com.yourname.chess.bots;

import com.yourname.chess.engine.bot.MovePolicy;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A bot's configuration: who it is, how strong, its chess style, how chatty it is and which special abilities
 * it has. A new bot is a new profile file, not new engine code. See {@code data/chess/bots/profiles}.
 *
 * @param id              file id, e.g. {@code evil_levy}
 * @param name            name shown in chat and in the match, e.g. "Evil Levy"
 * @param elo             target strength
 * @param rookBonusCp     style: bonus for moving a rook, applied only between near-equal moves
 * @param speakChance     base chance (0..1) to comment on an ordinary event
 * @param quietPlies      the bot talks at most once per this many of its own moves, except for big events
 * @param idleMinSeconds  shortest silence before an unprompted line
 * @param idleMaxSeconds  longest silence before an unprompted line
 * @param abilities       special abilities, by id (see {@link Abilities})
 * @param lightningChance chance per qualifying event that lightning strikes
 * @param lightningEvents events that can call lightning
 * @param kickMessage     text shown when the stalemate sequence removes a player ({player} / {bot} are filled in)
 * @param blurb           one or two sentences shown in the bot menu
 * @param calculates      false for bots that mostly pick moves without calculating (Mr Random, The King ...): they get
 *                        no thinking on the player's turn, since there is nothing to prepare. Default: true only for
 *                        policies that normally end in a plain engine search ({@link MovePolicy#canPrepare()})
 * @param movePolicy      how the bot chooses its move: {@code style.policy} and the numbers that go with it
 * @param pawnCaptureBonusCp style: bonus for capturing a pawn, applied only between near-equal moves ("loves taking pawns")
 * @param creativeChance  {@code abilities.creativeMode.chance}: chance per turn to use Creative Mode once it is allowed
 * @param creativeMinMoves {@code abilities.creativeMode.minMoves}: own moves to make before it may be used
 * @param escapeChance    {@code abilities.manhuntEscape.chance}: chance to use Manhunt Escape when the king is in check
 * @param teleportChance  {@code abilities.teleport.chance}: chance per turn to use Teleport once it is allowed
 * @param teleportMinMoves {@code abilities.teleport.minMoves}: own moves to make before it may be used
 * @param explosionChance {@code abilities.explosion.chance}: chance per turn to use Explosion once it is allowed
 * @param explosionMinMoves {@code abilities.explosion.minMoves}: own moves to make before it may be used
 * @param clutchChance    {@code abilities.clutch.chance}: chance per turn in danger of checkmate to search harder for a defence
 * @param rangedBonusCp   style: size of Skeleton's long-range nudges (long moves, open files, keeping its distance), see {@code RootBias.ranged}
 * @param sniperChance    {@code abilities.sniper.chance}: chance that capturing a queen is a sniper shot (needs {@code abilities.sniper})
 * @param illegalKingChance {@code abilities.illegalMoves.kingChance}: chance per turn that a bot with Illegal moves moves its king (normally) instead
 * @param illegalBestChance {@code abilities.illegalMoves.bestChance}: chance that it picks the best looking of its candidate illegal moves
 * @param tradeChance   {@code abilities.trading.chance}: chance per turn that a bot with Trading offers the player a trade
 * @param tradeMinMoves {@code abilities.trading.minMoves}: own moves to make before it may offer one
 * @param pause           how often and how long the bot waits before moving (waiting only, see {@link ThinkPause})
 */
public record BotProfile(String id, String name, int elo, int rookBonusCp, double speakChance, int quietPlies,
                         int idleMinSeconds, int idleMaxSeconds, Set<String> abilities, double lightningChance,
                         Set<GameEvent> lightningEvents, String kickMessage, String blurb, boolean calculates,
                         MovePolicy movePolicy, int pawnCaptureBonusCp, ThinkPause pause, double creativeChance,
                         int creativeMinMoves, double escapeChance, double teleportChance,
                         int teleportMinMoves, double explosionChance, int explosionMinMoves,
                         double clutchChance, int rangedBonusCp, double sniperChance,
                         double illegalKingChance, double illegalBestChance, double tradeChance, int tradeMinMoves) {

    public boolean has(String ability) {
        return abilities.contains(ability);
    }

    public static BotProfile parse(String json) {
        Map<String, Object> r = MiniJson.object(json);
        Map<String, Object> style = MiniJson.obj(r, "style");
        Map<String, Object> talk = MiniJson.obj(r, "commentary");
        Map<String, Object> ab = MiniJson.obj(r, "abilities");
        Map<String, Object> lightning = MiniJson.obj(ab, "lightning");
        Set<String> abilities = new HashSet<>();
        for (Map.Entry<String, Object> e : ab.entrySet()) {
            if (!(e.getValue() instanceof Map<?, ?> m) || !Boolean.FALSE.equals(m.get("enabled"))) abilities.add(e.getKey());
        }
        Set<GameEvent> events = new HashSet<>();
        for (String k : MiniJson.strings(lightning, "onEvents")) {
            events.add(GameEvent.valueOf(k.toUpperCase(java.util.Locale.ROOT)));
        }
        String id = MiniJson.str(r, "id", null);
        if (id == null) throw new IllegalArgumentException("profile has no id");
        MovePolicy policy = MovePolicy.of(MovePolicy.Kind.parse(MiniJson.str(style, "policy", "engine")),
                MiniJson.num(style, "luckChance", 0), (int) MiniJson.num(style, "luckElo", 1800),
                MiniJson.num(style, "diceChance", 0.4), MiniJson.num(style, "randomPromotionChance", 0),
                MiniJson.num(style, "missChance", 0.15));
        return new BotProfile(id, MiniJson.str(r, "displayName", id),
                (int) MiniJson.num(r, "elo", 1200),
                (int) MiniJson.num(style, "rookBonusCp", 0),
                MiniJson.num(talk, "speakChance", 0.5),
                (int) MiniJson.num(talk, "quietPlies", 1),
                (int) MiniJson.num(talk, "idleMinSeconds", 30),
                (int) MiniJson.num(talk, "idleMaxSeconds", 75),
                abilities,
                MiniJson.num(lightning, "chance", 0),
                events,
                MiniJson.str(MiniJson.obj(ab, "stalemateWrath"), "kickMessage", "{player} stalemated {bot}"),
                MiniJson.str(r, "blurb", ""),
                MiniJson.bool(r, "calculates", policy.canPrepare()),
                policy,
                (int) MiniJson.num(style, "pawnCaptureBonusCp", 0),
                ThinkPause.parse(MiniJson.obj(r, "pause")),
                MiniJson.num(MiniJson.obj(ab, "creativeMode"), "chance", 0.15),
                (int) MiniJson.num(MiniJson.obj(ab, "creativeMode"), "minMoves", 6),
                MiniJson.num(MiniJson.obj(ab, "manhuntEscape"), "chance", 0.6),
                MiniJson.num(MiniJson.obj(ab, "teleport"), "chance", 0.15),
                (int) MiniJson.num(MiniJson.obj(ab, "teleport"), "minMoves", 8),
                MiniJson.num(MiniJson.obj(ab, "explosion"), "chance", 0.2),
                (int) MiniJson.num(MiniJson.obj(ab, "explosion"), "minMoves", 6),
                MiniJson.num(MiniJson.obj(ab, "clutch"), "chance", com.yourname.chess.engine.bot.Clutch.DEFAULT_CHANCE),
                (int) MiniJson.num(style, "rangedBonusCp", 0),
                MiniJson.num(MiniJson.obj(ab, "sniper"), "chance", 0.5),
                MiniJson.num(MiniJson.obj(ab, "illegalMoves"), "kingChance", com.yourname.chess.engine.bot.IllegalPlay.DEFAULT_KING_CHANCE),
                MiniJson.num(MiniJson.obj(ab, "illegalMoves"), "bestChance", com.yourname.chess.engine.bot.IllegalPlay.DEFAULT_BEST_CHANCE),
                MiniJson.num(MiniJson.obj(ab, "trading"), "chance", com.yourname.chess.engine.bot.Trade.DEFAULT_CHANCE),
                (int) MiniJson.num(MiniJson.obj(ab, "trading"), "minMoves", com.yourname.chess.engine.bot.Trade.DEFAULT_MIN_MOVES));
    }
}
