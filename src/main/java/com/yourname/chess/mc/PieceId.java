package com.yourname.chess.mc;

import com.yourname.chess.engine.Color;
import com.yourname.chess.engine.PieceType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Identifies one of the 12 piece templates, e.g. white king. */
public record PieceId(Color color, PieceType type) {

    /** File and resource name without extension, e.g. {@code white_king}. */
    public String fileName() {
        return color.name().toLowerCase(Locale.ROOT) + "_" + type.name().toLowerCase(Locale.ROOT);
    }

    public static Optional<PieceId> parse(String colour, String piece) {
        Color c = null;
        PieceType t = null;
        for (Color v : Color.values()) {
            if (v.name().equalsIgnoreCase(colour)) c = v;
        }
        for (PieceType v : PieceType.values()) {
            if (v.name().equalsIgnoreCase(piece)) t = v;
        }
        return c == null || t == null ? Optional.empty() : Optional.of(new PieceId(c, t));
    }

    public static List<String> colourNames() {
        List<String> out = new ArrayList<>();
        for (Color c : Color.values()) out.add(c.name().toLowerCase(Locale.ROOT));
        return out;
    }

    public static List<String> pieceNames() {
        List<String> out = new ArrayList<>();
        for (PieceType t : PieceType.values()) out.add(t.name().toLowerCase(Locale.ROOT));
        return out;
    }

    public static List<PieceId> all() {
        List<PieceId> out = new ArrayList<>();
        for (Color c : Color.values()) {
            for (PieceType t : PieceType.values()) out.add(new PieceId(c, t));
        }
        return out;
    }
}
