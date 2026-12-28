package com.yourname.chess;

import com.yourname.chess.bots.BotProfile;
import com.yourname.chess.bots.BotRoster;
import com.yourname.chess.bots.ThinkPause;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

/** Tests for bot pauses (Grandma, The Tryhard, The Intern, The AFK). Plain Java, run from the src root. */
public final class PauseTests {
    private static int passed, failed;

    static void run(String name, Runnable r) {
        try {
            r.run();
            passed++;
            System.out.println("  ok   " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  FAIL " + name + ": " + t);
            t.printStackTrace(System.out);
        }
    }

    static void yes(boolean c, String m) {
        if (!c) throw new AssertionError(m);
    }

    static BotProfile load(String id) {
        try {
            return BotProfile.parse(Files.readString(Path.of("src/main/resources/data/chess/bots/profiles/" + id + ".json")));
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static void main(String[] args) {
        ThinkPause ordinary = new ThinkPause(1, 8000, 20000, -1, -1, 0);
        ThinkPause afk = new ThinkPause(1, 10000, 30000, 2000, 6000, 0);

        run("no pause configured: always 0", () -> {
            Random r = new Random(1);
            for (int i = 0; i < 100; i++) yes(ThinkPause.NONE.decide(r, -1) == 0, "none");
            yes(ThinkPause.NONE.none(), "none()");
        });
        run("ordinary pause stays inside min..max without a clock", () -> {
            Random r = new Random(2);
            for (int i = 0; i < 500; i++) {
                long w = ordinary.decide(r, -1);
                yes(w >= 8000 && w <= 20000, "wait " + w);
            }
        });
        run("chance 0.3 pauses roughly 30% of moves", () -> {
            ThinkPause p = new ThinkPause(0.3, 3000, 8000, -1, -1, 0);
            Random r = new Random(3);
            int n = 0;
            for (int i = 0; i < 4000; i++) if (p.decide(r, -1) > 0) n++;
            yes(n > 1000 && n < 1400, "paused " + n + " of 4000");
        });
        run("ordinary pause never uses up the clock (leaves the safety margin)", () -> {
            Random r = new Random(4);
            for (long left : new long[]{0, 500, 1500, 3000, 10000, 60000}) {
                for (int i = 0; i < 200; i++) {
                    long w = ordinary.decide(r, left);
                    yes(w >= 0 && w <= Math.max(0, left - ThinkPause.SAFETY_MS), "left " + left + " wait " + w);
                }
            }
        });
        run("AFK without a clock waits a normal pause and never goes AFK for good", () -> {
            ThinkPause p = new ThinkPause(1, 10000, 30000, 2000, 6000, 1.0);
            Random r = new Random(5);
            for (int i = 0; i < 200; i++) {
                long w = p.decide(r, -1);
                yes(w >= 10000 && w <= 30000, "wait " + w);
            }
        });
        run("AFK with a clock comes back with 2..6 s left", () -> {
            Random r = new Random(6);
            for (int i = 0; i < 500; i++) {
                long w = afk.decide(r, 60000);
                long leftWhenBack = 60000 - w;
                yes(leftWhenBack >= 2000 && leftWhenBack <= 6000, "left when back " + leftWhenBack);
            }
            yes(afk.decide(r, 1000) == 0, "already short of time: moves now");
        });
        run("AFK missChance 1 with a clock: never moves; missChance 0: always moves", () -> {
            ThinkPause gone = new ThinkPause(1, 0, 0, 2000, 6000, 1.0);
            yes(gone.decide(new Random(7), 60000) == ThinkPause.NEVER, "never");
            Random r = new Random(8);
            for (int i = 0; i < 200; i++) yes(afk.decide(r, 60000) < ThinkPause.NEVER, "moves");
        });
        run("parse: values in seconds, afk keys, defaults and clamping", () -> {
            ThinkPause p = BotProfile.parse("{\"id\":\"x\",\"pause\":{\"chance\":2,\"minSeconds\":5,\"maxSeconds\":1,"
                    + "\"untilClockLeftMinSeconds\":2,\"untilClockLeftMaxSeconds\":6,\"missChance\":0.1}}").pause();
            yes(p.chance() == 1.0, "chance clamped");
            yes(p.minMs() == 5000 && p.maxMs() == 5000, "max raised to min");
            yes(p.afkStyle() && p.untilLeftMinMs() == 2000 && p.untilLeftMaxMs() == 6000, "afk");
            yes(p.missChance() == 0.1, "miss");
            yes(BotProfile.parse("{\"id\":\"y\"}").pause().none(), "no pause key = none");
        });
        run("profiles: grandma, tryhard, intern, afk", () -> {
            BotProfile g = load("grandma"), t = load("the_tryhard"), i = load("the_intern"), a = load("the_afk");
            yes(g.elo() == 600 && g.pawnCaptureBonusCp() > 0 && !g.pause().none(), "grandma");
            yes(t.elo() == 2800 && t.calculates() && !t.pause().none(), "tryhard");
            yes(!i.pause().none() && !i.pause().afkStyle(), "intern");
            yes(a.elo() == 0 && !a.calculates() && a.pause().afkStyle() && a.pause().missChance() > 0, "afk");
            yes(!load("zombie").pause().afkStyle() && load("zombie").pause().none(), "zombie has no pause");
        });
        run("roster loads all four bots with dialogue", () -> {
            BotRoster r = BotRoster.load(p -> {
                try {
                    return Files.readString(Path.of("src/main/resources/data/chess/bots/" + p));
                } catch (java.io.IOException e) {
                    return null;
                }
            });
            for (String id : new String[]{"grandma", "the_tryhard", "the_afk", "the_intern"}) yes(r.get(id).isPresent(), id);
        });

        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}
