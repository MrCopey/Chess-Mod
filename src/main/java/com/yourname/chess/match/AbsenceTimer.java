package com.yourname.chess.match;

import java.util.UUID;

/**
 * Decides what to do when the player whose turn it is has gone offline. Pure logic, no Minecraft types.
 *
 * <p>Rules:
 * <ul>
 *   <li>The match waits (is paused) while the player to move is an offline human.</li>
 *   <li>The grace countdown only runs while at least one other human of the match is online to be kept
 *       waiting. If everybody is offline (for example a server restart) the match waits indefinitely and
 *       nobody is penalised.</li>
 *   <li>When the countdown reaches zero the status says {@code expired}; the caller then removes the player
 *       (their team's rotation skips them, and a team left empty forfeits).</li>
 *   <li>If the player comes back, or the turn passes to someone else, the countdown starts again from scratch.</li>
 * </ul>
 */
public final class AbsenceTimer {
    /** Result of one update. {@code waitingFor} is null when nobody needs waiting for. */
    public record Status(UUID waitingFor, boolean expired, long ticksLeft) {
        public boolean paused() {
            return waitingFor != null;
        }

        /** True while the countdown is actually running. */
        public boolean counting() {
            return waitingFor != null && ticksLeft >= 0;
        }
    }

    private static final Status NOBODY = new Status(null, false, -1);

    private final long graceTicks;
    private UUID waitingFor;
    private long since = -1;

    public AbsenceTimer(long graceTicks) {
        this.graceTicks = graceTicks;
    }

    /**
     * @param now                 current tick (any steadily increasing clock)
     * @param offlineTurnPlayer   the offline human whose turn it is, or null if the player to move is online,
     *                            a bot, or there is no turn
     * @param someoneIsWaiting    true if at least one other human in the match is online
     */
    public Status update(long now, UUID offlineTurnPlayer, boolean someoneIsWaiting) {
        if (offlineTurnPlayer == null) {
            waitingFor = null;
            since = -1;
            return NOBODY;
        }
        if (!offlineTurnPlayer.equals(waitingFor)) {
            waitingFor = offlineTurnPlayer;
            since = -1;
        }
        if (!someoneIsWaiting) {
            since = -1;
            return new Status(waitingFor, false, -1);
        }
        if (since < 0) since = now;
        long left = graceTicks - (now - since);
        return new Status(waitingFor, left <= 0, Math.max(0, left));
    }

    public long graceTicks() {
        return graceTicks;
    }
}
