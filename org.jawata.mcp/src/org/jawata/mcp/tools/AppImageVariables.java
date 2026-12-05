package org.jawata.mcp.tools;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * What an AppImage's launcher put into the environment the engine inherited, taken back out for a command the shell runs
 * (28h-bugfixes H31). The studio runs as an AppImage; its launcher sets {@code APPDIR} to its mount and points variables such as
 * {@code PYTHONHOME}, {@code PYTHONPATH}, {@code PERLLIB} and {@code LD_LIBRARY_PATH} into that mount, and puts the mount at the front
 * of {@code PATH} and {@code XDG_DATA_DIRS}. A command the engine ran then used the studio's own Python, which has no standard library,
 * and {@code python3} could not start. Measured 2026-12-05 in main's shell: 15 such variables.
 *
 * <p>Nothing is done when there is no {@code APPDIR}. A variable whose value names the mount loses each entry of its list that lies
 * in the mount; one left with no entry is removed, and so are the launcher's own {@code APPDIR}, {@code APPIMAGE}, {@code ARGV0} and
 * {@code OWD}.</p>
 */
final class AppImageVariables {

    /** The variables the launcher sets about itself, which say nothing a command needs. */
    private static final List<String> LAUNCHERS_OWN = List.of("APPDIR", "APPIMAGE", "ARGV0", "OWD");

    /**
     * The variables to set to a value with the mount's entries taken out, and those to remove.
     *
     * @param rewritten each variable that keeps entries outside the mount, with those entries only
     * @param removed each variable that names nothing outside the mount, and the launcher's own
     */
    record Cleaned(Map<String, String> rewritten, List<String> removed) {
    }

    private AppImageVariables() {
    }

    /** What to change in {@code environment} so that nothing in it points into the AppImage's mount. */
    static Cleaned of(Map<String, String> environment) {
        String appdir = environment.getOrDefault("APPDIR", "").strip();
        if (appdir.isEmpty()) {
            return new Cleaned(Map.of(), List.of());
        }
        String mount = appdir.endsWith("/") ? appdir.substring(0, appdir.length() - 1) : appdir;
        Map<String, String> rewritten = new TreeMap<>();
        List<String> removed = new ArrayList<>();
        for (Map.Entry<String, String> variable : new TreeMap<>(environment).entrySet()) {
            String name = variable.getKey();
            String value = variable.getValue() == null ? "" : variable.getValue();
            if (LAUNCHERS_OWN.contains(name)) {
                removed.add(name);
            } else if (value.contains(mount)) {
                String kept = Arrays.stream(value.split(":", -1))
                    .filter(entry -> !entry.isEmpty() && !entry.startsWith(mount))
                    .collect(Collectors.joining(":"));
                if (kept.isEmpty()) {
                    removed.add(name);
                } else {
                    rewritten.put(name, kept);
                }
            }
        }
        return new Cleaned(rewritten, removed);
    }
}
