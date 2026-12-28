package com.yourname.chess.bots;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** One bot's lines, by event. Picks randomly, and never the same line twice in a row for an event. */
public final class Dialogue {
    private final Map<String, List<String>> lines;
    private final Map<String, Integer> last = new HashMap<>();

    public Dialogue(Map<String, List<String>> lines) {
        this.lines = lines;
    }

    @SuppressWarnings("unchecked")
    public static Dialogue parse(String json) {
        Map<String, Object> root = MiniJson.object(json);
        Map<String, List<String>> out = new HashMap<>();
        for (Map.Entry<String, Object> e : MiniJson.obj(root, "lines").entrySet()) {
            if (e.getValue() instanceof List<?> l) {
                List<String> strs = new java.util.ArrayList<>();
                for (Object o : l) if (o instanceof String s) strs.add(s);
                out.put(e.getKey(), strs);
            }
        }
        return new Dialogue(out);
    }

    public boolean has(GameEvent event) {
        List<String> l = lines.get(event.key());
        return l != null && !l.isEmpty();
    }

    public int count(GameEvent event) {
        List<String> l = lines.get(event.key());
        return l == null ? 0 : l.size();
    }

    /** A random line for the event, or null if the bot has none. */
    public synchronized String pick(GameEvent event, Random random) {
        List<String> l = lines.get(event.key());
        if (l == null || l.isEmpty()) return null;
        int i = random.nextInt(l.size());
        Integer prev = last.get(event.key());
        if (l.size() > 1 && prev != null && prev == i) i = (i + 1 + random.nextInt(l.size() - 1)) % l.size();
        last.put(event.key(), i);
        return l.get(i);
    }
}
