package com.yourname.chess.bots;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Every bot that has a profile, loaded from resources: {@code index.json} lists the bots, and a bot is playable
 * when {@code profiles/<id>.json} exists next to its {@code dialogue/<id>.json}. Adding a bot never needs code.
 */
public final class BotRoster {
    public record Entry(BotProfile profile, Dialogue dialogue) {}

    private final Map<String, Entry> byId = new LinkedHashMap<>();

    /** @param reader reads a resource path under {@code data/chess/bots/} as text, or returns null if missing */
    public static BotRoster load(Function<String, String> reader) {
        BotRoster r = new BotRoster();
        String index = reader.apply("index.json");
        if (index == null) return r;
        Object bots = MiniJson.object(index).get("bots");
        if (!(bots instanceof List<?> list)) return r;
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m) || !(m.get("id") instanceof String id)) continue;
            String profile = reader.apply("profiles/" + id + ".json");
            String dialogue = reader.apply("dialogue/" + id + ".json");
            if (profile == null || dialogue == null) continue;
            try {
                r.byId.put(id, new Entry(BotProfile.parse(profile), Dialogue.parse(dialogue)));
            } catch (RuntimeException e) {
                System.err.println("[chess] bot '" + id + "' skipped: " + e.getMessage());
            }
        }
        return r;
    }

    public Optional<Entry> get(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    /** Finds a bot by id or display name ("evil_levy", "Evil Levy", "levy"). */
    public Optional<Entry> find(String text) {
        String t = text.toLowerCase(Locale.ROOT).replace(' ', '_');
        Entry e = byId.get(t);
        if (e != null) return Optional.of(e);
        for (Entry x : byId.values()) {
            if (x.profile().name().toLowerCase(Locale.ROOT).replace(' ', '_').equals(t)) return Optional.of(x);
        }
        for (Entry x : byId.values()) {
            if (x.profile().id().contains(t)) return Optional.of(x);
        }
        return Optional.empty();
    }

    public List<String> ids() {
        return new ArrayList<>(byId.keySet());
    }
}
