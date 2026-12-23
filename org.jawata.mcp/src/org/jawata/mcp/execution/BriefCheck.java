package org.jawata.mcp.execution;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import org.jawata.mcp.access.CommandTable;
import org.jawata.mcp.access.TestCommands;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a brief's instructions name that is not there, found before the hire starts (28h-bugfixes 2e W14, D13 item 6: a brief is checked
 * before the hire starts). A hire whose instruction edits a file that does not exist, acts on a member its type does not have, or runs a
 * build or test command that is not the repository's, fails after its brain has been started and paid for; found here, the hire is refused
 * and the lead corrects one line.
 *
 * <p><b>What is read.</b> The arguments of the brief's {@code TOOL:} instructions, where the instruction's own form says the thing must be
 * there: the file a tool reads or edits, the full name ({@code pkg.Type}, {@code pkg.Type#member}) an engine tool acts on, the folder and the
 * command of a shell call. A file a tool writes whole is not asked for, since the call creates it.</p>
 *
 * <p><b>What is not judged, and said.</b> Free text, and the {@code BUILD:} lines: a brief also names what the work creates, and nothing in
 * free text tells the two apart. The files and names of an instruction that follows a change: an earlier instruction may create them. A
 * command the engine does not know as a build or a test, and any command where the repository has no table.</p>
 */
public final class BriefCheck {

    /** The brains' own tools that read or edit a file that must be there, and the argument that names it. */
    private static final Set<String> OWN_TOOLS_ON_A_FILE = java.util.stream.Stream.concat(
        // Write is left out on purpose: a Write may create the file it names
        RoleTools.editors().stream().filter(name -> !"Write".equals(name)), Set.of("Read").stream())
        .collect(java.util.stream.Collectors.toUnmodifiableSet());

    /** The brains' own tools that change something. */
    private static final Set<String> OWN_TOOLS_THAT_CHANGE = java.util.stream.Stream.concat(RoleTools.editors().stream(), Set.of("Bash").stream())
        .collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static final List<String> FILE_ARGUMENTS = List.of("file_path", "notebook_path", "path", "filePath");

    private BriefCheck() {
    }

    /**
     * What the check found.
     *
     * @param missing   one sentence for each thing an instruction names that is not there; a hire with any is refused
     * @param notJudged one sentence for each part of the brief the check could not judge, and why
     */
    public record Found(List<String> missing, List<String> notJudged) {
    }

    /**
     * Checks a brief.
     *
     * @param brief            the brief as the hirer wrote it
     * @param workingDirectory the folder the hire runs in, against which a relative path is read; null when the hire names none
     * @param engineChanges    for an engine tool's bare name, whether a call of it changes anything
     * @param nameMissing      for a full name, why it is not there; empty when it is there, and when the compiler cannot say
     */
    public static Found of(String brief, Path workingDirectory, Predicate<String> engineChanges, Function<String, Optional<String>> nameMissing) {
        List<String> missing = new ArrayList<>();
        List<String> notJudged = new ArrayList<>();
        int firstBuild = Instructions.builds(brief).stream().mapToInt(Instructions.Build::number).min().orElse(Integer.MAX_VALUE);
        boolean changed = false;
        boolean saidLater = false;
        for (Instructions.Instruction instruction : Instructions.parse(brief)) {
            JsonNode arguments = instruction.arguments();
            if (arguments == null || !arguments.isObject()) {
                continue;
            }
            String tool = bare(instruction.tool());
            String at = "INSTRUCTION " + instruction.number() + " (" + tool + "): ";
            // a command is the repository's or not whatever came before it
            if ("shell".equals(tool) && arguments.path("command").isTextual()) {
                commandRefusal(arguments, workingDirectory, notJudged).ifPresent(why -> missing.add(at + why));
            }
            if (changed || instruction.number() > firstBuild) {
                if (!saidLater) {
                    notJudged.add("the files and names of INSTRUCTION " + instruction.number() + " and later: they follow a change, which may create them");
                    saidLater = true;
                }
            } else {
                fileRefusal(tool, arguments, workingDirectory).ifPresent(why -> missing.add(at + why));
                if (!OWN_TOOLS_THAT_CHANGE.contains(tool) && !"Read".equals(tool) && !"files".equals(tool) && !"shell".equals(tool)) {
                    for (String key : List.of("symbol", "typeName")) {
                        String name = arguments.path(key).asText("");
                        if (name.contains(".")) {
                            nameMissing.apply(name.strip()).ifPresent(why -> missing.add(at + why));
                        }
                    }
                }
            }
            changed |= changes(tool, arguments, engineChanges);
        }
        return new Found(List.copyOf(missing), List.copyOf(notJudged));
    }

    /** The tool's own name, without the prefix a brain shows an engine tool under ({@code mcp__jawata__rename_symbol}). */
    static String bare(String tool) {
        String name = tool == null ? "" : tool.strip();
        int cut = name.startsWith("mcp__") ? name.lastIndexOf("__") : -1;
        return cut >= 0 ? name.substring(cut + 2) : name;
    }

    private static boolean changes(String tool, JsonNode arguments, Predicate<String> engineChanges) {
        if (OWN_TOOLS_THAT_CHANGE.contains(tool)) {
            return true;
        }
        if ("files".equals(tool)) {
            return Set.of("write", "edit", "append_row").contains(arguments.path("action").asText(""));
        }
        return engineChanges.test(tool);
    }

    /**
     * Why the file or folder this instruction needs is not there; empty when it is, when the call creates it, and when it names none. A
     * relative path is read against the hire's folder only for a brain's own tool, which runs there. An engine tool reads a relative path
     * against the engine's own projects, which this check does not know, so only a full path is asked for of an engine tool.
     */
    private static Optional<String> fileRefusal(String tool, JsonNode arguments, Path workingDirectory) {
        if ("Write".equals(tool)) {
            return Optional.empty();
        }
        if ("shell".equals(tool)) {
            return pathOf(arguments.path("folder").asText(""), null).filter(folder -> !Files.isDirectory(folder))
                .map(folder -> "the folder " + folder + " does not exist");
        }
        if ("files".equals(tool)) {
            String action = arguments.path("action").asText("");
            if ("search".equals(action)) {
                return pathOf(arguments.path("folder").asText(""), null).filter(folder -> !Files.isDirectory(folder))
                    .map(folder -> "the folder " + folder + " does not exist");
            }
            if (!Set.of("read", "edit", "append_row").contains(action)) {
                return Optional.empty();
            }
        }
        boolean ownTool = OWN_TOOLS_ON_A_FILE.contains(tool);
        List<String> keys = ownTool || "files".equals(tool) ? FILE_ARGUMENTS : List.of("filePath");
        for (String key : keys) {
            Optional<Path> file = pathOf(arguments.path(key).asText(""), ownTool ? workingDirectory : null);
            if (file.isPresent() && !Files.exists(file.get())) {
                return Optional.of("the file " + file.get() + " does not exist");
            }
        }
        return Optional.empty();
    }

    /** Why the command of a shell instruction is not the repository's way; empty when it is, and when it is not judged (said in {@code notJudged}). */
    private static Optional<String> commandRefusal(JsonNode arguments, Path workingDirectory, List<String> notJudged) {
        String command = arguments.path("command").asText("");
        if (!TestCommands.buildsOrRunsTests(command)) {
            return Optional.empty();
        }
        Optional<Path> folder = folderOf(arguments, workingDirectory);
        Optional<CommandTable> table = folder.flatMap(CommandTable::of);
        if (table.isEmpty()) {
            notJudged.add("the command `" + command.strip() + "`: no " + CommandTable.FILE + " is in "
                + folder.map(Path::toString).orElse("a folder the brief does not name") + " or above it");
            return Optional.empty();
        }
        return table.get().refusal(command, folder.get());
    }

    /** The folder a shell instruction runs in: the one it names, else the hire's own. */
    private static Optional<Path> folderOf(JsonNode arguments, Path workingDirectory) {
        Optional<Path> named = pathOf(arguments.path("folder").asText(""), workingDirectory);
        return named.isPresent() ? named : Optional.ofNullable(workingDirectory);
    }

    /** The path an argument names, in full; empty for no text, for text that is no path, and for a relative path where the hire names no folder. */
    private static Optional<Path> pathOf(String text, Path workingDirectory) {
        if (text == null || text.isBlank()) {
            return Optional.empty();
        }
        try {
            Path path = Path.of(text.strip());
            if (path.isAbsolute()) {
                return Optional.of(path.normalize());
            }
            return workingDirectory == null ? Optional.empty() : Optional.of(workingDirectory.resolve(path).normalize());
        } catch (InvalidPathException notAPath) {
            return Optional.empty();
        }
    }
}
