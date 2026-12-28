package com.yourname.chess.bots;

import java.util.Locale;

/**
 * Everything a bot can comment on. Each constant maps to a category key in the dialogue files
 * ({@code data/chess/bots/dialogue/<bot>.json}). A line is only ever picked for an event that really happened.
 */
public enum GameEvent {
    INTRODUCTION,
    BRILLIANT_MOVE,
    GREAT_OR_GOOD_MOVE,
    BEST_OR_BOOK_MOVE,
    INACCURACY_MISTAKE_OR_BLUNDER,
    MISSED_WIN,
    CAPTURING_A_PAWN,
    CAPTURING_A_KNIGHT,
    CAPTURING_A_BISHOP,
    CAPTURING_A_ROOK,
    CAPTURING_A_QUEEN,
    LOSING_A_PIECE,
    SACRIFICING_A_PIECE,
    CHECK,
    ESCAPING_CHECK,
    CASTLING,
    PROMOTION,
    REPETITION,
    TIMEOUT,     // the bot's own clock ran out (it lost on time)
    TIMEOUT_WON, // the bot's opponent ran out of time (it won on time)
    WHEN_WINNING,
    WHEN_LOSING,
    COMEBACK,
    NEAR_CHECKMATE,
    CHECKMATE,   // the bot gave checkmate (it won)
    CHECKMATED,  // the bot was checkmated (it lost)
    UNPROMPTED_THINKING_DIALOGUE,
    // bot-specific categories (only bots whose dialogue has them use them)
    MOVING_OR_SACRIFICING_THE_ROOK,
    CAPTURING_HIS_OWN_PIECE,
    SUMMONING,
    SUMMONING_A_QUEEN,
    SUCCESSFUL_CLUTCH,
    CALLING_A_MOVE_ILLEGAL;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
