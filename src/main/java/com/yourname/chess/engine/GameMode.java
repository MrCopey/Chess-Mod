package com.yourname.chess.engine;

/**
 * The rule set of a game. {@link #STANDARD} is ordinary chess and the only one bots may play. The other three are
 * human-versus-human variants; their rules live in {@code engine/variant/*}, which {@link Game} calls only when the
 * mode is not STANDARD. Saved by {@link #id()}; a missing or unknown id means STANDARD, so old saves still load.
 */
public enum GameMode {
    STANDARD("standard", "Standard", "Ordinary chess."),
    CRAZYHOUSE("crazyhouse", "Crazy House", "Pieces you take become yours to drop."),
    GIVEAWAY("giveaway", "Giveaway", "Capturing is forced. Lose all your pieces to win."),
    ATOMIC("atomic", "Atomic", "Captures explode. Blow up the enemy king.");

    private final String id;
    private final String displayName;
    private final String rules;

    GameMode(String id, String displayName, String rules) {
        this.id = id;
        this.displayName = displayName;
        this.rules = rules;
    }

    /** The text saved in match files and the history. */
    public String id() {
        return id;
    }

    /** The name shown in menus and chat, as the user spelled it ("Crazy House"). */
    public String displayName() {
        return displayName;
    }

    /** One line of rules for menu text. */
    public String rules() {
        return rules;
    }

    /** Bots only play standard chess (enforced in {@code MatchManager}, not only in the menus). */
    public boolean allowsBots() {
        return this == STANDARD;
    }

    /** The mode with this id; null, blank or unknown gives STANDARD. */
    public static GameMode fromId(String id) {
        if (id != null) {
            for (GameMode m : values()) {
                if (m.id.equalsIgnoreCase(id.trim())) return m;
            }
        }
        return STANDARD;
    }

    /** The modes a player can choose in the menus (every mode that is built so far). */
    public static GameMode[] selectable() {
        return new GameMode[] {STANDARD, GIVEAWAY, ATOMIC, CRAZYHOUSE};
    }

    /** The next selectable mode after this one, for a cycle button. */
    public GameMode nextSelectable() {
        GameMode[] all = selectable();
        for (int i = 0; i < all.length; i++) {
            if (all[i] == this) return all[(i + 1) % all.length];
        }
        return all[0];
    }
}
