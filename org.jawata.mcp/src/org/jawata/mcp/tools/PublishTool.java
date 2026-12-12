package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Publishing to the remote, which cannot be taken back (28i 1.9 I3): push, release, delete_ref and ci_rerun. These four were actions of the git
 * tool; they are the publish tool's now, so the person's order and word guard one tool. Which seat may call it is decided by the seat's tool list.
 * A release is made only on the person's release order, which the chat's project record holds (given by his typed release word or by the release view),
 * used once, with the tag the order names or any tag when it names none, and refused while an unpushed commit names an AI agent as author or co-author;
 * a force push only on his "/force-push", the deletion of a remote ref only on his "/delete &lt;name&gt;".
 */
public final class PublishTool implements Tool {
    /** The five actions, in the order the schema and the unknown-action answer name them. */
    private static final List<String> ACTIONS = List.of("push", "release", "delete_ref", "ci_rerun", "gate");

    /** The program the release is published through; "gh" unless a test hands in a stand-in. */
    private final String ghProgram;

    /** The actions that reach the remote: push, delete_ref and ci_rerun; release is this class's own. */
    private final GitRemote remote;

    /** Where a chat's project record is found, by the id at the root of the calling hire's chain; null for a chat it does not know. */
    private final java.util.function.Function<String, org.jawata.mcp.learn.ProjectRecord> recordOfChat;

    /** The registry of background jobs the gate is started in; the engine's one registry unless a test hands in its own. */
    private final ShellJobs jobs;

    /** Variables added to the gate's environment on top of the engine's own; empty but in a test that sets the engine's environment. */
    private final Map<String, String> environment;

    /** A publish tool with no record source: no chat holds a release order for it, so a release is refused NO_RELEASE_WORD. */
    public PublishTool(String ghProgram) {
        this(ghProgram, chat -> null);
    }

    /**
     * A publish tool that accepts a release on the open release order the chat's project record holds, and on no other ground.
     *
     * @param ghProgram    the program the release is published through
     * @param recordOfChat the chat's project record by the id at the root of the calling hire's chain; null for an unknown chat
     */
    public PublishTool(String ghProgram, java.util.function.Function<String, org.jawata.mcp.learn.ProjectRecord> recordOfChat) {
        this(ghProgram, recordOfChat, ShellJobs.shared());
    }

    /**
     * A publish tool whose gate is started in the given job registry.
     *
     * @param ghProgram    the program the release is published through
     * @param recordOfChat the chat's project record by the id at the root of the calling hire's chain; null for an unknown chat
     * @param jobs         the registry the gate's background job is started in and the running suite is looked for in
     */
    public PublishTool(String ghProgram, java.util.function.Function<String, org.jawata.mcp.learn.ProjectRecord> recordOfChat, ShellJobs jobs) {
        this(ghProgram, recordOfChat, jobs, Map.of());
    }

    /**
     * A publish tool whose gate is started in the given job registry with variables added to the engine's own environment, as a shell
     * command's environment is, so a test can show what the gate does with a variable the engine holds.
     *
     * @param ghProgram    the program the release is published through
     * @param recordOfChat the chat's project record by the id at the root of the calling hire's chain; null for an unknown chat
     * @param jobs         the registry the gate's background job is started in and the running suite is looked for in
     * @param environment  variables added to the gate's environment on top of the engine's own; empty in the engine
     */
    PublishTool(String ghProgram, java.util.function.Function<String, org.jawata.mcp.learn.ProjectRecord> recordOfChat, ShellJobs jobs,
            Map<String, String> environment) {
        this.ghProgram = ghProgram;
        this.remote = new GitRemote(ghProgram);
        this.recordOfChat = recordOfChat;
        this.jobs = jobs;
        this.environment = Map.copyOf(environment);
    }

    public String getGhProgram() {
        return ghProgram;
    }

