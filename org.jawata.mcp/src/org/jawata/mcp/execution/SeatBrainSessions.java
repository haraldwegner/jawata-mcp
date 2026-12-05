package org.jawata.mcp.execution;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The brain session each hired seat last answered in, per principal session (Sprint 28h, D4): a later hire of the same seat in the same
 * principal session continues that brain's own session, so it can answer a question only the earlier hire saw. Process-wide, like the
 * list of running hires, because each hire builds its own run and nothing else outlives the call.
 *
 * <p>The key is the principal session and the seat together. A principal session is a caller that sent a session id of its own: a caller
 * with none shares a transport's anonymous bucket, and continuing one anonymous caller's brain session for another would hand a stranger
 * the earlier conversation, so for such a caller nothing is remembered and nothing is recalled.</p>
 */
public final class SeatBrainSessions {

    private static final SeatBrainSessions SHARED = new SeatBrainSessions();

    /**
     * How long a pm may be idle and still be continued (28h z203): the life of the brain's prompt cache. After it the whole earlier
     * conversation is written again, which cost more than a fresh pm (measured 2026-11-28). Only the pm was ruled; other seats continue.
     */
    private static final long PM_IDLE_LIMIT_MS = java.util.concurrent.TimeUnit.HOURS.toMillis(1);

    /** A brain session and when its seat last answered in it. */
    private record Answered(String brainSessionId, long atMs, String name) {
    }

    private final Map<String, Answered> sessions = new ConcurrentHashMap<>();
    private final java.util.function.LongSupplier clock;

    SeatBrainSessions() {
        this(System::currentTimeMillis);
    }

    SeatBrainSessions(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    /** The one store every hire in this process uses. */
    public static SeatBrainSessions shared() {
        return SHARED;
    }

    /**
     * Keeps {@code brainSessionId} as the session {@code seat} last answered in for {@code principalSession}.
     *
     * @param name the first name of the hire that answered in it, which a hire continuing the session keeps (28h-bugfixes D4); empty for none
     */
    public void remember(String principalSession, String seat, String brainSessionId, String name) {
        sessions.put(key(principalSession, seat), new Answered(brainSessionId, clock.getAsLong(), name == null ? "" : name));
    }

    /**
     * The first name of the hire whose session {@link #recall} gives for {@code seat} in {@code principalSession}, so a hire that continues
     * it is the same agent on its card (28h-bugfixes D4); none when nothing is continued or no name was kept.
     */
    public Optional<String> nameOf(String principalSession, String seat) {
        return recall(principalSession, seat).flatMap(session -> Optional.ofNullable(sessions.get(key(principalSession, seat))))
            .map(Answered::name).filter(name -> !name.isEmpty());
    }

    /** The brain session {@code seat} last answered in for {@code principalSession}, or none; none too for a pm idle an hour or more. */
    public Optional<String> recall(String principalSession, String seat) {
        return Optional.ofNullable(sessions.get(key(principalSession, seat)))
            .filter(last -> !"pm".equals(seat) || clock.getAsLong() - last.atMs() < PM_IDLE_LIMIT_MS)
            .map(Answered::brainSessionId);
    }

    /**
     * What a hire leaves for the next hire of its seat in this principal session (28h-bugfixes H12, F25, F26): a hire whose context reached
     * its seat's compaction size, or was cut past it, leaves nothing to continue, so the next hire starts a clean session under a new name; a
     * hire that ended cleanly under the size is continued as before; any other end changes nothing. Seen 2026-12-04: a pm continued at 545,323
     * tokens past its size of 512,000, and the two pm hires after it continued the same session and were stopped at 654,560 and 644,790.
     *
     * @param clean       whether the run ended cleanly
     * @param pastItsSize whether its context reached the seat's compaction size or was cut past it
     */
    public void afterAHire(String principalSession, String seat, Optional<String> brainSessionId, String name, boolean clean, boolean pastItsSize) {
        if (pastItsSize) {
            sessions.remove(key(principalSession, seat));
        } else if (clean) {
            brainSessionId.ifPresent(id -> remember(principalSession, seat, id, name));
        }
    }

    private final Map<String, String> handovers = new ConcurrentHashMap<>();

    /**
     * Keeps what a hire that reached its seat's compaction size hands to the next hire of its seat in this principal session (28h-bugfixes
     * H15): that next hire starts a clean session (H12) and is given this text, the report the earlier one wrote, so it does not start blank.
     */
    public void handOver(String principalSession, String seat, String report) {
        if (report != null && !report.isBlank()) {
            handovers.put(key(principalSession, seat), report.strip());
        }
    }

    /** The handover kept for the next hire of {@code seat} in {@code principalSession}, given once: taking it removes it. */
    public Optional<String> takeHandover(String principalSession, String seat) {
        return Optional.ofNullable(handovers.remove(key(principalSession, seat)));
    }

    private static String key(String principalSession, String seat) {
        return principalSession + "\n" + seat;
    }
}
