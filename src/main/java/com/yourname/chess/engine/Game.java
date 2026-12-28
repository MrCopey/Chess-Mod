package com.yourname.chess.engine;

import com.yourname.chess.engine.variant.Atomic;
import com.yourname.chess.engine.variant.Crazyhouse;
import com.yourname.chess.engine.variant.Giveaway;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One game of chess: the current position, history, and result. It knows nothing about players or
 * teams; it only knows whose colour is to move. The team layer sits on top of this class.
 */
public final class Game {

    public enum Status {
        ONGOING, CHECKMATE, STALEMATE, DRAW_FIFTY_MOVE, DRAW_THREEFOLD, DRAW_INSUFFICIENT_MATERIAL,
        DRAW_AGREED, RESIGNED, ABORTED,
        /**
         * Giveaway: the side that has no pieces left, or no legal move, WINS (the winner is that side).
         */
        NO_MOVES_WIN,
        /** Atomic: a capture blew up a king; the winner is the side whose king survived. */
        KING_EXPLODED,
        /** A side's clock ran out and the other side could still checkmate: the other side wins. */
        TIMEOUT,
        /** A side's clock ran out but the other side has no way to ever checkmate: a draw. */
        DRAW_TIMEOUT_INSUFFICIENT;

        public boolean isOver() {
            return this != ONGOING;
        }
    }

    private final String startFen;
    private Position position;
    private final List<MoveRecord> history = new ArrayList<>();
    private final Map<String, Integer> seen = new HashMap<>();
    private Status status = Status.ONGOING;
    private Color winner;
    private final GameMode mode;
    /** Legal moves of the current position in a variant (cached; null = not worked out yet). */
    private List<Move> variantLegal;
    /** Squares where an Atomic explosion removed a piece on the last move (empty otherwise), for the effects. */
    private List<Integer> lastBlast = List.of();
    /** Crazy House: both pockets and the promoted squares. Rebuilt by replaying the moves, so it is never saved. */
    private Crazyhouse.State crazy = Crazyhouse.State.EMPTY;

    public Game() {
        this(Position.START_FEN);
    }

    public Game(String fen) {
        this(fen, GameMode.STANDARD);
    }

    public Game(GameMode mode) {
        this(Position.START_FEN, mode);
    }

    public Game(String fen, GameMode mode) {
        this.mode = mode == null ? GameMode.STANDARD : mode;
        this.startFen = fen;
        this.position = Position.fromFen(fen);
        seen.merge(repetitionKey(), 1, Integer::sum);
        updateStatus();
    }

    /** Rebuilds a game from saved UCI moves (used when restoring a match after a restart). */
    public static Game replay(String startFen, List<String> uciMoves) {
        return replay(startFen, GameMode.STANDARD, uciMoves);
    }

    /** Same, for a game of the given mode (a saved game without a mode is STANDARD). */
    public static Game replay(String startFen, GameMode mode, List<String> uciMoves) {
        Game g = new Game(startFen, mode);
        for (String uci : uciMoves) {
            Move m = Move.fromUci(uci);
            if (m.isPass()) g.pass();
            else if (m.isDrop() && mode == GameMode.CRAZYHOUSE) g.crazyDrop(m.promotion(), m.to());
            else if (m.isTrade()) g.trade(m);
            else if (m.isSummon()) g.summon(m.promotion(), m.to());
            else if (m.isDrop()) g.drop(m.promotion(), m.to());
            else if (m.isExplosion()) g.explode(m.to());
            else if (m.isTeleport()) g.teleport(m.from(), m.to());
            else if (m.isIllegal()) g.illegalMove(m.from(), m.to());
            else g.play(m.from(), m.to(), m.promotion());
        }
        return g;
    }

    // ---------------------------------------------------------------- queries

    public Position position() {
        return position;
    }

    public GameMode mode() {
        return mode;
    }