    ToolResponse release(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String tag = arguments.path("tag").asText("");
        String notes = arguments.path("notes").asText("");
        if (tag.isBlank() || notes.isBlank()) {
            return ToolResponse.invalidParameter(tag.isBlank() ? "tag" : "notes", "a release needs a tag and its notes");
        }
        String caller = CallerIdentity.serving().map(CallerIdentity::id).orElse("");
        org.jawata.mcp.learn.ProjectRecord orderOf = recordOfChat.apply(org.jawata.mcp.execution.HireRegistry.shared().rootOf(caller));
        String orderRefusal = orderRefusal(orderOf, tag);
        if (orderRefusal != null) {
            return GitTool.refused("NO_RELEASE_WORD", "a release is the person's decision and is made only on his release order, which a typed word alone does not give: " + orderRefusal);
        }
        String repository = folder.toAbsolutePath().normalize().toString();
        List<String> shipped = orderOf.repositoriesOfTheOrder();
        if (shipped.size() > 1 && !shipped.contains(repository)) {
            return GitTool.refused("NO_RELEASE_WORD", "the stage of this release order ships " + shipped + ", and " + repository + " is not one of them");
        }
        if (orderOf.releaseOrder().map(order -> order.published().contains(repository)).orElse(false)) {
            return GitTool.refused("NO_RELEASE_WORD", "this release order was already published in " + repository);
        }
        String head = GitTool.git(folder, "rev-parse", "HEAD");
        if (!orderOf.releaseOrder().map(order -> order.greenAt(repository, head)).orElse(false)) {
            return GitTool.refused("NO_GATE_RUN", "this order's release gate has not ended green at this commit (" + head
                + "): run publish action=gate first, and release when it ends green");
        }
        String upstream = GitTool.git(folder, "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}");
        List<String> attributed = GitTool.unpushedAgentCommits(folder, upstream);
        if (!attributed.isEmpty()) {
            return GitTool.refused("AGENT_ATTRIBUTION", "unpushed commits name an AI agent as author or co-author: " + attributed
                + "; they are not pushed, and rewriting them is the person's decision");
        }
        String remote = upstream.contains("/") ? upstream.substring(0, upstream.indexOf('/')) : "origin";
        GitTool.git(folder, "push", "-q");
        GitTool.git(folder, "tag", "-a", tag, "-m", notes);
        GitTool.git(folder, "push", "-q", remote, tag);
        orderOf.repositoryPublished(repository);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pushed", GitTool.git(folder, "rev-parse", "HEAD"));
        data.put("tag", tag);
        if (arguments.path("publish").asBoolean(true)) {
            data.put("published", GitTool.run(folder, List.of(getGhProgram(), "release", "create", tag, "--title", tag, "--notes", notes, "--latest")));
        }
        return ToolResponse.success(data);
    }

