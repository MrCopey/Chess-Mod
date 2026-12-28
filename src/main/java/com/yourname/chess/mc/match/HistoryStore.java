package com.yourname.chess.mc.match;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.yourname.chess.match.GameRecord;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Permanent archive of finished games: one small JSON file per game in {@code <world>/chess/history/}.
 * Unlike the live match files, these are never deleted when a board is removed. Everything is kept in
 * memory as well (a game is a couple of kilobytes), so searching is instant.
 */
public final class HistoryStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path dir;
    private final List<GameRecord> records = new ArrayList<>();
    private int nextId = 1;

    public HistoryStore(Path worldRoot) {
        this.dir = worldRoot.resolve("chess").resolve("history");
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create " + dir, e);
        }
        load();
    }

    private void load() {
        try (var stream = Files.list(dir)) {
            for (Path p : (Iterable<Path>) stream::iterator) {
                String name = p.getFileName().toString();
                if (!name.endsWith(".json")) continue;
                try {
                    GameRecord r = GSON.fromJson(Files.readString(p), GameRecord.class);
                    if (r == null || r.id <= 0) continue;
                    if (r.white == null) r.white = new ArrayList<>();
                    if (r.black == null) r.black = new ArrayList<>();
                    if (r.moves == null) r.moves = new ArrayList<>();
                    records.add(r);
                    nextId = Math.max(nextId, r.id + 1);
                } catch (IOException | RuntimeException e) {
                    System.err.println("[chess] could not read history file " + name + ": " + e);
                }
            }
        } catch (IOException e) {
            System.err.println("[chess] could not list game history: " + e);
        }
    }

    /** Gives the record its id, saves it and remembers it. */
    public synchronized GameRecord add(GameRecord r) {
        r.id = nextId++;
        records.add(r);
        Path target = dir.resolve(r.id + ".json");
        try {
            Path tmp = dir.resolve(r.id + ".json.tmp");
            Files.writeString(tmp, GSON.toJson(r));
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            System.err.println("[chess] could not save game history #" + r.id + ": " + e);
        }
        return r;
    }

    public synchronized List<GameRecord> all() {
        return new ArrayList<>(records);
    }

    public synchronized Optional<GameRecord> get(int id) {
        for (GameRecord r : records) if (r.id == id) return Optional.of(r);
        return Optional.empty();
    }
}
