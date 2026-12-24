package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * His rule, 2026-12-05 (28h-bugfixes H27 (f)): <i>"We do not commit files which do not compile!"</i> A commit of Java files is refused when
 * one of them has a compile error, and when one of them uses a member whose change sits uncommitted in a file outside the commit (another
 * hire's work it depends on): the two go in one commit, or the commit waits. Writers run side by side, so either can happen.
 */
final class CommitCompiles {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Why a commit is refused: its code and the sentence naming the files. */
    record Refusal(String code, String why) {
    }

    /** The changed lines of a file outside the commit, as zero-based {first, last} pairs; null for a file that is new as a whole. */
    @FunctionalInterface
    interface ChangedLines {
        List<int[]> of(String file) throws IOException, InterruptedException;
    }

    /** A member declared in a changed file: its name, the lines it spans and where its name stands, all zero-based. */
    private record Member(String name, int line, int endLine, int nameLine, int nameColumn) {
    }

    private CommitCompiles() {
    }

    /**
     * Why these files may not be committed, or empty when they may.
     *
     * @param tools          the engine's tools; null where none are wired, which refuses a commit of Java files, since it cannot be checked
     * @param top            the repository's top folder
     * @param committed      the files the commit holds, relative to {@code top}
     * @param changedOutside the files changed in the tree and not in the commit, relative to {@code top}
     * @param lines          the changed lines of one of those files
     */
    static Optional<Refusal> refusal(ToolCalls tools, Path top, List<String> committed, List<String> changedOutside, ChangedLines lines)
            throws IOException, InterruptedException {
        List<String> java = committed.stream().filter(file -> file.endsWith(".java")).toList();
        if (java.isEmpty()) {
            return Optional.empty();
        }
        if (tools == null) {
            return Optional.of(new Refusal("COMPILE_NOT_CHECKED", "whether " + java + " compile cannot be checked here, so nothing is committed"));
        }
        ToolResponse compiled = call(tools, "compile_workspace", JSON.createObjectNode());
        if (compiled == null || !compiled.isSuccess() || !(compiled.getData() instanceof Map<?, ?> data)) {
            return Optional.of(new Refusal("COMPILE_NOT_CHECKED", "the compile check did not answer"
                + (compiled == null || compiled.getError() == null ? "" : ": " + compiled.getError().getMessage()) + ", so nothing is committed"));
        }
        Map<?, ?> byFile = data.get("errorsByFile") instanceof Map<?, ?> named ? named : Map.of();
        List<String> broken = new ArrayList<>();
        for (String file : java) {
            Object errors = byFile.get(absolute(top, file));
            if (errors != null) {
                broken.add(file + " (" + errors + " error(s))");
            }
        }
        if (!broken.isEmpty()) {
            return Optional.of(new Refusal("DOES_NOT_COMPILE", "these files do not compile: " + String.join(", ", broken)
                + ". We do not commit files which do not compile"));
        }
        for (String outside : changedOutside) {
            if (!outside.endsWith(".java") || committed.contains(outside)) {
                continue;
            }
            if (!Files.exists(top.resolve(outside))) {
                // the engine cannot read a file that is not on disk; the compile check above already refuses a committed Java file that uses a member the deletion removed
                continue;
            }
            List<Member> members = changedMembers(tools, top.resolve(outside), lines.of(outside));
            if (members == null) {
                return Optional.of(new Refusal("DEPENDENCY_NOT_CHECKED", "what changed in " + outside + " (not in this commit) could not be read, "
                    + "so whether the commit uses it is not known, and nothing is committed"));
            }
            for (Member member : members) {
                List<String> using = referrers(tools, top.resolve(outside), member);
                if (using == null) {
                    return Optional.of(new Refusal("DEPENDENCY_NOT_CHECKED", "who uses " + member.name() + ", changed in " + outside
                        + " (not in this commit), could not be read, so nothing is committed"));
                }
                for (String referrer : using) {
                    for (String file : java) {
                        if (samePath(top, referrer, file)) {
                            return Optional.of(new Refusal("DEPENDS_ON_UNCOMMITTED", file + " uses " + member.name() + ", whose change in " + outside
                                + " is not committed. Commit the two together, or commit when " + outside + " is committed"));
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** The members of {@code file} its changed lines touch; for a file that is new as a whole, the types it declares; null when unreadable. */
    private static List<Member> changedMembers(ToolCalls tools, Path file, List<int[]> changed) {
        ToolResponse symbols = call(tools, "inspect",JSON.createObjectNode().put("kind", "document_symbols").put("filePath", file.toString()));
        if (symbols == null || !symbols.isSuccess() || symbols.getData() == null) {
            return null;
        }
        JsonNode top = JSON.valueToTree(symbols.getData()).path("symbols");
        List<Member> found = new ArrayList<>();
        if (changed == null) {
            top.forEach(type -> found.add(memberOf(type)));
            return found;
        }
        collectLeaves(top, changed, found);
        return found;
    }

    private static void collectLeaves(JsonNode nodes, List<int[]> changed, List<Member> into) {
        for (JsonNode node : nodes) {
            if (node.path("children").size() > 0) {
                collectLeaves(node.path("children"), changed, into);
                continue;
            }
            Member member = memberOf(node);
            if (changed.stream().anyMatch(range -> member.line() <= range[1] && range[0] <= member.endLine())) {
                into.add(member);
            }
        }
    }

    private static Member memberOf(JsonNode node) {
        JsonNode name = node.path("nameRange");
        return new Member(node.path("name").asText(""), node.path("line").asInt(), node.path("endLine").asInt(),
            name.path("line").asInt(node.path("line").asInt()), name.path("column").asInt(node.path("column").asInt()));
    }

    /** The files that reference {@code member}, as the reference search names them; null when the search did not answer. */
    private static List<String> referrers(ToolCalls tools, Path file, Member member) {
        ObjectNode query = JSON.createObjectNode().put("kind", "references").put("filePath", file.toString())
            .put("line", member.nameLine()).put("column", member.nameColumn()).put("maxResults", 1000);
        ToolResponse found = call(tools, "find_references", query);
        if (found == null || !found.isSuccess() || found.getData() == null) {
            return null;
        }
        List<String> files = new ArrayList<>();
        JSON.valueToTree(found.getData()).path("references").forEach(reference -> files.add(reference.path("filePath").asText("")));
        return files;
    }

    /** Whether a path as a tool names it (absolute, or relative to a project) is {@code file}, which is relative to {@code top}. */
    private static boolean samePath(Path top, String named, String file) {
        String path = named.replace('\\', '/');
        if (path.isEmpty()) {
            return false;
        }
        if (Path.of(path).isAbsolute()) {
            return path.equals(absolute(top, file));
        }
        return path.equals(file) || file.endsWith("/" + path) || path.endsWith("/" + file);
    }

    /** The tool's answer, or null when the engine has no such tool, which the caller reads as a check that did not answer. */
    private static ToolResponse call(ToolCalls tools, String name, JsonNode arguments) {
        try {
            return tools.callTool(name, arguments);
        } catch (org.jawata.mcp.engine.ToolNotFoundException missing) {
            return null;
        }
    }

    private static String absolute(Path top, String file) {
        return top.resolve(file).toAbsolutePath().normalize().toString().replace('\\', '/');
    }
}