    /**
     * A Crazy House game from a position with pieces already in the pockets (for tests and puzzles). The pockets are not part of the
     * start FEN, so a saved game made this way would not replay; real games always start with empty pockets.
     *
     * @param whitePocket letters of the pieces in White's pocket, for example "QNP"
     * @param blackPocket the same for Black
     */
    public static Game crazyhouse(String fen, String whitePocket, String blackPocket) {
        Game g = new Game(fen, GameMode.CRAZYHOUSE);
        for (char ch : whitePocket.toCharArray()) g.crazy = g.crazy.withPocket(Color.WHITE, PieceType.fromLetter(ch), 1);
        for (char ch : blackPocket.toCharArray()) g.crazy = g.crazy.withPocket(Color.BLACK, PieceType.fromLetter(ch), 1);
        g.variantLegal = null;
        g.seen.clear();
        g.seen.merge(g.repetitionKey(), 1, Integer::sum);
        g.status = Status.ONGOING;
        g.winner = null;
        g.updateStatus();
        return g;
    }

    /** How many pieces of this type the colour has in its pocket (always 0 outside Crazy House). */
    public int pocket(Color color, PieceType type) {
        return crazy.count(color, type);
    }

    /** The legal drops of the side to move (empty outside Crazy House or when the game is over). */
    public List<Move> legalDrops() {
        List<Move> out = new ArrayList<>();
        for (Move m : legalMoves()) if (m.isDrop()) out.add(m);
        return out;
    }

    public String startFen() {
        return startFen;
    }

    public Color turn() {
        return position.turn();
    }

    public Status status() {
        return status;
    }

    public boolean isOver() {
        return status.isOver();
    }

    /** Winning colour, or null for draws, ongoing and aborted games. */
    public Color winner() {
        return winner;
    }

    /**
     * True if the king of the side to move should be shown as attacked (also after mate). Giveaway has no check; in Atomic
     * touching kings are never in check.
     */
    public boolean showsCheck() {
        return switch (mode) {
            case GIVEAWAY -> false;
            case ATOMIC -> Atomic.inCheck(position, position.turn());
            default -> position.inCheck();
        };
    }

    /** Whether the side to move is in check (see {@link #showsCheck}); false once the game is over. */
    public boolean inCheck() {
        return !isOver() && showsCheck();
    }

    /** The squares an Atomic explosion emptied on the last move (the capture square and the blast), or an empty list. */
    public List<Integer> lastBlast() {
        return lastBlast;
    }

    public List<MoveRecord> history() {
        return Collections.unmodifiableList(history);
    }

    public List<String> historyUci() {
        List<String> out = new ArrayList<>(history.size());
        for (MoveRecord r : history) out.add(r.move().toUci());
        return out;
    }

    public Optional<MoveRecord> lastMove() {
        return history.isEmpty() ? Optional.empty() : Optional.of(history.get(history.size() - 1));
    }

    /** Pieces captured so far by the given colour (i.e. pieces of the opposite colour). */
    public List<Piece> capturedBy(Color capturer) {
        List<Piece> out = new ArrayList<>();
        for (MoveRecord r : history) {
            if (r.captured() != null && r.mover() == capturer) out.add(r.captured());
        }
        return out;
    }

    public List<Move> legalMoves() {
        return isOver() ? List.of() : modeLegalMoves();
    }

    /** Legal moves of the position by this game's rules, whether or not the game is over. */
    private List<Move> modeLegalMoves() {
        if (mode == GameMode.STANDARD) return position.legalMoves();
        if (variantLegal == null) {
            variantLegal = Collections.unmodifiableList(switch (mode) {
                case ATOMIC -> Atomic.legalMoves(position);
                case CRAZYHOUSE -> Crazyhouse.legalMoves(position, crazy);
                default -> Giveaway.legalMoves(position);
            });
        }
        return variantLegal;
    }

    private String repetitionKey() {
        return switch (mode) {
            case GIVEAWAY -> Giveaway.repetitionKey(position);
            case ATOMIC -> Atomic.repetitionKey(position);
            case CRAZYHOUSE -> Crazyhouse.repetitionKey(position, crazy);
            default -> position.repetitionKey();
        };
    }

