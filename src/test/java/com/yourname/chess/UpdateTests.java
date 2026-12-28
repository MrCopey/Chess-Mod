package com.yourname.chess;

import com.yourname.chess.match.Versions;

/** Version comparison used by the update checker. */
public final class UpdateTests {
    private static int passed, failed;

    private static void check(String latest, String current, boolean expected) {
        if (Versions.isNewer(latest, current) == expected) passed++;
        else {
            failed++;
            System.out.println("FAIL " + latest + " vs " + current + " expected " + expected);
        }
    }

    public static void main(String[] args) {
        check("v1.0.1", "1.0.0", true);
        check("v1.0.0", "1.0.0", false);
        check("v1.0.0", "0.9.0", true);
        check("v0.9.0", "1.0.0", false);
        check("1.10.0", "1.9.0", true);
        check("1.1", "1.0.9", true);
        check("1.0", "1.0.0", false);
        check("v1.0.0+build.2", "1.0.0", false);
        check("nightly", "1.0.0", false);
        check(null, "1.0.0", false);
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
