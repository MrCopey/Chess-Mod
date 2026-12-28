package com.yourname.chess.match;

/** Thrown when a player acts out of turn or the match is not in a state that allows the action. */
public class TurnException extends RuntimeException {
    public TurnException(String message) {
        super(message);
    }
}
