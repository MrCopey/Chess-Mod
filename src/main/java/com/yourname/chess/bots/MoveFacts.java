package com.yourname.chess.bots;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.Move;
import com.yourname.chess.engine.MoveRecord;
import com.yourname.chess.engine.Piece;
import com.yourname.chess.engine.PieceType;
import com.yourname.chess.engine.Position;
import com.yourname.chess.engine.bot.Analyzer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Everything the commentary needs to know about one move, worked out from the real game (never guessed).
 * Evaluation numbers are from the bot's point of view.
 */
public record MoveFacts(boolean byBot, int ply, PieceType piece, PieceType captured, PieceType promotion,
                        boolean check, boolean checkmate, boolean stalemate, boolean castling,
                        boolean botWasInCheck, boolean repeated, boolean rookMove,
                        int sacrifice, MoveClassifier.Quality quality,
                        boolean analysed, int botEvalBefore, int botEvalAfter, int botMateIn) {

    /**
     * @param startFen  the game's start position
     * @param uciMoves  every move so far, including the one just played (the last one)
     * @param rec       the history record of that last move
     * @param botColor  the side the bot plays
     * @param analysis  the engine's judgement of the move (null = not analysed)
     */
    public static MoveFacts build(String startFen, List<String> uciMoves, MoveRecord rec, Color botColor,
                                  Analyzer.Result analysis) {
        Position pos = Position.fromFen(startFen);
        Set<String> seen = new HashSet<>();
        seen.add(pos.repetitionKey());
        Position before = pos;
        for (int i = 0; i < uciMoves.size(); i++) {
            before = pos;
            pos = pos.play(Move.fromUci(uciMoves.get(i)));
            if (i < uciMoves.size() - 1) seen.add(pos.repetitionKey());
        }
        Position after = pos;
        Move move = rec.move();
        boolean byBot = rec.mover() == botColor;
        boolean repeated = seen.contains(after.repetitionKey());
        boolean mate = after.isCheckmate();
        boolean stale = after.isStalemate();
        MoveClassifier.Quality q = analysis == null ? MoveClassifier.Quality.NORMAL
                : MoveClassifier.classify(before, move, analysis, rec.ply());
        int sac = analysis == null ? MoveClassifier.sacrificeValue(before, move)
                : MoveClassifier.sacrificeValue(before, move);
        int sign = byBot ? 1 : -1; // analysis is from the mover's point of view
        int evalBefore = analysis == null ? 0 : sign * analysis.bestCp();
        int evalAfter = analysis == null ? 0 : sign * analysis.playedCp();
        int mateIn = analysis == null ? 0 : sign * analysis.mateIn();
        Piece cap = rec.captured();
        return new MoveFacts(byBot, rec.ply(), rec.piece(), cap == null ? null : cap.type(), move.promotion(),
                rec.check(), mate, stale, rec.castling(), before.inCheck(rec.mover()), repeated,
                rec.piece() == PieceType.ROOK, sac, q, analysis != null, evalBefore, evalAfter, mateIn);
    }
}
