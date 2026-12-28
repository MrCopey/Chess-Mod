package com.yourname.chess.bots;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.PieceType;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Chooses what a bot says about a move. It only offers events that really happened in {@link MoveFacts}, so a
 * "brilliant move" line can only appear when the classifier called the move brilliant, a capture line only
 * names the piece actually captured, and so on. How often the bot actually speaks is the profile's business.
 */
public final class Commentator {
    private Commentator() {}

    public record Spoken(GameEvent event, String line) {}

    private record Candidate(GameEvent event, double factor, boolean always) {}

    public static final int WINNING_CP = 400;
    public static final int LOSING_CP = -400;

    /** The events that could be spoken for this move, best first. Exposed for tests. */
    public static List<Candidate> candidates(MoveFacts f, BotMemory mem) {
        List<Candidate> out = new ArrayList<>();
        if (f.byBot()) {
            if (f.checkmate()) {
                out.add(new Candidate(GameEvent.CHECKMATE, 1, true));
                return out;
            }
            if (f.stalemate()) return out; // the profile's own stalemate behaviour handles this
            if (f.promotion() != null) out.add(new Candidate(GameEvent.PROMOTION, 1, f.promotion() == PieceType.QUEEN));
            if (f.analysed() && f.botMateIn() >= 1 && f.botMateIn() <= 3 && mem.movesSeen - mem.lastNearMateAt > 6) {
                out.add(new Candidate(GameEvent.NEAR_CHECKMATE, 1, true));
            }
            if (f.captured() == PieceType.QUEEN) out.add(new Candidate(GameEvent.CAPTURING_A_QUEEN, 1, true));
            if (f.captured() == PieceType.ROOK) out.add(new Candidate(GameEvent.CAPTURING_A_ROOK, 1, true));
            if (comeback(f, mem)) out.add(new Candidate(GameEvent.COMEBACK, 1, true));
            if (f.sacrifice() >= 2 && f.analysed() && f.quality() != MoveClassifier.Quality.BLUNDER
                    && f.quality() != MoveClassifier.Quality.MISTAKE) {
                out.add(new Candidate(GameEvent.SACRIFICING_A_PIECE, 1.2, false));
            }
            if (f.captured() == PieceType.KNIGHT) out.add(new Candidate(GameEvent.CAPTURING_A_KNIGHT, 1, false));
            if (f.captured() == PieceType.BISHOP) out.add(new Candidate(GameEvent.CAPTURING_A_BISHOP, 1, false));
            if (f.captured() == PieceType.PAWN) out.add(new Candidate(GameEvent.CAPTURING_A_PAWN, 0.6, false));
            if (f.check()) out.add(new Candidate(GameEvent.CHECK, 1, false));
            if (f.rookMove()) out.add(new Candidate(GameEvent.MOVING_OR_SACRIFICING_THE_ROOK, 0.5, false));
            if (f.castling()) out.add(new Candidate(GameEvent.CASTLING, 0.8, false));
            if (f.botWasInCheck()) out.add(new Candidate(GameEvent.ESCAPING_CHECK, 1, false));
            if (f.repeated()) out.add(new Candidate(GameEvent.REPETITION, 1, false));
            addState(out, f, mem);
            if (f.analysed() && f.ply() <= MoveClassifier.BOOK_PLIES
                    && (f.quality() == MoveClassifier.Quality.BOOK || f.quality() == MoveClassifier.Quality.BEST)) {
                out.add(new Candidate(GameEvent.BEST_OR_BOOK_MOVE, 0.6, false));
            }
        } else {
            if (f.checkmate()) { // the bot lost
                out.add(new Candidate(GameEvent.CHECKMATED, 1, true));
                return out;
            }
            if (f.stalemate()) return out;
            if (f.analysed()) {
                switch (f.quality()) {
                    case BRILLIANT -> out.add(new Candidate(GameEvent.BRILLIANT_MOVE, 1, true));
                    case MISSED_WIN -> out.add(new Candidate(GameEvent.MISSED_WIN, 1, true));
                    default -> { }
                }
            }
            if (f.captured() != null && f.captured() != PieceType.PAWN) {
                out.add(new Candidate(GameEvent.LOSING_A_PIECE, 1.2, f.captured() == PieceType.QUEEN));
            }
            if (f.analysed()) {
                switch (f.quality()) {
                    case BLUNDER, MISTAKE -> out.add(new Candidate(GameEvent.INACCURACY_MISTAKE_OR_BLUNDER, 1.4, false));
                    case INACCURACY -> out.add(new Candidate(GameEvent.INACCURACY_MISTAKE_OR_BLUNDER, 0.6, false));
                    case GREAT -> out.add(new Candidate(GameEvent.GREAT_OR_GOOD_MOVE, 1, false));
                    case GOOD -> out.add(new Candidate(GameEvent.GREAT_OR_GOOD_MOVE, 0.35, false));
                    case BOOK, BEST -> out.add(new Candidate(GameEvent.BEST_OR_BOOK_MOVE, 0.4, false));
                    default -> { }
                }
            }
            if (f.repeated()) out.add(new Candidate(GameEvent.REPETITION, 1, false));
            if (comeback(f, mem)) out.add(new Candidate(GameEvent.COMEBACK, 1, true));
            addState(out, f, mem);
        }
        return out;
    }

