package com.yourname.chess;

import com.yourname.chess.match.FlightZone;

/** Tests for the flight leash (pure geometry). */
public final class FlightZoneTests {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        // Board footprint x 1000..1083, z -500..-417, floor at y 280.
        int mx = 1000, mz = -500, n = 84, fy = 280;
        check("centre above the board", FlightZone.inside(mx, mz, n, fy, 1042, 290, -458));
        check("very high is fine", FlightZone.inside(mx, mz, n, fy, 1042, 5000, -458));
        check("on the floor is fine", FlightZone.inside(mx, mz, n, fy, 1042, 281, -458));
        check("4 blocks below is fine", FlightZone.inside(mx, mz, n, fy, 1042, 276, -458));
        check("6 blocks below is too far", !FlightZone.inside(mx, mz, n, fy, 1042, 274, -458));
        check("39 blocks west of the edge is fine", FlightZone.inside(mx, mz, n, fy, 961, 290, -458));
        check("41 blocks west of the edge is too far", !FlightZone.inside(mx, mz, n, fy, 959, 290, -458));
        check("41 blocks east of the far edge is too far", !FlightZone.inside(mx, mz, n, fy, 1000 + 84 + 41, 290, -458));
        check("north limit", FlightZone.inside(mx, mz, n, fy, 1042, 290, -539) && !FlightZone.inside(mx, mz, n, fy, 1042, 290, -541));
        check("south limit", FlightZone.inside(mx, mz, n, fy, 1042, 290, -417 + 39) && !FlightZone.inside(mx, mz, n, fy, 1042, 290, -417 + 41 + 1));
        check("corner outside both", !FlightZone.inside(mx, mz, n, fy, 900, 290, -600));
        check("custom limits", FlightZone.inside(mx, mz, n, fy, 1000 - 10, 280 - 2, -458, 10, 2)
                && !FlightZone.inside(mx, mz, n, fy, 1000 - 11, 280, -458, 10, 2));
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }
}
