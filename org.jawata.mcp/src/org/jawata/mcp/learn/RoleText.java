package org.jawata.mcp.learn;

import java.util.Optional;
import java.util.Set;

/**
 * Where a hired session's role text came from (Sprint 28h-bugfixes D1): the release's text in the seats folder, or the person's own text of a
 * date. A refused tool names it, so a role that runs on an older own text says so instead of looking like a defect of the engine: the four chief
 * engineers of 2026-11-29 were refused {@code hire} by a text from before {@code hire} was added, and nothing said where that text came from.
 *
 * @param file         the role file the hire read
 * @param ownSince     the date of the person's own text; empty for the release's text
 * @param releaseTools the tools the release's text of the role lists; empty for the release's text itself, which is the list already refused
 */
public record RoleText(String file, Optional<String> ownSince, Set<String> releaseTools) {

    /** The release's text, read from {@code file}. */
    public static RoleText release(String file) {
        return new RoleText(file, Optional.empty(), Set.of());
    }

    /** The person's own text of {@code since}, read from {@code file}, beside a release text that lists {@code releaseTools}. */
    public static RoleText own(String file, String since, Set<String> releaseTools) {
        return new RoleText(file, Optional.of(since), Set.copyOf(releaseTools));
    }

    /** The sentence a refusal of {@code tool} adds. */
    public String explaining(String tool) {
        if (ownSince.isEmpty()) {
            return "the role runs on the release's text, read from " + file;
        }
        return "the role runs on your own text of " + ownSince.get() + " (" + file + "); "
            + (releaseTools.contains(tool) ? "the release's text lists " + tool + ", and the Seats page can take it"
                : "the release's text does not list it either");
    }
}
