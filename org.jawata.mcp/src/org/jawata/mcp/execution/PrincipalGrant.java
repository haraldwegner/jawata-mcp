package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jawata.mcp.execution.SeatTree.Role;
import org.jawata.mcp.learn.ReleaseOrder;

/**
 * The one switch, autocontinue, as it decides who changes code (28h-bugfixes 1a, M2). Off, main works itself: it has the engine's {@code shell}
 * and its brain's own editors (Decision F: not the brain's own shell). On, main works the plan through its project manager: it has
 * {@code hire}, and the shell and the editors are absent and the shell is refused.
 *
 * <p>His change request of 2026-12-07 (row 28hb-86; "we need an auditor, architect for specs as well which is single mode"): a reviewer
 * changes no code, so the switch does not concern it. Off, main keeps {@code hire} and hires the seats whose role is reviewer; every seat that
 * changes code or leads those that do, the project manager first, is refused until the switch is on. Before, hire was absent altogether while
 * off (his words of 1a: "When switched off, you shouldn't have it in the tools"), which left single mode with no independent review.</p>
 *
 * <p>The grant itself is the chat's mode, {@code PrincipalSession.mode}: Team is the switch on, Single the switch off; this class only holds its
 * last value per key a principal brain presents on its tool calls, so the tools that judge a call can read it. A key nobody registered, such as a plain client's, is decided nothing here and keeps
 * what it had before.</p>
 */
public final class PrincipalGrant {

    private static final Map<String, Mode> GRANTS = new ConcurrentHashMap<>();
    /** The brain's own editors, which main keeps while autocontinue is off (Decision F); its own shell is withheld either way. */
    private static final List<String> EDITORS = List.of("Edit", "Write", "MultiEdit");

    private PrincipalGrant() {
    }

    /** Forgets the key, when its conversation closes. */
    public static void remove(String callerKey) {
        if (callerKey != null) {
            GRANTS.remove(callerKey);
        }
    }

    /** Why the shell is refused to this caller, when its switch is on. */
    public static Optional<String> refuseShell(String callerKey) {
        return modeOf(callerKey).flatMap(mode -> refuseShell(mode));
    }

    /**
     * Why the hire of a seat is refused to this caller, when its switch is off: only a reviewer, which changes no code, is hired then.
     *
     * @param callerKey the key the principal brain presents
     * @param hired     the role of the seat to hire as the seat tree declares it; none when the tree does not know the seat
     */
    public static Optional<String> refuseHire(String callerKey, Optional<Role> hired) {
        return modeOf(callerKey).flatMap(mode -> refuseHire(mode, hired));
    }

    /**
     * Why the hire of this seat is refused to this caller (28i 1.9 (a), I6a). For the release manager the person's release order alone decides, whatever
     * the mode ({@link org.jawata.mcp.learn.ReleaseOrder#refusesHire}); for every other seat it is {@link #refuseHire(String, Optional)}.
     *
     * @param callerKey the key the principal brain presents
     * @param seat      the name of the seat to hire
     * @param hired     the role of the seat as the seat tree declares it; none when the tree does not know the seat
     * @param held      the release order the chat holds, if any
     */
    public static Optional<String> refuseHire(String callerKey, String seat, Optional<Role> hired, Optional<org.jawata.mcp.learn.ReleaseOrder> held) {
        return ReleaseManagerSeat.NAME.equals(seat) ? ReleaseOrder.refusesHire(held) : refuseHire(callerKey, hired);
    }

    /** The tools left out of the list this caller is sent: the shell while its switch is on; none while it is off, and none for another caller. */
    public static Set<String> hidden(String callerKey) {
        return modeOf(callerKey).map(mode -> hidden(mode)).orElse(Set.of());
    }

    /** Records the mode of the principal brain that presents {@code callerKey}; Team is the switch on, Single the switch off. */
    public static void set(String callerKey, Mode mode) {
        if (callerKey != null && !callerKey.isBlank()) {
            GRANTS.put(callerKey, mode);
        }
    }

    /** The mode of the principal brain that presents {@code callerKey}; none for any other caller. */
    public static Optional<Mode> modeOf(String callerKey) {
        return callerKey == null ? Optional.empty() : Optional.ofNullable(GRANTS.get(callerKey));
    }

    /** Main's tools for the mode: Single adds the shell and the editors and keeps hire, for reviewers; Team drops the shell and the editors. */
    public static List<String> mainTools(List<String> allowlist, Mode mode) {
        List<String> tools = new ArrayList<>(allowlist);
        if (mode == Mode.TEAM) {
            tools.remove("shell");
            tools.removeAll(EDITORS);
        } else {
            if (!tools.contains("shell")) {
                tools.add("shell");
            }
            for (String editor : EDITORS) {
                if (!tools.contains(editor)) {
                    tools.add(editor);
                }
            }
        }
        return tools;
    }

    /** Why the shell is refused in this mode: in Team; none in Single. */
    public static Optional<String> refuseShell(Mode mode) {
        return Optional.of(mode).filter(m -> m == Mode.TEAM).map(m -> "the mode is Team: main works the plan through its project manager and has no shell; "
            + "switch the mode to Single to work yourself");
    }

    /**
     * Why the hire of this seat is refused to this caller, with the seats his last message named by their hire words (S2 W6): his typed hire
     * word is his permission for that one hire, as the release order is for the release manager. The release manager is judged by the release
     * order alone; any other seat he named is not refused; the rest are judged as {@link #refuseHire(String, String, Optional, Optional)}.
     *
     * @param namedByHim the names of the seats his last message named by their hire words
     */
    public static Optional<String> refuseHire(String callerKey, String seat, Optional<Role> hired, Optional<ReleaseOrder> held, Set<String> namedByHim) {
        if (!ReleaseManagerSeat.NAME.equals(seat) && namedByHim.contains(seat)) {
            return Optional.empty();
        }
        return refuseHire(callerKey, seat, hired, held);
    }

    /**
     * Why the hire of a seat is refused in this mode: in Single, every seat but a reviewer; none in Team.
     *
     * @param hired the role of the seat to hire as the seat tree declares it; none when the tree does not know the seat
     */
    public static Optional<String> refuseHire(Mode mode, Optional<Role> hired) {
        return Optional.of(mode).filter(m -> m == Mode.SINGLE).filter(m -> hired.filter(role -> role == Role.REVIEWER).isEmpty())
            .map(m -> "the mode is Single: in Single, main works alone and hires only reviewers and, on his release word, the release manager; "
                + "switch the mode to Team to work the plan through a project manager");
    }

    /** The tools left out of the list sent in this mode: the shell in Team; none in Single. */
    public static Set<String> hidden(Mode mode) {
        return mode == Mode.TEAM ? Set.of("shell") : Set.of();
    }
}
