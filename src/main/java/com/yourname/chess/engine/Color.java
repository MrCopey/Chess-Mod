package com.yourname.chess.engine;

/** Side to move / piece colour. In multiplayer, a colour belongs to a team, never to one player. */
public enum Color {
    WHITE, BLACK;

    public Color opposite() {
        return this == WHITE ? BLACK : WHITE;
    }
}
