package org.jawata.mcp.execution;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The one table of the names of the agent program's own tools: the tools the program carries itself, as opposed to jawata's.
 */
public final class ProgramOwnTools {

    /** The file editors the program offers: a call to one of these writes a file. */
    public static final Set<String> EDITORS = Set.of("Edit", "Write", "MultiEdit", "NotebookEdit");

    /** The editors main holds in Single mode: a call to one of these writes a file; NotebookEdit is left out as today. */
    public static final List<String> MAIN_EDITORS = List.of("Edit", "Write", "MultiEdit");

    /** The read-only built-in tools, in the order the Claude Code dialect builds its --tools argument. */
    public static final List<String> READERS = List.of("Read", "Glob", "Grep");

    /** The shell and agent-starting tools the program offers. */
    public static final Set<String> SHELL = Set.of("Bash", "BashOutput", "KillShell", "Task", "Agent");

    /** The web tools the program offers. */
    public static final Set<String> WEB = Set.of("WebSearch", "WebFetch");

    /** Every name of the four groups above. */
    public static final Set<String> ALL = Stream.of(EDITORS, READERS, SHELL, WEB)
        .flatMap(group -> group.stream())
        .collect(Collectors.toUnmodifiableSet());

    private ProgramOwnTools() {
    }

    /** Whether the name is one of the program's own tools. */
    public static boolean isOwn(String name) {
        return name != null && !name.isBlank() && ALL.contains(name);
    }

    /** Whether the name is one of the program's file editors. */
    public static boolean isEditor(String name) {
        return name != null && EDITORS.contains(name);
    }

    /** Whether the name is one of the program's read-only tools. */
    public static boolean isReader(String name) {
        return name != null && READERS.contains(name);
    }

    /** Whether any of the given names is one of the program's file editors. */
    public static boolean holdsEditor(Collection<String> names) {
        return names != null && names.stream().anyMatch(ProgramOwnTools::isEditor);
    }
}
