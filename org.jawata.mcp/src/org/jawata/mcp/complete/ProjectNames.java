package org.jawata.mcp.complete;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * The loaded projects' names, offered whole. The set is rebuilt only when the feed's generation
 * differs from the generation of the last build.
 */
public final class ProjectNames implements WordSource {

    private final NameFeed feed;
    private TreeSet<String> names = new TreeSet<>();
    private long builtGeneration;
    private boolean built;

    public ProjectNames(NameFeed feed) {
        this.feed = feed;
    }

    /**
     * Rebuilds the names when the feed changed since the last build; synchronized, so a request that arrives while the
     * background build runs waits for that one build and never starts a second.
     */
    private synchronized void sync() {
        if (!built || feed.generation() != builtGeneration) {
            TreeSet<String> fresh = new TreeSet<>();
            for (String name : feed.names()) {
                fresh.add(name);
            }
            names = fresh;
            builtGeneration = feed.generation();
            built = true;
        }
    }

    @Override
    public List<String> candidates(String prefix, int limit) {
        if (prefix == null || prefix.isEmpty() || limit <= 0) {
            return List.of();
        }
        sync();
        List<String> out = new ArrayList<>();
        for (String name : names) {
            if (out.size() >= limit) {
                break;
            }
            if (name.regionMatches(true, 0, prefix, 0, prefix.length()) && !name.equalsIgnoreCase(prefix)) {
                out.add(name);
            }
        }
        return out;
    }

    /**
     * Whether a name is one of the project names, compared ignoring case.
     *
     * @param name the name to look for; null is not a project name
     * @return whether it is a project name in any letter case
     */
    public boolean containsIgnoringCase(String name) {
        if (name == null) {
            return false;
        }
        sync();
        for (String n : names) {
            if (n.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    public boolean contains(String name) {
        if (name == null) {
            return false;
        }
        sync();
        return names.contains(name);
    }
}
