package org.jawata.mcp;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.execution.HireRegistry;

/**
 * Every test class starts from an empty shared hire registry, and the class that leaves something in it is named (the
 * LeadLoopTest failure of CI 53193870398, and v4.6.24 before it).
 *
 * <p>All test classes of one run share one process and so one {@link HireRegistry#shared()}. A class that leaves a hire
 * registered, or the first quiet limit changed, passes itself; the class that runs after it in the same process then starts
 * from what it left and fails in its place, which makes the failing class the wrong place to look. So the runner asks the
 * registry at the start and at the end of every class: at the end a class's own background threads get a few seconds to end
 * their hires, then whatever is left is printed with the class's name, counted as a failure of the run, and cleared, so no
 * later class inherits it. What is still found at a class's start was left after the previous class's end was checked, by a
 * thread that outlived its class.</p>
 */
final class SharedRegistryCheck {

    /** How long a class's own background threads may take, after its last test, to end the hires they registered. */
    private static final long SETTLE_MILLIS = 3_000;

    private final List<String> leaks = new ArrayList<>();

    /** Checks the registry before a class's first test: what is there was left by a thread of an earlier class. */
    void atClassStart(String className) {
        check("a thread that outlived an earlier class, found before " + className + " began", false);
    }

    /** Checks the registry after a class's last test: what is still there after the settle time was left by this class. */
    void atClassEnd(String className) {
        check(className, true);
    }

    /** How many times something was found left behind; each one fails the run. */
    int leaks() {
        return leaks.size();
    }

    /** The lines that named what was left behind, in the order found. */
    List<String> lines() {
        return List.copyOf(leaks);
    }

    private void check(String who, boolean settle) {
        HireRegistry hires = HireRegistry.shared();
        if (settle) {
            long until = System.currentTimeMillis() + SETTLE_MILLIS;
            while (hires.runningCount() > 0 && System.currentTimeMillis() < until) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException cut) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        List<String> left = new ArrayList<>();
        int running = hires.runningCount();
        if (running > 0) {
            List<String> named = new ArrayList<>();
            for (String plan : hires.runningOutside("")) {
                named.add(hires.labelOf(plan) + " (" + plan + ")");
            }
            int planless = running - named.size();
            left.add(running + " hire(s) still registered as running" + (named.isEmpty() ? "" : ": " + String.join(", ", named))
                + (planless > 0 ? (named.isEmpty() ? "" : ",") + " " + planless + " with no plan" : ""));
        }
        long quiet = hires.quietCeiling();
        if (quiet != HireRegistry.STALLED_AFTER_SECONDS) {
            left.add("the first quiet limit set to " + quiet + " s (default " + HireRegistry.STALLED_AFTER_SECONDS + " s)");
        }
        if (left.isEmpty()) {
            return;
        }
        String line = "        ~~ LEFT BEHIND by " + who + " in the shared hire registry: " + String.join("; ", left);
        System.out.println(line);
        System.out.flush();
        leaks.add(line.strip());
        clear(hires);
    }

    /** Empties the registry's running list and puts the quiet limit back, so no later class starts from what was left. */
    private static void clear(HireRegistry hires) {
        hires.quietCeiling(0);
        try {
            Field running = HireRegistry.class.getDeclaredField("running");
            running.setAccessible(true);
            ((List<?>) running.get(hires)).clear();
        } catch (ReflectiveOperationException | RuntimeException failed) {
            System.out.println("        ~~ LEFT BEHIND: the running list could not be cleared, later classes start from it: " + failed);
            System.out.flush();
        }
    }
}
