package com.yourname.chess.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * An immutable chess position: board, side to move, castling rights, en-passant square and clocks.
 * {@link #play(Move)} returns a new position. No Minecraft types are used anywhere in this package.
 */
public final class Position {
    public static final String START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

    public static final int WK = 1, WQ = 2, BK = 4, BQ = 8;

    private static final int[][] KNIGHT = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
    private static final int[][] KING = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};
    private static final int[][] DIAG = {{1, 1}, {-1, 1}, {-1, -1}, {1, -1}};
    private static final int[][] ORTHO = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
    private static final PieceType[] PROMOTIONS = {PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT};

    private final Piece[] board;
    private final Color turn;
    private final int castling;
    private final int ep;
    private final int halfmove;
    private final int fullmove;

    private List<Move> legalCache;

    private Position(Piece[] board, Color turn, int castling, int ep, int halfmove, int fullmove) {
        this.board = board;
        this.turn = turn;
        this.castling = castling;
        this.ep = ep;
        this.halfmove = halfmove;
        this.fullmove = fullmove;
    }

    /** A position from a board array (copied) and the usual fields. Used by the variant rules, which build their own results. */
    public static Position of(Piece[] board, Color turn, int castling, int ep, int halfmove, int fullmove) {
        return new Position(board.clone(), turn, castling, ep, halfmove, fullmove);
    }

    public static Position start() {
        return fromFen(START_FEN);
    }

    public static Position fromFen(String fen) {
        String[] parts = fen.trim().split("\\s+");
        if (parts.length < 4) throw new IllegalArgumentException("Bad FEN: " + fen);
        Piece[] board = new Piece[64];
        String[] ranks = parts[0].split("/");
        if (ranks.length != 8) throw new IllegalArgumentException("Bad FEN board: " + fen);
        for (int i = 0; i < 8; i++) {
            int rank = 7 - i;
            int file = 0;
            for (char c : ranks[i].toCharArray()) {
                if (Character.isDigit(c)) {
                    file += c - '0';
                } else {
                    if (file > 7) throw new IllegalArgumentException("Bad FEN rank: " + ranks[i]);
                    board[Squares.of(file++, rank)] = Piece.fromFenChar(c);
                }
            }
            if (file != 8) throw new IllegalArgumentException("Bad FEN rank: " + ranks[i]);
        }
        Color turn = parts[1].equals("w") ? Color.WHITE : Color.BLACK;
        int castling = 0;
        for (char c : parts[2].toCharArray()) {
            switch (c) {
                case 'K' -> castling |= WK;
                case 'Q' -> castling |= WQ;
                case 'k' -> castling |= BK;
                case 'q' -> castling |= BQ;
                default -> { }
            }
        }
        int ep = parts[3].equals("-") ? -1 : Squares.parse(parts[3]);
        int half = parts.length > 4 ? Integer.parseInt(parts[4]) : 0;
        int full = parts.length > 5 ? Integer.parseInt(parts[5]) : 1;
        return new Position(board, turn, castling, ep, half, full);
    }

    public String toFen() {
        return boardFen() + " " + (turn == Color.WHITE ? "w" : "b") + " " + castlingString() + " "
                + (ep < 0 ? "-" : Squares.name(ep)) + " " + halfmove + " " + fullmove;
    }

    private String boardFen() {
        StringBuilder sb = new StringBuilder();
        for (int rank = 7; rank >= 0; rank--) {
            int empty = 0;
            for (int file = 0; file < 8; file++) {
                Piece p = board[Squares.of(file, rank)];
                if (p == null) {
                    empty++;
                } else {
                    if (empty > 0) {
                        sb.append(empty);
                        empty = 0;
                    }
                    sb.append(p.fenChar());
                }
            }
            if (empty > 0) sb.append(empty);
            if (rank > 0) sb.append('/');
        }
        return sb.toString();
    }

    private String castlingString() {
        if (castling == 0) return "-";
        StringBuilder sb = new StringBuilder();
        if ((castling & WK) != 0) sb.append('K');
        if ((castling & WQ) != 0) sb.append('Q');
        if ((castling & BK) != 0) sb.append('k');
        if ((castling & BQ) != 0) sb.append('q');
        return sb.toString();
    }

    // ---------------------------------------------------------------- accessors

    public Piece pieceAt(int sq) {
        return board[sq];
    }

    public Color turn() {
        return turn;
    }

    public int halfmoveClock() {
        return halfmove;
    }

    public int fullmoveNumber() {
        return fullmove;
    }

    public int enPassantSquare() {
        return ep;
    }

    public int castlingRights() {
        return castling;
    }

    // ---------------------------------------------------------------- attacks and check

    public boolean isAttacked(int sq, Color by) {
        int f = Squares.file(sq), r = Squares.rank(sq);

        int pr = by == Color.WHITE ? r - 1 : r + 1;
        for (int df = -1; df <= 1; df += 2) {
            int pf = f + df;
            if (Squares.onBoard(pf, pr)) {
                Piece p = board[Squares.of(pf, pr)];
                if (p != null && p.color() == by && p.type() == PieceType.PAWN) return true;
            }
        }
        for (int[] d : KNIGHT) {
            int nf = f + d[0], nr = r + d[1];
            if (Squares.onBoard(nf, nr)) {
                Piece p = board[Squares.of(nf, nr)];
                if (p != null && p.color() == by && p.type() == PieceType.KNIGHT) return true;
            }
        }
        for (int[] d : KING) {
            int nf = f + d[0], nr = r + d[1];
            if (Squares.onBoard(nf, nr)) {
                Piece p = board[Squares.of(nf, nr)];
                if (p != null && p.color() == by && p.type() == PieceType.KING) return true;
            }
        }
        if (slideHits(f, r, DIAG, by, PieceType.BISHOP)) return true;
        return slideHits(f, r, ORTHO, by, PieceType.ROOK);
    }

    private boolean slideHits(int f, int r, int[][] dirs, Color by, PieceType slider) {
        for (int[] d : dirs) {
            int nf = f + d[0], nr = r + d[1];
            while (Squares.onBoard(nf, nr)) {
                Piece p = board[Squares.of(nf, nr)];
                if (p != null) {
                    if (p.color() == by && (p.type() == slider || p.type() == PieceType.QUEEN)) return true;
                    break;
                }
                nf += d[0];
                nr += d[1];
            }
        }
        return false;
    }

    public int kingSquare(Color color) {
        for (int sq = 0; sq < 64; sq++) {
            Piece p = board[sq];
            if (p != null && p.color() == color && p.type() == PieceType.KING) return sq;
        }
        return -1;
    }

    public boolean inCheck(Color color) {
        int k = kingSquare(color);
        return k >= 0 && isAttacked(k, color.opposite());
    }

    public boolean inCheck() {
        return inCheck(turn);
    }

    // ---------------------------------------------------------------- move generation

    /** All strictly legal moves for the side to move. */
    public List<Move> legalMoves() {
        if (legalCache == null) {
            List<Move> legal = new ArrayList<>(40);
            for (Move m : pseudoLegal()) {
                if (!play(m).inCheck(turn)) legal.add(m);
            }
            legalCache = Collections.unmodifiableList(legal);
        }
        return legalCache;
    }

    public List<Move> legalMovesFrom(int from) {
        List<Move> out = new ArrayList<>();
        for (Move m : legalMoves()) {
            if (m.from() == from) out.add(m);
        }
        return out;
    }

    /** Every pseudo-legal move for the side to move (king safety not checked). Used by the variant rules. */
    public List<Move> pseudoLegalMoves() {
        return pseudoLegal();
    }

    private List<Move> pseudoLegal() {
        List<Move> out = new ArrayList<>(48);
        for (int sq = 0; sq < 64; sq++) {
            Piece p = board[sq];
            if (p == null || p.color() != turn) continue;
            switch (p.type()) {
                case PAWN -> genPawn(sq, out);
                case KNIGHT -> genSteps(sq, KNIGHT, out);
                case KING -> {
                    genSteps(sq, KING, out);
                    genCastling(sq, out);
                }
                case BISHOP -> genSlides(sq, DIAG, out);
                case ROOK -> genSlides(sq, ORTHO, out);
                case QUEEN -> {
                    genSlides(sq, DIAG, out);
                    genSlides(sq, ORTHO, out);
                }
            }
        }
        return out;
    }

    private void genPawn(int sq, List<Move> out) {
        int f = Squares.file(sq), r = Squares.rank(sq);
        int dir = turn == Color.WHITE ? 1 : -1;
        int startRank = turn == Color.WHITE ? 1 : 6;
        int promoRank = turn == Color.WHITE ? 7 : 0;
        int nr = r + dir;
        if (!Squares.onBoard(f, nr)) return;

        if (board[Squares.of(f, nr)] == null) {
            addPawnMove(sq, Squares.of(f, nr), nr == promoRank, out);
            if (r == startRank && board[Squares.of(f, r + 2 * dir)] == null) {
                out.add(new Move(sq, Squares.of(f, r + 2 * dir), null));
            }
        }
        for (int df = -1; df <= 1; df += 2) {
            int nf = f + df;
            if (!Squares.onBoard(nf, nr)) continue;
            int to = Squares.of(nf, nr);
            Piece target = board[to];
            if ((target != null && target.color() != turn) || to == ep) {
                addPawnMove(sq, to, nr == promoRank, out);
            }
        }
    }

    private void addPawnMove(int from, int to, boolean promotes, List<Move> out) {
        if (promotes) {
            for (PieceType t : PROMOTIONS) out.add(new Move(from, to, t));
        } else {
            out.add(new Move(from, to, null));
        }
    }

    private void genSteps(int sq, int[][] deltas, List<Move> out) {
        int f = Squares.file(sq), r = Squares.rank(sq);
        for (int[] d : deltas) {
            int nf = f + d[0], nr = r + d[1];
            if (!Squares.onBoard(nf, nr)) continue;
            int to = Squares.of(nf, nr);
            Piece t = board[to];
            if (t == null || t.color() != turn) out.add(new Move(sq, to, null));
        }
    }

    private void genSlides(int sq, int[][] dirs, List<Move> out) {
        int f = Squares.file(sq), r = Squares.rank(sq);
        for (int[] d : dirs) {
            int nf = f + d[0], nr = r + d[1];
            while (Squares.onBoard(nf, nr)) {
                int to = Squares.of(nf, nr);
                Piece t = board[to];
                if (t == null) {
                    out.add(new Move(sq, to, null));
                } else {
                    if (t.color() != turn) out.add(new Move(sq, to, null));
                    break;
                }
                nf += d[0];
                nr += d[1];
            }
        }
    }

    private void genCastling(int sq, List<Move> out) {
        int home = turn == Color.WHITE ? 4 : 60;
        if (sq != home) return;
        Color enemy = turn.opposite();
        int kingSide = turn == Color.WHITE ? WK : BK;
        int queenSide = turn == Color.WHITE ? WQ : BQ;
        if ((castling & (kingSide | queenSide)) == 0) return;
        if (isAttacked(home, enemy)) return;

        Piece rook = new Piece(turn, PieceType.ROOK);
        if ((castling & kingSide) != 0
                && rook.equals(board[home + 3])
                && board[home + 1] == null && board[home + 2] == null
                && !isAttacked(home + 1, enemy) && !isAttacked(home + 2, enemy)) {
            out.add(new Move(home, home + 2, null));
        }
        if ((castling & queenSide) != 0
                && rook.equals(board[home - 4])
                && board[home - 1] == null && board[home - 2] == null && board[home - 3] == null
                && !isAttacked(home - 1, enemy) && !isAttacked(home - 2, enemy)) {
            out.add(new Move(home, home - 2, null));
        }
    }

    // ---------------------------------------------------------------- applying moves

    /** The piece removed by this move (including en passant), or null. */
    public Piece capturedPiece(Move m) {
        Piece mover = board[m.from()];
        if (mover != null && mover.type() == PieceType.PAWN && m.to() == ep
                && Squares.file(m.from()) != Squares.file(m.to())) {
            return board[Squares.of(Squares.file(m.to()), Squares.rank(m.from()))];
        }
        return board[m.to()];
    }

    public boolean isEnPassant(Move m) {
        Piece mover = board[m.from()];
        return mover != null && mover.type() == PieceType.PAWN && m.to() == ep
                && Squares.file(m.from()) != Squares.file(m.to());
    }

    public boolean isCastling(Move m) {
        Piece mover = board[m.from()];
        return mover != null && mover.type() == PieceType.KING
                && Math.abs(Squares.file(m.to()) - Squares.file(m.from())) == 2;
    }

    /**
     * Whether the side to move may place a new piece of this type on {@code sq} (Notch's Creative Mode). Only pawns,
     * only on an empty square on the mover's own half (ranks 2-4 for White, 5-7 for Black), and the drop must keep
     * everything else sane: the mover's king is not in check afterwards, the drop does not give check, and the
     * opponent still has a legal move. So a drop can block a check on itself but can never win or draw the game.
     */
    public boolean canDrop(PieceType type, int sq) {
        if (type != PieceType.PAWN || sq < 0 || sq > 63 || board[sq] != null) return false;
        int rank = Squares.rank(sq);
        if (turn == Color.WHITE ? (rank < 1 || rank > 3) : (rank < 4 || rank > 6)) return false;
        if (kingSquare(turn) < 0) return false;
        Position after = play(Move.drop(type, sq));
        return !after.inCheck(turn) && !after.inCheck(turn.opposite()) && !after.legalMoves().isEmpty();
    }

    /**
     * First half of Dream's Manhunt Escape: the position after the side to move makes the king move {@code first} and the
     * turn is handed straight back to it (so it may move again), or null if that is not allowed. Allowed only when
     * {@code first} is a legal king move, the opponent is not in check afterwards (no check, so no discovered
     * "double move" attack), the opponent still has a legal move, and the game is not drawn by the move.
     */
    public Position kingEscapeBase(Move first) {
        if (first.from() < 0 || first.promotion() != null) return null;
        Piece k = board[first.from()];
        if (k == null || k.type() != PieceType.KING || k.color() != turn || !legalMoves().contains(first)) return null;
        Position after = play(first);
        if (after.inCheck() || after.legalMoves().isEmpty() || after.insufficientMaterial() || after.halfmove >= 100) return null;
        return after.play(Move.PASS);
    }

    /** Whether {@code second} is a legal king move in the position {@link #kingEscapeBase} returned. */
    public boolean isKingMove(Move m) {
        Piece p = m.from() < 0 ? null : board[m.from()];
        return p != null && p.type() == PieceType.KING && p.color() == turn && legalMoves().contains(m);
    }

    /**
     * Whether the side to move may teleport its piece from {@code from} to {@code to} (Enderman). Rules: the piece is the
     * mover's own and is not the king; {@code to} is empty; a pawn may not land on the first or last rank; afterwards the
     * mover's king is not in check (so a teleport can block a check or take a piece away from a pin only if that is
     * safe), the teleport does not give check, the opponent still has a legal move, and the position is not a dead draw
     * by material. So a teleport can never win or draw the game by itself.
     */
    public boolean canTeleport(int from, int to) {
        if (from < 0 || from > 63 || to < 0 || to > 63 || from == to) return false;
        Piece p = board[from];
        if (p == null || p.color() != turn || p.type() == PieceType.KING || board[to] != null) return false;
        if (p.type() == PieceType.PAWN && (Squares.rank(to) == 0 || Squares.rank(to) == 7)) return false;
        if (kingSquare(turn) < 0) return false;
        Position after = play(Move.teleport(from, to));
        return !after.inCheck(turn) && !after.inCheck(turn.opposite()) && !after.legalMoves().isEmpty()
                && !after.insufficientMaterial();
    }

    /**
     * Whether the side to move may explode the enemy piece on {@code sq} (Creeper): it removes that piece. Rules: the square holds an
     * enemy piece that is not the king and touches (also diagonally) one of the mover's own pieces; afterwards the mover's king is not
     * in check, the removal does not give check (not even a discovered one), the opponent still has a legal move and the position is
     * not a dead draw by material. So an explosion can never win or draw the game by itself and never bypasses king safety.
     */
    public boolean canExplode(int sq) {
        if (sq < 0 || sq > 63) return false;
        Piece t = board[sq];
        if (t == null || t.color() == turn || t.type() == PieceType.KING || kingSquare(turn) < 0) return false;
        boolean touches = false;
        int f = Squares.file(sq), r = Squares.rank(sq);
        for (int[] d : KING) {
            int nf = f + d[0], nr = r + d[1];
            if (!Squares.onBoard(nf, nr)) continue;
            Piece n = board[Squares.of(nf, nr)];
            if (n != null && n.color() == turn) touches = true;
        }
        if (!touches) return false;
        Position after = play(Move.explosion(sq));
        return !after.inCheck(turn) && !after.inCheck(turn.opposite()) && !after.legalMoves().isEmpty()
                && !after.insufficientMaterial();
    }

    /**
     * Whether the side to move (the Villager) may make this <b>trade</b>: one piece of the opponent (the one the player gives, never
     * a king) and up to two pieces of his own (never a king, not the same square twice) leave the board together. Afterwards neither
     * king is in check (so a trade can take away a checker but never exposes his king and never gives check), the opponent still has
     * a legal move and the position is not a dead draw by material. So a trade can never win or draw the game by itself and never
     * bypasses king safety. Castling rights of the squares involved go, en passant goes.
     */
    public boolean canTrade(Move m) {
        if (m == null || !m.isTrade() || kingSquare(turn) < 0 || kingSquare(turn.opposite()) < 0) return false;
        int give = m.from();
        if (give < 0 || give > 63) return false;
        Piece g = board[give];
        if (g == null || g.color() == turn || g.type() == PieceType.KING) return false;
        java.util.List<Integer> own = m.tradeOwn();
        if (own.size() == 2 && own.get(0).equals(own.get(1))) return false;
        if (m.extra() >= 0 && m.to() == m.from()) return false; // a second piece needs a first one
        for (int sq : own) {
            if (sq < 0 || sq > 63) return false;
            Piece o = board[sq];
            if (o == null || o.color() != turn || o.type() == PieceType.KING) return false;
        }
        Position after = play(m);
        return !after.inCheck(turn) && !after.inCheck(turn.opposite()) && !after.legalMoves().isEmpty()
                && !after.insufficientMaterial();
    }

    /** Every square where {@link #canExplode} is true. */
    public List<Integer> explosionSquares() {
        List<Integer> out = new ArrayList<>();
        for (int sq = 0; sq < 64; sq++) if (canExplode(sq)) out.add(sq);
        return out;
    }

    /**
     * Whether the side to move may play the <b>illegal move</b> {@code from -> to} (Marloww). The piece is the mover's own and is
     * not the king (the king always moves normally); the target is an empty square or any piece except a king (so it may take one
     * of its own pieces, but never captures either king); a pawn may not land on the first or last rank; and the move really is
     * illegal in chess (no legal move goes from {@code from} to {@code to}). Afterwards the mover's own king is not in check, the
     * opponent is not left without a move unless it is checkmate (so an illegal move can never stalemate), and the position is not
     * a dead draw by material. A check, and so a checkmate, may be earned with an illegal move: only the king itself can never be
     * taken.
     */
    public boolean canPlayIllegal(int from, int to) {
        return canPlayIllegal(from, to, legalPairs());
    }

    /** The {@code from * 64 + to} code of every legal move, so many illegal candidates can be tested against one list. */
    public java.util.Set<Integer> legalPairs() {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (Move m : legalMoves()) out.add(m.from() * 64 + m.to());
        return out;
    }

    /** Same as {@link #canPlayIllegal(int, int)} with the legal moves ({@link #legalPairs}) worked out once by the caller. */
    public boolean canPlayIllegal(int from, int to, java.util.Set<Integer> legalPairs) {
        if (from < 0 || from > 63 || to < 0 || to > 63 || from == to) return false;
        Piece p = board[from];
        if (p == null || p.color() != turn || p.type() == PieceType.KING) return false;
        Piece target = board[to];
        if (target != null && target.type() == PieceType.KING) return false;
        if (p.type() == PieceType.PAWN && (Squares.rank(to) == 0 || Squares.rank(to) == 7)) return false;
        if (kingSquare(turn) < 0 || kingSquare(turn.opposite()) < 0) return false;
        if (legalPairs.contains(from * 64 + to)) return false; // that would be a legal move, not an illegal one
        Position after = play(Move.illegal(from, to));
        if (after.inCheck(turn)) return false;
        if (after.legalMoves().isEmpty() && !after.inCheck(turn.opposite())) return false; // never a stalemate
        return !after.insufficientMaterial();
    }

    /**
     * Whether the side to move may summon a piece of this type on {@code sq} (ChatGPT): onto an empty square or onto an enemy
     * piece (the summoned piece takes it). Never a king; a pawn never lands on the first or last rank. Afterwards the mover's
     * king is not in check, the summon gives no check, the opponent still has a legal move and the position is not a dead draw
     * by material. So a summon can block or remove a checking piece, but never wins or draws the game by itself.
     */
    public boolean canSummon(PieceType type, int sq) {
        if (type == null || type == PieceType.KING || sq < 0 || sq > 63) return false;
        Piece target = board[sq];
        if (target != null && (target.color() == turn || target.type() == PieceType.KING)) return false;
        if (type == PieceType.PAWN && (Squares.rank(sq) == 0 || Squares.rank(sq) == 7)) return false;
        if (kingSquare(turn) < 0) return false;
        Position after = play(Move.summon(type, sq));
        return !after.inCheck(turn) && !after.inCheck(turn.opposite()) && !after.legalMoves().isEmpty()
                && !after.insufficientMaterial();
    }

    /** Every legal teleport for the side to move (see {@link #canTeleport}). */
    public List<Move> teleportMoves() {
        List<Move> out = new ArrayList<>();
        for (int from = 0; from < 64; from++) {
            Piece p = board[from];
            if (p == null || p.color() != turn || p.type() == PieceType.KING) continue;
            for (int to = 0; to < 64; to++) if (board[to] == null && canTeleport(from, to)) out.add(Move.teleport(from, to));
        }
        return out;
    }

    /** Every square where {@link #canDrop} is true for a pawn. */
    public List<Integer> pawnDropSquares() {
        List<Integer> out = new ArrayList<>();
        for (int sq = 0; sq < 64; sq++) if (canDrop(PieceType.PAWN, sq)) out.add(sq);
        return out;
    }

    /** Applies a move that is assumed to be (pseudo-)legal. Use {@link #legalMoves()} to validate first. */
    public Position play(Move m) {
        if (m.isPass()) {
            return new Position(board.clone(), turn.opposite(), castling, -1, halfmove + 1,
                    turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        if (m.isSummon()) {
            Piece[] sb = board.clone();
            sb[m.to()] = new Piece(turn, m.promotion());
            return new Position(sb, turn.opposite(), castling & clearMask(m.to()), -1, 0,
                    turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        if (m.isDrop()) {
            Piece[] db = board.clone();
            db[m.to()] = new Piece(turn, m.promotion());
            return new Position(db, turn.opposite(), castling, -1, 0, turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        if (m.isTrade()) {
            Piece[] tb = board.clone();
            int tc = castling & clearMask(m.from());
            tb[m.from()] = null;
            for (int own : m.tradeOwn()) {
                tb[own] = null;
                tc &= clearMask(own);
            }
            return new Position(tb, turn.opposite(), tc, -1, 0, turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        if (m.isExplosion()) {
            Piece[] eb = board.clone();
            eb[m.to()] = null;
            return new Position(eb, turn.opposite(), castling & clearMask(m.to()), -1, 0,
                    turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        if (m.isIllegal()) {
            Piece[] ib = board.clone();
            ib[m.to()] = ib[m.from()];
            ib[m.from()] = null;
            int ic = castling & clearMask(m.from()) & clearMask(m.to());
            return new Position(ib, turn.opposite(), ic, -1, 0, turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        if (m.isTeleport()) {
            Piece[] tb = board.clone();
            tb[m.to()] = tb[m.from()];
            tb[m.from()] = null;
            int tc = castling & clearMask(m.from()) & clearMask(m.to());
            return new Position(tb, turn.opposite(), tc, -1, 0, turn == Color.BLACK ? fullmove + 1 : fullmove);
        }
        Piece[] nb = board.clone();
        Piece mover = nb[m.from()];
        boolean capture = capturedPiece(m) != null;

        if (isEnPassant(m)) {
            nb[Squares.of(Squares.file(m.to()), Squares.rank(m.from()))] = null;
        }
        if (isCastling(m)) {
            int rank8 = Squares.rank(m.from()) * 8;
            if (m.to() > m.from()) {
                nb[rank8 + 5] = nb[rank8 + 7];
                nb[rank8 + 7] = null;
            } else {
                nb[rank8 + 3] = nb[rank8];
                nb[rank8] = null;
            }
        }
        nb[m.from()] = null;
        nb[m.to()] = m.promotion() != null ? new Piece(mover.color(), m.promotion()) : mover;

        int newCastling = castling & clearMask(m.from()) & clearMask(m.to());
        int newEp = -1;
        if (mover.type() == PieceType.PAWN && Math.abs(m.to() - m.from()) == 16) {
            newEp = (m.from() + m.to()) / 2;
        }
        int newHalf = (mover.type() == PieceType.PAWN || capture) ? 0 : halfmove + 1;
        int newFull = turn == Color.BLACK ? fullmove + 1 : fullmove;
        return new Position(nb, turn.opposite(), newCastling, newEp, newHalf, newFull);
    }

    private static int clearMask(int sq) {
        return switch (sq) {
            case 4 -> ~(WK | WQ);
            case 0 -> ~WQ;
            case 7 -> ~WK;
            case 60 -> ~(BK | BQ);
            case 56 -> ~BQ;
            case 63 -> ~BK;
            default -> ~0;
        };
    }

    // ---------------------------------------------------------------- rules queries

    public boolean isCheckmate() {
        return inCheck() && legalMoves().isEmpty();
    }

    public boolean isStalemate() {
        return !inCheck() && legalMoves().isEmpty();
    }

    /** Dead position by material: K v K, K+minor v K, or only same-coloured bishops. */
    public boolean insufficientMaterial() {
        int knights = 0, darkBishops = 0, lightBishops = 0;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = board[sq];
            if (p == null || p.type() == PieceType.KING) continue;
            switch (p.type()) {
                case PAWN, ROOK, QUEEN -> {
                    return false;
                }
                case KNIGHT -> knights++;
                case BISHOP -> {
                    if (Squares.isDark(sq)) darkBishops++;
                    else lightBishops++;
                }
                default -> { }
            }
        }
        int minors = knights + darkBishops + lightBishops;
        if (minors <= 1) return true;
        return knights == 0 && (darkBishops == 0 || lightBishops == 0);
    }

    /**
     * True if {@code side} could never give checkmate, however the other side plays: it has no pawn, rook or
     * queen and no way to build a mate with minor pieces. Used to decide a loss on time: a side that flags
     * while the opponent cannot mate only draws. Deliberately careful: when in doubt it says false, so the
     * flagged side loses (as on chess servers).
     */
    public boolean cannotCheckmate(Color side) {
        int knights = 0, darkBishops = 0, lightBishops = 0;
        int otherNonKing = 0;
        boolean otherKnightOrPawn = false;
        for (int sq = 0; sq < 64; sq++) {
            Piece p = board[sq];
            if (p == null || p.type() == PieceType.KING) continue;
            if (p.color() != side) {
                otherNonKing++;
                if (p.type() == PieceType.KNIGHT || p.type() == PieceType.PAWN) otherKnightOrPawn = true;
                continue;
            }
            switch (p.type()) {
                case PAWN, ROOK, QUEEN -> {
                    return false;
                }
                case KNIGHT -> knights++;
                case BISHOP -> {
                    if (Squares.isDark(sq)) darkBishops++;
                    else lightBishops++;
                }
                default -> { }
            }
        }
        int minors = knights + darkBishops + lightBishops;
        if (minors == 0) return true;
        // One minor piece can only mate with help, and only if the other side has something besides its king.
        if (minors == 1) return otherNonKing == 0;
        // Bishops that all run on one colour can never mate unless the other side has a knight or pawn to block with.
        return knights == 0 && (darkBishops == 0 || lightBishops == 0) && !otherKnightOrPawn;
    }

    /**
     * Key for repetition detection: placement, side, castling rights, and the en-passant square
     * only when an en-passant capture is actually legal (FIDE definition of "same position").
     */
    public String repetitionKey() {
        String epPart = "-";
        if (ep >= 0) {
            for (Move m : legalMoves()) {
                if (isEnPassant(m)) {
                    epPart = Squares.name(ep);
                    break;
                }
            }
        }
        return boardFen() + " " + (turn == Color.WHITE ? "w" : "b") + " " + castlingString() + " " + epPart;
    }

    /** Move-count test helper (performance test of the move generator). */
    public long perft(int depth) {
        if (depth == 0) return 1;
        List<Move> moves = legalMoves();
        if (depth == 1) return moves.size();
        long n = 0;
        for (Move m : moves) n += play(m).perft(depth - 1);
        return n;
    }
}