    private static boolean comeback(MoveFacts f, BotMemory mem) {
        return f.analysed() && !mem.comebackFired && mem.worstEval <= -300 && f.botEvalAfter() >= -50;
    }

    private static void addState(List<Candidate> out, MoveFacts f, BotMemory mem) {
        if (!f.analysed()) return;
        if (f.botEvalAfter() >= WINNING_CP && mem.movesSeen - mem.lastWinningAt > 10) {
            out.add(new Candidate(GameEvent.WHEN_WINNING, 0.8, false));
        }
        if (f.botEvalAfter() <= LOSING_CP && mem.movesSeen - mem.lastLosingAt > 10) {
            out.add(new Candidate(GameEvent.WHEN_LOSING, 0.8, false));
        }
    }

    /**
     * What a bot says about <b>its own illegal move</b> (Marloww), if it captured something: his own piece
     * ({@code capturing_his_own_piece}, always) or an enemy piece (queen and rook always, the others by the profile's
     * {@code speakChance} and quiet rule). Illegal moves are not analysed, so this works from the move record alone and only
     * offers the event that really happened. Empty for a move that took nothing, for another side's move, or while muted.
     */
    public static Optional<Spoken> reactIllegal(BotProfile profile, Dialogue dialogue, BotMemory mem, MoveRecord rec,
                                                Color botColor, Random random) {
        return reactIllegal(profile, dialogue, mem, rec, botColor, false, random);
    }

    /** As above; {@code mates} says this illegal move checkmated, which the winner announces with a {@code checkmate} line. */
    public static Optional<Spoken> reactIllegal(BotProfile profile, Dialogue dialogue, BotMemory mem, MoveRecord rec,
                                                Color botColor, boolean mates, Random random) {
        if (mates && !mem.muted && rec.mover() == botColor && rec.move().isIllegal()) {
            String line = dialogue.pick(GameEvent.CHECKMATE, random);
            if (line == null) return Optional.empty();
            mem.lastSpokeAt = mem.movesSeen;
            return Optional.of(new Spoken(GameEvent.CHECKMATE, line));
        }
        if (mem.muted || rec.mover() != botColor || !rec.move().isIllegal() || rec.captured() == null) return Optional.empty();
        boolean own = rec.captured().color() == botColor;
        GameEvent event = own ? GameEvent.CAPTURING_HIS_OWN_PIECE : switch (rec.captured().type()) {
            case PAWN -> GameEvent.CAPTURING_A_PAWN;
            case KNIGHT -> GameEvent.CAPTURING_A_KNIGHT;
            case BISHOP -> GameEvent.CAPTURING_A_BISHOP;
            case ROOK -> GameEvent.CAPTURING_A_ROOK;
            case QUEEN -> GameEvent.CAPTURING_A_QUEEN;
            default -> null;
        };
        if (event == null || !dialogue.has(event)) return Optional.empty();
        boolean always = own || rec.captured().type() == PieceType.QUEEN || rec.captured().type() == PieceType.ROOK;
        if (!always) {
            if (mem.movesSeen - mem.lastSpokeAt < profile.quietPlies()) return Optional.empty();
            if (random.nextDouble() >= profile.speakChance()) return Optional.empty();
        }
        String line = dialogue.pick(event, random);
        if (line == null) return Optional.empty();
        mem.lastSpokeAt = mem.movesSeen;
        return Optional.of(new Spoken(event, line));
    }

    /**
     * Updates the bot's memory for this move and returns what it says, if anything. Call once per move, in order.
     */
    public static Optional<Spoken> react(BotProfile profile, Dialogue dialogue, BotMemory mem, MoveFacts f, Random random) {
        mem.movesSeen++;
        List<Candidate> list = candidates(f, mem);
        Optional<Spoken> result = Optional.empty();
        if (!mem.muted) {
            boolean frantic = mem.speedrun; // Dream's speedrun: talks about every move, more often
            boolean quiet = !frantic && mem.movesSeen - mem.lastSpokeAt < profile.quietPlies();
            for (Candidate c : list) {
                if (!dialogue.has(c.event())) continue;
                if (!c.always()) {
                    if (quiet) continue;
                    if (random.nextDouble() >= Math.min(1.0, profile.speakChance() * c.factor() * (frantic ? 1.8 : 1.0))) continue;
                }
                String line = dialogue.pick(c.event(), random);
                if (line == null) continue;
                result = Optional.of(new Spoken(c.event(), line));
                break;
            }
        }
        // Memory bookkeeping (even when nothing was said).
        if (f.analysed()) mem.worstEval = Math.min(mem.worstEval, f.botEvalAfter());
        if (result.isPresent()) {
            mem.lastSpokeAt = mem.movesSeen;
            switch (result.get().event()) {
                case COMEBACK -> mem.comebackFired = true;
                case WHEN_WINNING -> mem.lastWinningAt = mem.movesSeen;
                case WHEN_LOSING -> mem.lastLosingAt = mem.movesSeen;
                case NEAR_CHECKMATE -> mem.lastNearMateAt = mem.movesSeen;
                default -> { }
            }
        }
        return result;
    }
}
