package com.yourname.chess.engine;

/**
 * A move by square index. {@code promotion} is null unless a pawn promotes.
 * Castling is a king move of two files; en passant is a pawn move onto the en-passant square.
 * <p>
 * A <b>drop</b> is not a chess move: it places a new piece on an empty square (Notch's Creative Mode). It has
 * {@code from == DROP}, {@code to} = the square and {@code promotion} = the piece placed, and its UCI text is
 * {@code P@e3}. Drops are never in {@link Position#legalMoves()}; only {@link Game#drop} and
 * {@link Position#canDrop} create or accept them.
 * <p>
 * A <b>pass</b> ({@link #PASS}, UCI {@code 0000}) hands the turn to the other side without moving. It exists only so
 * that Dream's double king move can be stored as three ordinary history entries (king move, pass, king move) that
 * replay correctly. Only {@link Game#doubleKingMove} creates one.
 * <p>
 * A <b>teleport</b> (Enderman) moves one of the mover's pieces from a real square to any empty square, ignoring how that
 * piece moves. It has {@code teleport == true}, a real {@code from} and {@code to}, and its UCI text is {@code T:e2e6}. Like a
 * drop it is never in {@link Position#legalMoves()}; only {@link Game#teleport} and {@link Position#canTeleport} accept it.
 * <p>
 * An <b>explosion</b> (Creeper) removes one enemy piece from a square. It has {@code explode == true} and {@code from == to ==}
 * the square of the removed piece; its UCI text is {@code X:e5}. Only {@link Game#explode} and {@link Position#canExplode} accept it.
 * <p>
 * An <b>illegal move</b> (Marloww) moves one of the mover's pieces (not the king) from a real square to another square in a way
 * chess does not allow (jumping, the wrong direction, onto one of its own pieces). It has {@code illegal == true}, a real
 * {@code from} and {@code to}, and its UCI text is {@code I:e2e6}. It is never in {@link Position#legalMoves()}; only
 * {@link Game#illegalMove} and {@link Position#canPlayIllegal} accept it.
 * <p>
 * A <b>summon</b> (ChatGPT) conjures a piece out of nowhere onto an empty square or onto an enemy piece (which it takes). It is a
 * drop ({@code from == DROP}, {@code promotion} = the piece) with {@code summon == true}, and its UCI text is {@code S:Q@e5}. Only
 * {@link Game#summon} and {@link Position#canSummon} accept it.
 * <p>
 * A <b>trade</b> (Villager) removes one piece of the <i>opponent</i> of the mover (the piece the player gives) and, in exchange, up
 * to two pieces of the mover himself (none: "for absolutely nothing"), none of them a king. It has {@code trade == true},
 * {@code from} = the square of the opponent's piece, {@code to} = the mover's first piece (or {@code from} again when he gives
 * nothing) and {@code extra} = the mover's second piece (or -1). UCI text {@code R:d5}, {@code R:d5e7} or {@code R:d5e7f7}. Only
 * {@link Game#trade} and {@link Position#canTrade} accept it, and only after the player has said yes.
 */
