package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The actions that reach the remote repository, both tools through this class: the git tool's fetch and merge, and the publish tool's push,
 * delete_ref and ci_rerun. Nothing here rewrites history: there is no
 * rebase, no reset and no amend, and what cannot be taken back (a force push, the deletion of a remote ref) is done only on the person's own
 * message. An AI agent as the configured author, or as author, committer or co-author of an unpushed commit, refuses a push and a merge.
 */
final class GitRemote {

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /** The program the gh actions and the deletion of a release run through; "gh" unless a test hands in a stand-in. */
    final String ghProgram;

    GitRemote(String ghProgram) {
        this.ghProgram = ghProgram;
    }

    /** Pushes the current branch to its upstream; a force push (--force-with-lease) only on the person's message "/force-push". */
    ToolResponse push(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        Optional<String> author = GitTool.agentAuthor(folder);
        if (author.isPresent()) {
            return GitTool.refused("AGENT_ATTRIBUTION", "the repository's configured author names an AI agent: " + author.get());
        }
        String upstream = upstreamOf(folder);
        List<String> attributed = GitTool.unpushedAgentCommits(folder, upstream);
        if (!attributed.isEmpty()) {
            return GitTool.refused("AGENT_ATTRIBUTION", "unpushed commits name an AI agent as author, committer or co-author: " + attributed
                + "; they are not pushed, and rewriting them is the person's decision");
        }
        List<String> credits = GitTool.agentCreditsInProse(folder, upstream);
        if (!credits.isEmpty()) {
            return GitTool.refused("AGENT_ATTRIBUTION", "credit lines naming an AI agent in files this push adds: " + credits
                + "; nothing was pushed; scrub them and push again");
        }
        boolean force = arguments.path("force").asBoolean(false);
        if (force && !PersonsWords.gaveTheOrder(caller(), "/force-push")) {
            return GitTool.refused("NO_HIS_WORD", "a force push rewrites the remote and is made only on the person's own message \"/force-push\""
                + PersonsWords.lastSaid(caller()).map(text -> " (his last message: \"" + GitTool.lines(text).stream().findFirst().orElse("") + "\")")
                    .orElse(" (no message of his is known)"));
        }
        if (force) {
            GitTool.git(folder, "push", "-q", "--force-with-lease");
        } else {
            GitTool.git(folder, "push", "-q");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pushed", GitTool.git(folder, "rev-parse", "HEAD"));
        data.put("branch", GitTool.git(folder, "rev-parse", "--abbrev-ref", "HEAD"));
        data.put("forced", force);
        return ToolResponse.success(data);
    }

    /** Fetches the upstream's remote and answers how many commits the clone is ahead of and behind the upstream. */
    ToolResponse fetch(Path folder) throws IOException, InterruptedException {
        String upstream = upstreamOf(folder);
        fetchRemoteOf(folder, upstream);
        String[] counts = GitTool.git(folder, "rev-list", "--left-right", "--count", "HEAD..." + upstream).split("\\s+");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ahead", Integer.parseInt(counts[0]));
        data.put("behind", Integer.parseInt(counts[1]));
        return ToolResponse.success(data);
    }

    /**
     * Merges into the current branch. Without onConflict a conflict is aborted at once and the files are named, as before. With
     * onConflict=keep (28hb-337) a conflict stays in progress: each take resolves a named file whole to one side, and the answer names
     * each file still unmerged with its hunks. from merges that ref and reads no upstream and fetches nothing.
     *
     * @param folder    the repository, or a folder inside it
     * @param arguments from (the ref to merge, by default the upstream), onConflict (only keep) and take (a map from file to ours or theirs,
     *                  which needs onConflict=keep)
     * @return the merged head and the last output lines; MERGE_CONFLICT with the tree as it was; with onConflict=keep the answer IN_PROGRESS
     *         with the files still unmerged and their hunks, a take of a file that is not conflicted being listed under notConflicted
     */
    ToolResponse merge(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String onConflict = arguments.path("onConflict").asText("");
        if (!onConflict.isEmpty() && !onConflict.equals("keep")) {
            return ToolResponse.invalidParameter("onConflict", "onConflict takes only keep, not '" + onConflict + "'");
        }
        boolean keep = onConflict.equals("keep");
        Map<String, String> takes = new LinkedHashMap<>();
        if (arguments.has("take")) {
            if (!keep) {
                return ToolResponse.invalidParameter("take", "take needs onConflict=keep, the value that leaves a conflict for the person to resolve");
            }
            Iterator<Map.Entry<String, JsonNode>> named = arguments.get("take").fields();
            while (named.hasNext()) {
                Map.Entry<String, JsonNode> entry = named.next();
                String side = entry.getValue().asText("");
                if (!side.equals("ours") && !side.equals("theirs")) {
                    return ToolResponse.invalidParameter("take", "take of " + entry.getKey() + " must be ours or theirs, not '" + side + "'");
                }
                takes.put(entry.getKey(), side);
            }
        }
        if (keep) {
            Optional<ToolResponse> refusal = GitTool.keepRefusal(folder);
            if (refusal.isPresent()) {
                return refusal.get();
            }
        }
        Optional<String> author = GitTool.agentAuthor(folder);
        if (author.isPresent()) {
            return GitTool.refused("AGENT_ATTRIBUTION", "the repository's configured author names an AI agent: " + author.get());
        }
        if (keep && GitTool.mergeHeadPresent(folder)) {
            return keptConflicts(folder, takes);
        }
        String from = arguments.path("from").asText("").strip();
        String ref = from.isEmpty() ? upstreamOf(folder) : from;
        if (from.isEmpty()) {
            fetchRemoteOf(folder, ref);
        }
        String output;
        try {
            output = GitTool.git(folder, "merge", "--no-edit", ref);
        } catch (IOException failed) {
            List<String> conflicted = GitTool.lines(GitTool.git(folder, "diff", "--name-only", "--diff-filter=U"));
            if (conflicted.isEmpty()) {
                throw failed;
            }
            if (keep) {
                return keptConflicts(folder, takes);
            }
            GitTool.git(folder, "merge", "--abort");
            return ToolResponse.error("MERGE_CONFLICT", "merging " + ref + " conflicts in " + conflicted + "; the merge was aborted and the tree is as it was",
                "Nothing was merged. The conflict is the person's to resolve.");
        }
        List<String> lines = GitTool.lines(output);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("merged", GitTool.git(folder, "rev-parse", "HEAD"));
        data.put("output", String.join("\n", lines.subList(Math.max(0, lines.size() - 20), lines.size())));
        return ToolResponse.success(data);
    }

    /**
     * Gives up a merge in progress: the tree is as it was before the merge (28hb-337).
     *
     * @param folder the repository, or a folder inside it
     * @return aborted=true and the head; NO_MERGE_IN_PROGRESS when no merge is in progress
     */
    ToolResponse mergeAbort(Path folder) throws IOException, InterruptedException {
        if (!GitTool.mergeHeadPresent(folder)) {
            return ToolResponse.error("NO_MERGE_IN_PROGRESS", "no merge is in progress in " + folder + ", so there is nothing to give up", null);
        }
        GitTool.git(folder, "merge", "--abort");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("aborted", true);
        data.put("head", GitTool.git(folder, "rev-parse", "HEAD"));
        return ToolResponse.success(data);
    }

    /**
     * Applies each take to its file while the file is still unmerged, then answers IN_PROGRESS with every file still unmerged and its
     * hunks; a take of a file that is not conflicted is listed under notConflicted and left alone (28hb-337).
     */
    private static ToolResponse keptConflicts(Path folder, Map<String, String> takes) throws IOException, InterruptedException {
        List<String> notConflicted = new ArrayList<>();
        for (Map.Entry<String, String> take : takes.entrySet()) {
            if (!GitTool.lines(GitTool.git(folder, "diff", "--name-only", "--diff-filter=U")).contains(take.getKey())) {
                notConflicted.add(take.getKey());
                continue;
            }
            GitTool.git(folder, "checkout", "--" + take.getValue(), "--", take.getKey());
            GitTool.git(folder, "add", "--", take.getKey());
        }
        Path top = Path.of(GitTool.git(folder, "rev-parse", "--show-toplevel"));
        List<Map<String, Object>> conflicts = new ArrayList<>();
        for (String file : GitTool.lines(GitTool.git(folder, "diff", "--name-only", "--diff-filter=U"))) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("file", file);
            entry.put("hunks", hunksOf(top.resolve(file)));
            conflicts.add(entry);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("merge", "IN_PROGRESS");
        data.put("conflicts", conflicts);
        if (!notConflicted.isEmpty()) {
            data.put("notConflicted", notConflicted);
        }
        return ToolResponse.success(data);
    }

    /** The conflict hunks of a file: each text from a line starting with seven "<" signs to the line starting with seven ">" signs. */
    private static List<String> hunksOf(Path file) throws IOException {
        List<String> hunks = new ArrayList<>();
        StringBuilder current = null;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.startsWith("<<<<<<<")) {
                current = new StringBuilder();
            }
            if (current != null) {
                current.append(line).append('\n');
                if (line.startsWith(">>>>>>>")) {
                    hunks.add(current.toString());
                    current = null;
                }
            }
        }
        return hunks;
    }

    /** Deletes a tag or a branch of the remote, only on the person's own message "/delete &lt;name&gt;". */
    ToolResponse deleteRef(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String kind = arguments.path("refKind").asText("");
        String name = arguments.path("name").asText("");
        String prefix = switch (kind) {
            case "tag" -> "refs/tags/";
            case "branch" -> "refs/heads/";
            default -> "";
        };
        boolean release = kind.equals("release");
        if (prefix.isEmpty() && !release) {
            return ToolResponse.invalidParameter("refKind", "refKind must be tag, branch or release, not '" + kind + "'");
        }
        if (name.isBlank()) {
            return ToolResponse.invalidParameter("name", "the name of the " + kind + " to delete is needed");
        }
        if (!PersonsWords.gaveTheOrder(caller(), "/delete " + name)) {
            return GitTool.refused("NO_HIS_WORD", "deleting " + kind + " " + name + " on the remote cannot be taken back and is made only on the person's own message \"/delete "
                + name + "\"");
        }
        if (release) {
            GitTool.run(folder, List.of(ghProgram, "release", "delete", name, "--yes"));
        } else {
            String upstream = upstreamOf(folder);
            GitTool.git(folder, "push", remoteOf(upstream), "--delete", prefix + name);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("deleted", name);
        data.put("refKind", kind);
        return ToolResponse.success(data);
    }

    /** Lists the CI runs of a commit (the folder's HEAD unless a sha is given) as id, workflow, status, conclusion and url. */
    ToolResponse ciRuns(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String sha = arguments.path("sha").asText("");
        if (sha.isBlank()) {
            sha = GitTool.git(folder, "rev-parse", "HEAD");
        }
        String answer = GitTool.run(folder, List.of(ghProgram, "run", "list", "--commit", sha, "--json", "databaseId,status,conclusion,workflowName,url"));
        List<Map<String, Object>> runs = new ArrayList<>();
        for (JsonNode run : JSON.readTree(answer)) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("id", run.path("databaseId").asLong());
            one.put("workflow", run.path("workflowName").asText(""));
            one.put("status", run.path("status").asText(""));
            one.put("conclusion", run.path("conclusion").asText(""));
            one.put("url", run.path("url").asText(""));
            runs.add(one);
        }
        return ToolResponse.success(Map.of("runs", runs));
    }

    /** Reads back the log of the failed steps of a run: the last 200 lines of what gh prints. */
    ToolResponse ciLog(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String runId = digits(arguments, "runId");
        if (runId.isEmpty()) {
            return ToolResponse.invalidParameter("runId", "the run id is needed, digits only");
        }
        List<String> lines = GitTool.run(folder, List.of(ghProgram, "run", "view", runId, "--log-failed")).lines().toList();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", runId);
        data.put("lines", lines.subList(Math.max(0, lines.size() - 200), lines.size()));
        return ToolResponse.success(data);
    }

    /** Starts the failed jobs of a run again. */
    ToolResponse ciRerun(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String runId = digits(arguments, "runId");
        if (runId.isEmpty()) {
            return ToolResponse.invalidParameter("runId", "the run id is needed, digits only");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rerun", runId);
        data.put("output", GitTool.run(folder, List.of(ghProgram, "run", "rerun", runId, "--failed")));
        return ToolResponse.success(data);
    }

    /** Reads the latest release of the repository the folder belongs to: its tag, name, publication time and page. */
    ToolResponse latestRelease(Path folder) throws IOException, InterruptedException {
        JsonNode release = release(folder, "{owner}/{repo}", "latest");
        Map<String, Object> data = new LinkedHashMap<>();
        for (String field : List.of("tag_name", "name", "published_at", "html_url")) {
            data.put(field, release.path(field).asText(""));
        }
        return ToolResponse.success(data);
    }

    /**
     * The release of the repository: the latest one when the tag is "latest", else the release of that tag; the release's JSON as gh answers it.
     */
    JsonNode release(Path folder, String repository, String tag)
            throws JsonProcessingException, JsonMappingException, IOException, InterruptedException {
        String path = "latest".equals(tag)
            ? "repos/" + repository + "/releases/latest"
            : "repos/" + repository + "/releases/tags/" + tag;
        return JSON.readTree(GitTool.run(folder, List.of(ghProgram, "api", path)));
    }

    /** What each issue or pull request action runs; a word in braces is the argument of that name. */
    private static final Map<String, List<String>> WRITES = Map.of(
        "issue_create", List.of("issue", "create", "--title", "{title}", "--body", "{body}"),
        "issue_comment", List.of("issue", "comment", "{number}", "--body", "{body}"),
        "issue_close", List.of("issue", "close", "{number}"),
        "pr_create", List.of("pr", "create", "--title", "{title}", "--body", "{body}", "--base", "{base}", "--head", "{head}"),
        "pr_comment", List.of("pr", "comment", "{number}", "--body", "{body}"),
        "pr_close", List.of("pr", "close", "{number}"));

    /** Creates, comments on or closes an issue or a pull request; answers the last line gh prints, which is the address of the thing. */
    ToolResponse issueOrPullRequest(Path folder, JsonNode arguments, String action) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(ghProgram));
        for (String word : WRITES.get(action)) {
            if (!word.startsWith("{")) {
                command.add(word);
                continue;
            }
            String parameter = word.substring(1, word.length() - 1);
            String value = parameter.equals("number") ? digits(arguments, parameter) : arguments.path(parameter).asText("");
            if (value.isBlank()) {
                return ToolResponse.invalidParameter(parameter, parameter.equals("number") ? "the number is needed, digits only" : "the " + parameter + " is needed");
            }
            command.add(value);
        }
        List<String> printed = GitTool.lines(GitTool.run(folder, command));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("output", printed.isEmpty() ? "" : printed.get(printed.size() - 1));
        return ToolResponse.success(data);
    }

    /** The argument of that name when it is digits only, else the empty string. */
    private static String digits(JsonNode arguments, String name) {
        String value = arguments.path(name).asText("").strip();
        return value.matches("\\d+") ? value : "";
    }

    private static String caller() {
        return CallerIdentity.serving().map(CallerIdentity::id).orElse("");
    }

    private static String upstreamOf(Path folder) throws IOException, InterruptedException {
        return GitTool.git(folder, "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}");
    }

    private static String remoteOf(String upstream) {
        return upstream.contains("/") ? upstream.substring(0, upstream.indexOf('/')) : "origin";
    }

    private static void fetchRemoteOf(Path folder, String upstream) throws IOException, InterruptedException {
        GitTool.git(folder, "fetch", "-q", remoteOf(upstream));
    }

    /** Pushes one tag to the remote of the current branch's upstream, and no other tag. */
    void pushTag(Path folder, String tag) throws IOException, InterruptedException {
        GitTool.git(folder, "push", "-q", remoteOf(upstreamOf(folder)), tag);
    }
}
