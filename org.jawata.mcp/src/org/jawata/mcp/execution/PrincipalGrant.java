package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The one switch, autocontinue, as it decides what main may start (28h-bugfixes 1a, M2; his words: "When switched off, you shouldn't have it
 * in the tools"). Off, main works itself: it has the engine's {@code shell} and its brain's own editors (Decision F: not the brain's own shell),
 * and {@code hire} is absent and refused. On, main works the plan through its project manager: it has {@code hire}, and the shell and the
 * editors are absent and the shell is refused.
 *
 * <p>The grant itself is {@code PrincipalSession.autonomy}; this class only holds its last value per key a principal brain presents on its
 * tool calls, so the tools that judge a call can read it. A key nobody registered, such as a plain client's, is decided nothing here and keeps
 * what it had before.</p>
 */
public final class PrincipalGrant {

    private static final Map<String, Boolean> GRANTS = new ConcurrentHashMap<>();
    /** The brain's own editors, which main keeps while autocontinue is off (Decision F); its own shell is withheld either way. */
    private static final List<String> EDITORS = List.of("Edit", "Write", "MultiEdit");

    private PrincipalGrant() {
    }

    /** Records the switch of the principal brain that presents {@code callerKey}. */
    public static void set(String callerKey, boolean autonomy) {
        if (callerKey != null && !callerKey.isBlank()) {
            GRANTS.put(callerKey, autonomy);
        }
    }

    /** Forgets the key, when its conversation closes. */
    public static void remove(String callerKey) {
        if (callerKey != null) {
            GRANTS.remove(callerKey);
        }
    }

    /** The switch of the principal brain that presents {@code callerKey}; none for any other caller. */
    public static Optional<Boolean> of(String callerKey) {
        return callerKey == null ? Optional.empty() : Optional.ofNullable(GRANTS.get(callerKey));
    }

    /** Main's tools for the switch: off adds the shell and the editors and drops hire; on drops the shell and the editors. */
    public static List<String> mainTools(List<String> allowlist, boolean autonomy) {
        List<String> tools = new ArrayList<>(allowlist);
        if (autonomy) {
            tools.remove("shell");
            tools.removeAll(EDITORS);
        } else {
            tools.remove("hire");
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

    /** Why the shell is refused to this caller, when its switch is on. */
    public static Optional<String> refuseShell(String callerKey) {
        return of(callerKey).filter(on -> on).map(on -> "autocontinue is on: main works the plan through its project manager and has no shell; "
            + "switch autocontinue off to work yourself");
    }

    /** Why hire is refused to this caller, when its switch is off. */
    public static Optional<String> refuseHire(String callerKey) {
        return of(callerKey).filter(on -> !on).map(off -> "autocontinue is off: main works itself with the shell and does not hire; switch "
            + "autocontinue on to work the plan through a project manager");
    }

    /** The tools left out of the list this caller is sent: hire while its switch is off, the shell while on, none for another caller. */
    public static Set<String> hidden(String callerKey) {
        return of(callerKey).map(on -> on ? Set.of("shell") : Set.of("hire")).orElse(Set.of());
    }
}