    /**
     * The release gate: the repository's build/release-gate.sh, started as a background job of this engine on the chat's open release order,
     * and not while a suite already runs in the job registry. The gate does not use the order; only a release does. A gate that ends with a
     * non-zero exit (a stopped job included) ends the open order, with the reason in the history; a green gate leaves it open.
     */
    ToolResponse gate(Path folder) {
        String caller = CallerIdentity.serving().map(CallerIdentity::id).orElse("");
        org.jawata.mcp.learn.ProjectRecord orderOf = recordOfChat.apply(org.jawata.mcp.execution.HireRegistry.shared().rootOf(caller));
        // any open order permits the gate, so the order is asked for its own stage, which always fits
        String stage = orderOf == null ? "" : orderOf.releaseOrder().map(org.jawata.mcp.learn.ReleaseOrder::releaseStage).orElse("");
        String orderRefusal = orderRefusal(orderOf, stage);
        if (orderRefusal != null) {
            return GitTool.refused("NO_RELEASE_WORD", "the gate is the person's release decision and is started only on his release order, which a typed word alone does not give: " + orderRefusal);
        }
        if (jobs.suiteJobRunning()) {
            return GitTool.refused("SUITE_RUNNING", "a full suite already runs in this engine and a second one is not started: wait for it with shell_wait");
        }
        if (!Files.isRegularFile(folder.resolve("build").resolve("release-gate.sh"))) {
            return ToolResponse.invalidParameter("folder", "'" + folder + "' holds no build/release-gate.sh");
        }
        String command = "bash build/release-gate.sh";
        // the same environment hygiene as a shell command in the background: forbidden variables unset, the AppImage launcher's cleaned
        List<String> forbidden = new java.util.ArrayList<>(org.jawata.mcp.access.AccessCheck.environmentToRemove());
        Map<String, String> given = ShellTool.cleanedEnvironment(environment, forbidden);
        // the commit the gate runs on, read before the job starts; empty when the folder's HEAD cannot be read, and then no green fact is kept
        String commit = "";
        try {
            commit = GitTool.git(folder, "rev-parse", "HEAD");
        } catch (IOException unreadable) {
            commit = "";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        String gateCommit = commit;
        // subscribed before the job starts, so a gate that ends at once is not missed; the first end of this chat's own gate unsubscribes
        Runnable unsubscribe[] = new Runnable[1];
        unsubscribe[0] = jobs.whenAJobEnds((owner, status) -> {
            if (!caller.equals(owner) || !command.equals(status.command())) {
                return;
            }
            unsubscribe[0].run();
            Integer exit = status.exitCode();
            if (exit != null && exit == 0 && orderOf != null && !gateCommit.isEmpty()) {
                orderOf.gateWentGreen(folder.toAbsolutePath().normalize().toString(), gateCommit);
            }
            if (exit != null && exit != 0 && orderOf != null) {
                orderOf.endReleaseOrder("the release gate went red: " + command + " ended " + status.state() + " with exit code " + exit
                    + "; its output is in " + status.outputFile());
            }
        });
        ToolResponse started = ShellTool.startedJob(jobs, command, folder, ShellTool.argvOf(command, forbidden), given,
            ShellTool.DEFAULT_BACKGROUND_SECONDS);
        if (!started.isSuccess()) {
            unsubscribe[0].run();
        }
        return started;
    }

    /**
     * Why the chat's record gives no order for this release: null when it holds an open release order whose stage is empty or fits the tag,
     * else a sentence that says an order is needed and names what the record holds.
     */
    private static String orderRefusal(org.jawata.mcp.learn.ProjectRecord chat, String tag) {
        Optional<org.jawata.mcp.learn.ReleaseOrder> held = chat == null ? Optional.empty() : chat.releaseOrder();
        if (held.isEmpty()) {
            return "a release order is needed and none is held";
        }
        org.jawata.mcp.learn.ReleaseOrder order = held.get();
        if (order.state() != org.jawata.mcp.learn.ReleaseOrder.State.OPEN) {
            return "a release order is needed, and the chat's order is " + order.state();
        }
        if (!PersonsWords.namedTagFits(order.releaseStage(), tag)) {
            return "a release order is needed for this tag, and the chat's open order is for " + order.releaseStage();
        }
        return null;
    }

    @Override
    public String getName() {
        return "publish";
    }

    @Override
    public String getDescription() {
        return """
            Publishing to the remote: push, release, delete_ref, ci_rerun, and the release gate. A release only on his release order; a force-push and delete_ref only
            on his exact word. Nothing rewrites history except a force-push on his word.

            USAGE: publish(action="release", folder="/abs/repo", tag="v1.2.3", notes="..." [, publish=true])
                   publish(action="push", folder="/abs/repo" [, force=true])
                   publish(action="ci_rerun", folder="/abs/repo", runId=123)
                   publish(action="delete_ref", folder="/abs/repo", refKind="tag" | "branch" | "release", name="v1.2.3")
                   publish(action="gate", folder="/abs/repo")

            release: only on the person's release order, which the chat's project record holds (given when he types the order or in the
            release view), used once, with the tag the order names or any tag when it names none; a typed word the host did not turn into an
            order gives nothing. Refused NO_GATE_RUN unless this order's gate (publish action=gate) ended green at that repository's own current HEAD commit,
            in any order across the repositories of the order, which the order keeps across a restart. Refused while any unpushed commit names an AI agent as author or co-author. Pushes the branch to its
            upstream, makes the annotated tag and pushes it, and with publish (default true) publishes the GitHub release marked latest through gh.
            push: force=true force-pushes with lease only on his message "/force-push". An AI agent as author refuses push.
            ci_rerun: through gh, starts the failed jobs of the run again.
            delete_ref: deletes a remote tag, branch or release only on his message "/delete <name>".
            gate: starts the repository's build/release-gate.sh (folder/build/release-gate.sh) as a background job of the engine and answers at once
            with the job's id, state, output file and limit, which shell_wait reads. Only on an open release order of the calling conversation (the
            gate does not use the order, only the release does), refused SUITE_RUNNING while another full suite of the engine runs, and refused when
            the folder holds no build/release-gate.sh.
            which seat may call it is decided by the seat's tool list.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("action", Map.of("type", "string", "enum", ACTIONS, "description", "What to do."));
        properties.put("folder", Map.of("type", "string", "description", "The repository, or a folder inside it, as an absolute path."));
        properties.put("tag", Map.of("type", "string", "description", "release: the tag to make, such as v1.2.3."));
        properties.put("notes", Map.of("type", "string", "description", "release: the release notes, also the tag's message."));
        properties.put("publish", Map.of("type", "boolean", "description", "release: publish the GitHub release through gh (default true)."));
        properties.put("force", Map.of("type", "boolean", "description", "push: force-push with lease, only on his word /force-push."));
        properties.put("runId", Map.of("type", "integer", "description", "ci_rerun: the id of the CI run."));
        properties.put("refKind", Map.of("type", "string", "enum", List.of("tag", "branch", "release"), "description", "delete_ref: what kind of ref is deleted."));
        properties.put("name", Map.of("type", "string", "description", "delete_ref: the ref to delete, only on his word `/delete <name>`."));
        return Map.of("type", "object", "properties", properties, "required", List.of("action", "folder"));
    }

    @Override
    public ToolResponse execute(JsonNode arguments) {
        String folder = arguments.path("folder").asText("");
        if (folder.isBlank() || !Files.isDirectory(Path.of(folder))) {
            return ToolResponse.invalidParameter("folder", "the repository folder is needed and must exist: '" + folder + "'");
        }
        String action = arguments.path("action").asText("");
        try {
            return switch (action) {
                case "push" -> remote.push(Path.of(folder), arguments);
                case "release" -> release(Path.of(folder), arguments);
                case "delete_ref" -> remote.deleteRef(Path.of(folder), arguments);
                case "ci_rerun" -> remote.ciRerun(Path.of(folder), arguments);
                case "gate" -> gate(Path.of(folder));
                default -> ToolResponse.invalidParameter("action", "action must be one of " + String.join(", ", ACTIONS));
            };
        } catch (IOException e) {
            return ToolResponse.error("GIT_FAILED", e.getMessage(), "Nothing after the failing git command was run.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResponse.error("INTERRUPTED", "the git command was interrupted", null);
        }
    }
}