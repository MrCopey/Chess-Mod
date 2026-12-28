package com.yourname.chess.bots;

/**
 * Ability ids a profile can list. Abilities are explicit, named things a bot does; none of them is allowed to
 * touch the chess game itself, except the named rule-bending ones (Creative Mode). Lightning and lasers only add
 * effects; the stalemate sequence acts after the game is over. An ability that does change play must be added here
 * by name, take the engine's own legality checks into account (see {@code Position.canDrop}), and say so in its profile.
 */
public final class Abilities {
    private Abilities() {}

    /** Visual-only lightning around the board. */
    public static final String LIGHTNING = "lightning";
    /** Visual-only laser beams (from above the board). */
    public static final String LASER = "laser";
    /** Once per game, place one extra pawn on his own half instead of moving (Notch; see {@code CreativeMode}). */
    public static final String CREATIVE_MODE = "creativeMode";
    /** Once per game, move the king twice in a row while in check (Dream; see {@code ManhuntEscape}). */
    public static final String MANHUNT_ESCAPE = "manhuntEscape";
    /** Dream: when close to being checkmated, a chance to search much harder for a defence (see {@code Clutch}). */
    public static final String CLUTCH = "clutch";
    /** Dream: while losing, a timer, faster moves and frantic commentary (see {@code Speedrun}). */
    public static final String SPEEDRUN = "speedrun";
    /** Once per game, teleport one of its pieces to an empty square instead of moving (Enderman; see {@code Teleport}). */
    public static final String TELEPORT = "teleport";
    /** Every turn, play an illegal move with a piece other than the king (Marloww; see {@code IllegalPlay}). */
    public static final String ILLEGAL_MOVES = "illegalMoves";
    /** Once per game, blow up an enemy piece next to one of its own instead of moving (Creeper; see {@code Explosion}). */
    public static final String EXPLOSION = "explosion";
    /** Visual only: a blast of particles and a sound on every capture the bot makes (Creeper). */
    public static final String CAPTURE_BOOM = "captureBoom";
    /** Visual only: a sonic boom (particle and sound) on every capture the bot makes (Warden). */
    public static final String SONIC_BOOM = "sonicBoom";
    /** Visual only: an arrow of particles and the skeleton shoot sound on every capture the bot makes (Skeleton). */
    public static final String ARROW_SHOT = "arrowShot";
    /** Visual only: a longer sniper shot, now and then, when the bot captures a queen (Skeleton). */
    public static final String SNIPER = "sniper";
    /** ChatGPT: summons replacement pieces (also onto enemy pieces, which it takes) when the opponent is winning (see {@code ChatGptCheat}). */
    public static final String SUMMONING = "summoning";
    /** ChatGPT: after a move near the enemy king that is not check, announces check anyway (see {@code ChatGptCheat}). */
    public static final String FALSE_CHECK = "falseCheck";
    /** ChatGPT: now and then calls the opponent's legal move illegal and makes them play another (see {@code ChatGptCheat}). */
    public static final String FALSE_ILLEGAL = "falseIllegal";
    /** ChatGPT: the more the opponent is winning, the more it cheats (the profile marker for the advantage bar). */
    public static final String ADVANTAGE_BAR = "advantageBar";
    /** Instead of a move, offer the player a trade (\"your rook for his bishop\"); only if they accept does it happen (Villager; see {@code Trade}). */
    public static final String TRADING = "trading";
    /** The hostile sequence after a stalemate. */
    public static final String STALEMATE_WRATH = "stalemateWrath";
}