    public List<Move> legalMovesFrom(int from) {
        List<Move> out = new ArrayList<>();
        for (Move m : legalMoves()) {
            if (m.from() == from) out.add(m);
        }
        return out;
    }

    public Optional<Move> findLegal(int from, int to, PieceType promotion) {
        for (Move m : legalMoves()) {
            if (m.from() == from && m.to() == to && m.promotion() == promotion) return Optional.of(m);
        }
        return Optional.empty();
    }

    /** True if moving from-&gt;to needs a promotion piece to be chosen. */
    public boolean needsPromotion(int from, int to) {
        for (Move m : legalMoves()) {
            if (m.from() == from && m.to() == to && m.promotion() != null) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- playing

    /** Plays a move. Throws {@link IllegalMoveException} if the game is over or the move is not legal. */
    public MoveRecord play(int from, int to, PieceType promotion) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (from < 0 || from > 63) throw new IllegalMoveException("That is not a chess move.");
        Move move = findLegal(from, to, promotion).orElseThrow(() -> new IllegalMoveException(
                needsPromotion(from, to) && promotion == null
                        ? "Choose a piece to promote to."
                        : "Illegal move: " + Squares.name(from) + Squares.name(to)));

        Piece moving = position.pieceAt(move.from());
        Piece captured = position.capturedPiece(move);
        boolean castling = position.isCastling(move);
        boolean enPassant = position.isEnPassant(move);
        String san = switch (mode) {
            case STANDARD -> San.of(position, move);
            case CRAZYHOUSE -> San.of(position, move, ordinaryMoves(), crazySuffix(move));
            case GIVEAWAY -> San.of(position, move, modeLegalMoves(), false);
            case ATOMIC -> San.of(position, move, modeLegalMoves(), atomicSuffix(move));
        };
        Color mover = position.turn();

        lastBlast = mode == GameMode.ATOMIC ? Atomic.blast(position, move) : List.of();
        if (mode == GameMode.CRAZYHOUSE) crazy = Crazyhouse.afterMove(position, crazy, move);
        position = mode == GameMode.ATOMIC ? Atomic.play(position, move) : position.play(move);
        variantLegal = null;
        seen.merge(repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, san, moving.type(), captured,
                castling, enPassant, showsCheck());
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * Places a new piece for the side to move (an ability, not a chess move; see {@link Position#canDrop}). It uses
     * up the turn like a move and is saved in the history as {@code P@e3}. Whether the ability may be used (once
     * per game, only by Notch) is the caller's rule: see {@code CreativeMode}.
     */
    public MoveRecord drop(PieceType piece, int square) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (!position.canDrop(piece, square)) {
            throw new IllegalMoveException("Cannot place a piece on " + Squares.name(square) + ".");
        }
        Color mover = position.turn();
        Move move = Move.drop(piece, square);
        position = position.play(move);
        seen.clear(); // a new piece can never be undone, so no earlier position can come back
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move,
                Character.toUpperCase(piece.letter()) + "@" + Squares.name(square), piece, null, false, false, false);
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * ChatGPT's summon: conjures a piece of this type on {@code square} (empty, or an enemy piece it takes) instead of a chess move (see
     * {@link Position#canSummon}). Uses up the turn, is saved as {@code S:Q@e5}, counts as a capture when it took a piece, and wipes the
     * repetition memory. How often it may happen is the caller's rule: see {@code ChatGptCheat}.
     */
    public MoveRecord summon(PieceType piece, int square) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (!position.canSummon(piece, square)) {
            throw new IllegalMoveException("Cannot summon a piece on " + Squares.name(square) + ".");
        }
        Color mover = position.turn();
        Piece victim = position.pieceAt(square);
        Move move = Move.summon(piece, square);
        position = position.play(move);
        seen.clear();
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, move.toUci(), piece, victim, false, false, false);
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * Creeper's explosion: removes the enemy piece on {@code square} instead of a chess move (see {@link Position#canExplode}). Uses up
     * the turn, is saved as {@code X:e5}, counts as a capture in the history, and wipes the repetition memory. Whether the ability may be
     * used (once per game, only Creeper) is the caller's rule: see {@code Explosion}.
     */
    public MoveRecord explode(int square) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (!position.canExplode(square)) {
            throw new IllegalMoveException("Cannot explode " + Squares.name(square) + ".");
        }
        Color mover = position.turn();
        Piece victim = position.pieceAt(square);
        Move move = Move.explosion(square);
        position = position.play(move);
        seen.clear();
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, move.toUci(), victim.type(), victim, false, false, false);
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * Villager's trade, after the player accepted it: the player's piece on {@code move.from()} and up to two of the mover's own
     * pieces leave the board (see {@link Position#canTrade}). Uses up the turn, is saved as {@code R:d5e7}, counts as a capture of
     * the player's piece in the history, and wipes the repetition memory (the position can never recur). Whether a bot may offer
     * it (only the Villager, and only the player decides) is the caller's rule: see {@code Trade}.
     */
    public MoveRecord trade(Move move) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (!position.canTrade(move)) {
            throw new IllegalMoveException("Cannot make the trade " + (move == null ? "null" : move.toUci()) + ".");
        }
        Color mover = position.turn();
        Piece given = position.pieceAt(move.from());
        position = position.play(move);
        seen.clear();
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, move.toUci(), given.type(), given, false, false, false);
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * Enderman's teleport: moves one of the mover's pieces to any empty square instead of making a chess move (see
     * {@link Position#canTeleport}). Uses up the turn, is saved in the history as {@code T:e2e6}, and wipes the repetition
     * memory like a drop (the position can never recur). Whether the ability may be used (once per game, only Enderman)
     * is the caller's rule: see {@code Teleport}.
     */
    public MoveRecord teleport(int from, int to) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (!position.canTeleport(from, to)) {
            throw new IllegalMoveException("Cannot teleport " + Squares.name(from) + " to " + Squares.name(to) + ".");
        }
        Color mover = position.turn();
        Piece moving = position.pieceAt(from);
        Move move = Move.teleport(from, to);
        position = position.play(move);
        seen.clear();
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, move.toUci(), moving.type(), null, false, false, false);
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * Marloww's illegal move: moves one of the mover's pieces (not the king) to a square it could not legally reach, possibly
     * taking one of the mover's own pieces (see {@link Position#canPlayIllegal}). Uses up the turn, is saved as {@code I:e2e6},
     * counts as a capture when the square was occupied, and wipes the repetition memory (the position can never recur). The
     * move may give check and so checkmate; it can never take a king and never stalemate. Whether a bot may use it (only Marloww)
     * is the caller's rule: see {@code IllegalPlay}.
     */
    public MoveRecord illegalMove(int from, int to) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (!position.canPlayIllegal(from, to)) {
            throw new IllegalMoveException("Cannot play the illegal move " + Squares.name(from) + Squares.name(to) + ".");
        }
        Color mover = position.turn();
        Piece moving = position.pieceAt(from);
        Piece taken = position.pieceAt(to);
        Move move = Move.illegal(from, to);
        position = position.play(move);
        seen.clear();
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, move.toUci(), moving.type(), taken, false, false,
                position.inCheck());
        history.add(rec);
        updateStatus();
        return rec;
    }

    /**
     * Dream's Manhunt Escape: the side to move makes the king move {@code first}, then moves its king again ({@code second}).
     * Stored as three history entries: the king move, a pass for the opponent ({@code 0000}, shown as "--") and the second
     * king move, so replay, saving and the move list work unchanged. Both king moves must be legal one after the other
     * (never through or into check); the first must not give check and must leave the opponent a legal move (see
     * {@link Position#kingEscapeBase}). Whether the ability may be used (once per game) is the caller's rule: see
     * {@code ManhuntEscape}. Returns the records that were made (three, or fewer if the game ended in between).
     */
    public List<MoveRecord> doubleKingMove(Move first, Move second) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        Position base = position.kingEscapeBase(first);
        if (base == null || !base.isKingMove(second)) {
            throw new IllegalMoveException("Not a legal double king move: " + first.toUci() + " " + second.toUci());
        }
        List<MoveRecord> made = new ArrayList<>(3);
        made.add(play(first.from(), first.to(), first.promotion()));
        if (isOver()) return made;
        made.add(pass());
        made.add(play(second.from(), second.to(), second.promotion()));
        return made;
    }

    /** Hands the turn back without a move; only valid right after a king move (see {@link #doubleKingMove}). */
    MoveRecord pass() {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        MoveRecord last = history.isEmpty() ? null : history.get(history.size() - 1);
        if (last == null || last.piece() != PieceType.KING || last.mover() == position.turn()) {
            throw new IllegalMoveException("A pass is only possible right after a king move.");
        }
        Color mover = position.turn();
        position = position.play(Move.PASS);
        seen.merge(position.repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, Move.PASS, "--", PieceType.KING, null, false, false, false);
        history.add(rec);
        updateStatus();
        return rec;
    }

    /** Crazy House: places a pocket piece instead of making a move (the side to move; uses the whole turn). Saved as {@code P@e3}. */
    public MoveRecord crazyDrop(PieceType piece, int square) {
        if (isOver()) throw new IllegalMoveException("The game is already over.");
        if (mode != GameMode.CRAZYHOUSE) throw new IllegalMoveException("Pieces can only be dropped in Crazy House.");
        Move move = Move.drop(piece, square);
        if (square < 0 || square > 63 || piece == null || !modeLegalMoves().contains(move)) {
            throw new IllegalMoveException("You cannot drop "
                    + (piece == null ? "that" : "a " + piece.name().toLowerCase(java.util.Locale.ROOT)) + " there.");
        }
        Color mover = position.turn();
        String base = Character.toUpperCase(piece.letter()) + "@" + Squares.name(square);
        Position after = position.play(move);
        crazy = Crazyhouse.afterDrop(crazy, mover, piece);
        String suffix = "";
        if (after.inCheck()) suffix = Crazyhouse.legalMoves(after, crazy).isEmpty() ? "#" : "+";
        position = after;
        variantLegal = null;
        lastBlast = List.of();
        seen.merge(repetitionKey(), 1, Integer::sum);
        MoveRecord rec = new MoveRecord(history.size() + 1, mover, move, base + suffix, piece, null, false, false, position.inCheck());
        history.add(rec);
        updateStatus();
        return rec;
    }

    /** The ordinary (non-drop) legal moves, for notation: a drop has no origin square. */
    private List<Move> ordinaryMoves() {
        List<Move> out = new ArrayList<>();
        for (Move m : modeLegalMoves()) if (!m.isDrop()) out.add(m);
        return out;
    }

    /** Crazy House: the SAN ending of an ordinary move; mate only if no move and no drop saves the king. */
    private String crazySuffix(Move move) {
        Position after = position.play(move);
        if (!after.inCheck()) return "";
        return Crazyhouse.legalMoves(after, Crazyhouse.afterMove(position, crazy, move)).isEmpty() ? "#" : "+";
    }

    /** "#" when the move blows up the enemy king or mates, "+" for check, otherwise "" (Atomic's version of the SAN ending). */
    private String atomicSuffix(Move move) {
        Position after = Atomic.play(position, move);
        Color next = after.turn();
        if (after.kingSquare(next) < 0) return "#";
        if (!Atomic.inCheck(after, next)) return "";
        return Atomic.legalMoves(after).isEmpty() ? "#" : "+";
    }

    private void updateStatus() {
        if (mode == GameMode.CRAZYHOUSE) {
            if (modeLegalMoves().isEmpty()) { // no move and no drop
                if (position.inCheck()) {
                    status = Status.CHECKMATE;
                    winner = position.turn().opposite();
                } else {
                    status = Status.STALEMATE;
                }
            } else if (position.halfmoveClock() >= 100) {
                status = Status.DRAW_FIFTY_MOVE;
            } else if (seen.getOrDefault(repetitionKey(), 0) >= 3) {
                status = Status.DRAW_THREEFOLD;
            }
            return;
        }
        if (mode == GameMode.ATOMIC) {
            if (position.kingSquare(position.turn()) < 0) {
                status = Status.KING_EXPLODED;
                winner = position.turn().opposite();
            } else if (modeLegalMoves().isEmpty()) {
                if (Atomic.inCheck(position, position.turn())) {
                    status = Status.CHECKMATE;
                    winner = position.turn().opposite();
                } else {
                    status = Status.STALEMATE;
                }
            } else if (Atomic.bareKings(position)) {
                status = Status.DRAW_INSUFFICIENT_MATERIAL;
            } else if (position.halfmoveClock() >= 100) {
                status = Status.DRAW_FIFTY_MOVE;
            } else if (seen.getOrDefault(repetitionKey(), 0) >= 3) {
                status = Status.DRAW_THREEFOLD;
            }
            return;
        }
        if (mode == GameMode.GIVEAWAY) {
            if (Giveaway.sideToMoveWins(position)) {
                status = Status.NO_MOVES_WIN;
                winner = position.turn();
            } else if (position.halfmoveClock() >= 100) {
                status = Status.DRAW_FIFTY_MOVE;
            } else if (seen.getOrDefault(repetitionKey(), 0) >= 3) {
                status = Status.DRAW_THREEFOLD;
            }
            return;
        }
        if (position.legalMoves().isEmpty()) {
            if (position.inCheck()) {
                status = Status.CHECKMATE;
                winner = position.turn().opposite();
            } else {
                status = Status.STALEMATE;
            }
        } else if (position.insufficientMaterial()) {
            status = Status.DRAW_INSUFFICIENT_MATERIAL;
        } else if (position.halfmoveClock() >= 100) {
            status = Status.DRAW_FIFTY_MOVE;
        } else if (seen.getOrDefault(position.repetitionKey(), 0) >= 3) {
            status = Status.DRAW_THREEFOLD;
        }
    }

    // ---------------------------------------------------------------- ending by other means

    public void resign(Color loser) {
        requireOngoing();
        status = Status.RESIGNED;
        winner = loser.opposite();
    }

    public void agreeDraw() {
        requireOngoing();
        status = Status.DRAW_AGREED;
    }

    /**
     * Re-applies a result that cannot be derived from the moves alone (resignation, agreed draw, abort).
     * Used when loading a saved match. Results that follow from the moves are already set by replaying.
     */
    public void restoreResult(Status saved, Color savedWinner) {
        if (saved == null || saved == Status.ONGOING || status != Status.ONGOING) return;
        status = saved;
        winner = savedWinner;
    }

    /**
     * The given side ran out of time. The other side wins, unless it could never checkmate with the pieces it has
     * (see {@link Position#cannotCheckmate}); then the game is a draw.
     */
    public void timeout(Color loser) {
        requireOngoing();
        // Giveaway and Atomic: the side that ran out of time always loses (Atomic: unless only the two kings are left).
        boolean dead = switch (mode) {
            case ATOMIC -> Atomic.bareKings(position);
            case GIVEAWAY, CRAZYHOUSE -> false; // pockets can always turn the game round: the flagged side loses
            default -> position.cannotCheckmate(loser.opposite());
        };
        if (dead) {
            status = Status.DRAW_TIMEOUT_INSUFFICIENT;
        } else {
            status = Status.TIMEOUT;
            winner = loser.opposite();
        }
    }

    public void abort() {
        requireOngoing();
        status = Status.ABORTED;
    }

    private void requireOngoing() {
        if (isOver()) throw new IllegalStateException("The game is already over.");
    }
}