public record Move(int from, int to, PieceType promotion, boolean teleport, boolean explode, boolean illegal, boolean summon,
                   boolean trade, int extra) {
    public static final int DROP = -1;
    public static final Move PASS = new Move(-2, -2, null);

    /** An ordinary move (no ability). */
    public Move(int from, int to, PieceType promotion) {
        this(from, to, promotion, false, false, false);
    }

    public Move(int from, int to, PieceType promotion, boolean teleport) {
        this(from, to, promotion, teleport, false, false);
    }

    public Move(int from, int to, PieceType promotion, boolean teleport, boolean explode) {
        this(from, to, promotion, teleport, explode, false, false);
    }

    public Move(int from, int to, PieceType promotion, boolean teleport, boolean explode, boolean illegal) {
        this(from, to, promotion, teleport, explode, illegal, false);
    }

    public Move(int from, int to, PieceType promotion, boolean teleport, boolean explode, boolean illegal, boolean summon) {
        this(from, to, promotion, teleport, explode, illegal, summon, false, -1);
    }

    /**
     * A trade: {@code give} is the square of the opponent's piece that goes, {@code own1} and {@code own2} the mover's own pieces
     * that go with it ({@code -1} for none; {@code own2} only together with {@code own1}).
     */
    public static Move trade(int give, int own1, int own2) {
        return new Move(give, own1 >= 0 ? own1 : give, null, false, false, false, false, true, own1 >= 0 ? own2 : -1);
    }

    public boolean isTrade() {
        return trade;
    }

    /** The mover's own squares given up in a trade (0, 1 or 2 squares). */
    public java.util.List<Integer> tradeOwn() {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        if (to != from) out.add(to);
        if (extra >= 0) out.add(extra);
        return out;
    }

    public static Move summon(PieceType piece, int square) {
        return new Move(DROP, square, piece, false, false, false, true);
    }

    public boolean isSummon() {
        return summon;
    }

    public static Move illegal(int from, int to) {
        return new Move(from, to, null, false, false, true);
    }

    public boolean isIllegal() {
        return illegal;
    }

    public static Move explosion(int square) {
        return new Move(square, square, null, false, true);
    }

    public boolean isExplosion() {
        return explode;
    }

    public static Move teleport(int from, int to) {
        return new Move(from, to, null, true);
    }

    public boolean isTeleport() {
        return teleport;
    }

    public static Move drop(PieceType piece, int square) {
        return new Move(DROP, square, piece);
    }

    public boolean isDrop() {
        return from == DROP;
    }

    public boolean isPass() {
        return from == -2;
    }

    public String toUci() {
        if (isPass()) return "0000";
        if (trade) return "R:" + Squares.name(from) + (to != from ? Squares.name(to) : "") + (extra >= 0 ? Squares.name(extra) : "");
        if (explode) return "X:" + Squares.name(to);
        if (teleport) return "T:" + Squares.name(from) + Squares.name(to);
        if (illegal) return "I:" + Squares.name(from) + Squares.name(to);
        if (summon) return "S:" + Character.toUpperCase(promotion.letter()) + "@" + Squares.name(to);
        if (isDrop()) return Character.toUpperCase(promotion.letter()) + "@" + Squares.name(to);
        return Squares.name(from) + Squares.name(to) + (promotion == null ? "" : String.valueOf(promotion.letter()));
    }

    public static Move fromUci(String uci) {
        if ("0000".equals(uci)) return PASS;
        if (uci != null && uci.startsWith("R:") && (uci.length() == 4 || uci.length() == 6 || uci.length() == 8)) {
            int give = Squares.parse(uci.substring(2, 4));
            int own1 = uci.length() >= 6 ? Squares.parse(uci.substring(4, 6)) : -1;
            int own2 = uci.length() == 8 ? Squares.parse(uci.substring(6, 8)) : -1;
            return trade(give, own1, own2);
        }
        if (uci != null && uci.length() == 4 && uci.startsWith("X:")) return explosion(Squares.parse(uci.substring(2, 4)));
        if (uci != null && uci.length() == 6 && uci.startsWith("S:") && uci.charAt(3) == '@') {
            return summon(PieceType.fromLetter(Character.toLowerCase(uci.charAt(2))), Squares.parse(uci.substring(4, 6)));
        }
        if (uci != null && uci.length() == 6 && uci.startsWith("I:")) {
            return illegal(Squares.parse(uci.substring(2, 4)), Squares.parse(uci.substring(4, 6)));
        }
        if (uci != null && uci.length() == 6 && uci.startsWith("T:")) {
            return teleport(Squares.parse(uci.substring(2, 4)), Squares.parse(uci.substring(4, 6)));
        }
        if (uci != null && uci.length() == 4 && uci.charAt(1) == '@') {
            return drop(PieceType.fromLetter(Character.toLowerCase(uci.charAt(0))), Squares.parse(uci.substring(2, 4)));
        }
        if (uci == null || (uci.length() != 4 && uci.length() != 5)) {
            throw new IllegalArgumentException("Bad move: " + uci);
        }
        PieceType promo = uci.length() == 5 ? PieceType.fromLetter(uci.charAt(4)) : null;
        return new Move(Squares.parse(uci.substring(0, 2)), Squares.parse(uci.substring(2, 4)), promo);
    }
}
