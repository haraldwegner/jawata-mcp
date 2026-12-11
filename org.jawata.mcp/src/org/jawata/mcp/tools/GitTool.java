package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.execution.TakeBack;
import org.jawata.mcp.execution.ToolGateRunner;
import org.jawata.mcp.execution.TreeAttribution;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Committing a finished step and releasing (Sprint 28h, D57 (j)). His words: <i>"Commit, push or tag code changes -> Who does this? I do not
 * want to use gh by myself?"</i> The pm commits each step through this tool, only after the step's checks passed and only the files the step's
 * hire produced, or, with files instead of a plan id, exactly the files named; main releases through it, only on his release word: the branch is pushed, the tag made and pushed, and the release published.
 * Both refuse an AI agent as author or co-author, because an attribution that reaches the remote cannot be taken back. A third action, discard,
 * puts back single files a hire changed, for the caller that issued the hire.
 */
public final class GitTool implements Tool {

    /** Words that name an AI agent in an author or co-author line. */
    private static final Pattern AGENT = Pattern.compile(
        "claude|anthropic|cursor|copilot|openai|chatgpt|\\bgpt-|gemini|codex|devin|aider|windsurf|codeium|\\bai agent\\b|\\[bot\\]");

    private static final Pattern CO_AUTHOR = Pattern.compile("(?im)^\\s*co-authored-by:\\s*(.+)$");

    private static final long SECONDS = 120;

    /** The script a bump runs, from the top folder of the repository: the one place the version is written (28h-bugfixes 2b_1 item 7). */
    private static final String BUMP_SCRIPT = "build/bump-version.sh";

    /** The new version a bump takes: three dot-separated numbers, digits only. */
    private static final Pattern VERSION = Pattern.compile("\\d+\\.\\d+\\.\\d+");

    private final PlanLedger plans;

    /** The engine's tools, which a commit with recheck runs a plan's open checks through; answers null where no tools are wired. */
    private final java.util.function.Supplier<? extends org.jawata.mcp.engine.ToolCalls> engineTools;

    /** The program the release is published through; "gh" unless a test hands in a stand-in. */
    private final String ghProgram;

    /** The actions that reach the remote: push, fetch, merge and delete_ref. */
    private final GitRemote remote;

    public GitTool(PlanLedger plans) {
        this(plans, () -> null);
    }

    public GitTool(PlanLedger plans, java.util.function.Supplier<? extends org.jawata.mcp.engine.ToolCalls> engineTools) {
        this(plans, engineTools, "gh");
    }

    public GitTool(PlanLedger plans, java.util.function.Supplier<? extends org.jawata.mcp.engine.ToolCalls> engineTools, String ghProgram) {
        this.engineTools = engineTools;
        this.plans = plans;
        this.ghProgram = ghProgram;
        this.remote = new GitRemote(ghProgram);
    }

    @Override
    public String getName() {
        return "git";
    }

    @Override
    public String getDescription() {
        return """
            Git and GitHub for the pm and main: commit, release, discard, bump on a hire's plan or his word; push, fetch, merge, ci_runs, ci_log,
            ci_rerun, latest_release, issue_create, issue_comment, issue_close, pr_create, pr_comment, pr_close; delete_ref and force-push only on his
            exact word. Nothing rewrites history except a force-push on his word.

            USAGE: git(action="commit",  folder="/abs/repo", planId="<the hire's plan id>", message="...")
                   git(action="commit",  folder="/abs/repo", files=["path", ...], message="...")
                   git(action="release", folder="/abs/repo", tag="v1.2.3", notes="..." [, publish=true])
                   git(action="discard", folder="/abs/repo-or-hire-folder", planId="<the hire's plan id>", files=["path", ...])
                   git(action="bump", folder="/abs/repo", version="4.6.37")
                   git(action="push", folder="/abs/repo" [, force=true])
                   git(action="fetch" | "merge" | "latest_release", folder="/abs/repo")
                   git(action="ci_runs", folder="/abs/repo" [, sha="..."])
                   git(action="ci_log" | "ci_rerun", folder="/abs/repo", runId=123)
                   git(action="issue_create" | "pr_create", folder="/abs/repo", title="...", body="..." [, base="main", head="branch"])
                   git(action="issue_comment" | "pr_comment", folder="/abs/repo", number=7, body="...")
                   git(action="issue_close" | "pr_close", folder="/abs/repo", number=7)
                   git(action="delete_ref", folder="/abs/repo", refKind="tag" | "branch" | "release", name="v1.2.3")

            discard: puts back single files the plan changed, only for the caller that issued that hire (or one above it), only a file that
            held nothing but HEAD before the hire and still holds what the hire left. Answers thrownAway and kept (each kept file with its reason).
            commit: only when every check of that hire's plan passed, and only the files the hire reported changed: those it is recorded
            as writing (its jawata calls and its brain's editor, or those of a hire under it), and those no call recorded, listed under
            fromCensus; one another hire wrote or another running hire claims stays uncommitted, listed under leftOut, and a change the hire
            did not report is never taken. One that another hire still running also wrote refuses the commit. The author is the repository's own configured person. A refusal names each check that
            did not pass; recheck=true runs the open checks again on the files as they stand and commits when they pass.
            commit with files=[...] instead of planId: commits exactly the named files (absolute, or from the repository's top folder), whether or not a hire wrote them; refused for a path outside the repository or one git shows no change for.
            release: only when the person's own last message is the order, "/release" (with a tag or notes after it) or the word "release"
            alone (at most with "please", "it" or "now"), never a sentence that only mentions a release; refused while any unpushed commit names an AI agent as author
            or co-author. Pushes the branch to its upstream, makes the annotated tag and pushes it, and with publish (default true) publishes
            the GitHub release marked latest through gh. A release word the person gave earlier, which the engine recorded, is accepted once,
            for 24 hours, and for its tag if it named one.
            Both refuse a message naming an AI agent as co-author.
            bump: runs the repository's own build/bump-version.sh with the version and edits no file itself; answers the script's exit code,
            its last 20 output lines and the files it changed. Allowed to the pm and main, as commit is.
            push, fetch, merge: force=true force-pushes with lease only on his message "/force-push"; fetch answers ahead and behind; merge aborts
            at a conflict. An AI agent as author refuses push and merge.
            ci_runs, ci_log, ci_rerun, latest_release: through gh; ci_log answers the last 200 lines of a run's failed log.
            issue_*, pr_*: through gh, create, comment on or close an issue or a pull request.
            delete_ref: deletes a remote tag, branch or release only on his message "/delete <name>".
            every action except discard is refused to a hired seat other than the pm or main.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("action", Map.of("type", "string", "enum", List.of("commit", "release", "discard", "bump", "push", "fetch", "merge", "ci_runs", "ci_log",
            "ci_rerun", "latest_release", "issue_create", "issue_comment", "issue_close", "pr_create", "pr_comment", "pr_close", "delete_ref"), "description", "What to do."));
        properties.put("folder", Map.of("type", "string", "description", "The repository, or a folder inside it, as an absolute path."));
        properties.put("planId", Map.of("type", "string", "description", "commit, discard: the plan id of the hire whose step is committed, or whose files are put back."));
        properties.put("message", Map.of("type", "string", "description", "commit: the commit message."));
        properties.put("files", Map.of("type", "array", "items", Map.of("type", "string"), "description",
            "commit: with files instead of planId, the files to commit, exactly those (absolute paths or paths from the repository's top folder); discard: the files to put back, as the hire's changes name them (paths from the repository's top folder)."));
        properties.put("recheck", Map.of("type", "boolean", "description",
            "commit: when checks of the plan did not pass, run those checks again on the files as they stand; commit if they all pass."));
        properties.put("tag", Map.of("type", "string", "description", "release: the tag to make, such as v1.2.3."));
        properties.put("notes", Map.of("type", "string", "description", "release: the release notes, also the tag's message."));
        properties.put("publish", Map.of("type", "boolean", "description", "release: publish the GitHub release through gh (default true)."));
        properties.put("version", Map.of("type", "string", "description", "bump: the new version, three dot-separated numbers such as 4.6.37."));
        properties.put("force", Map.of("type", "boolean", "description", "push: force-push with lease, only on his word /force-push."));
        properties.put("sha", Map.of("type", "string", "description", "ci_runs: the commit whose runs are listed (default HEAD)."));
        properties.put("runId", Map.of("type", "integer", "description", "ci_log, ci_rerun: the id of the CI run."));
        properties.put("number", Map.of("type", "integer", "description", "issue_comment, issue_close, pr_comment, pr_close: the number of the issue or pull request."));
        properties.put("title", Map.of("type", "string", "description", "issue_create, pr_create: the title."));
        properties.put("body", Map.of("type", "string", "description", "issue_create, issue_comment, pr_create, pr_comment: the text."));
        properties.put("base", Map.of("type", "string", "description", "pr_create: the branch the pull request is to be merged into."));
        properties.put("head", Map.of("type", "string", "description", "pr_create: the branch that holds the changes."));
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
        Optional<ToolResponse> notAllowed = seatRefusal(action);
        if (notAllowed.isPresent()) {
            return notAllowed.get();
        }
        try {
            return switch (action) {
                case "commit" -> commit(Path.of(folder), arguments);
                case "release" -> release(Path.of(folder), arguments);
                case "discard" -> discard(Path.of(folder), arguments);
                case "bump" -> bump(Path.of(folder), arguments);
                case "push" -> remote.push(Path.of(folder), arguments);
                case "fetch" -> remote.fetch(Path.of(folder));
                case "merge" -> remote.merge(Path.of(folder));
                case "delete_ref" -> remote.deleteRef(Path.of(folder), arguments);
                case "ci_runs" -> remote.ciRuns(Path.of(folder), arguments);
                case "ci_log" -> remote.ciLog(Path.of(folder), arguments);
                case "ci_rerun" -> remote.ciRerun(Path.of(folder), arguments);
                case "latest_release" -> remote.latestRelease(Path.of(folder));
                case "issue_create" -> remote.issueOrPullRequest(Path.of(folder), arguments, action);
                case "issue_comment" -> remote.issueOrPullRequest(Path.of(folder), arguments, action);
                case "issue_close" -> remote.issueOrPullRequest(Path.of(folder), arguments, action);
                case "pr_create" -> remote.issueOrPullRequest(Path.of(folder), arguments, action);
                case "pr_comment" -> remote.issueOrPullRequest(Path.of(folder), arguments, action);
                case "pr_close" -> remote.issueOrPullRequest(Path.of(folder), arguments, action);
                default -> ToolResponse.invalidParameter("action", "action must be one of commit, release, discard, bump, push, fetch, merge, ci_runs, ci_log, "
                    + "ci_rerun, latest_release, issue_create, issue_comment, issue_close, pr_create, pr_comment, pr_close, delete_ref");
            };
        } catch (IOException e) {
            return ToolResponse.error("GIT_FAILED", e.getMessage(), "Nothing after the failing git command was run.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ToolResponse.error("INTERRUPTED", "the git command was interrupted", null);
        }
    }

    /** Every action but discard is the pm's and main's; a calling hire of another seat is refused it, and discard is not touched (28h Stage 28 (h), 28hb-221). */
    private static Optional<ToolResponse> seatRefusal(String action) {
        if (action.equals("discard")) {
            return Optional.empty();
        }
        Optional<String> seat = CallerIdentity.serving().flatMap(caller -> HireRegistry.shared().seatOfCaller(caller.id()));
        if (seat.isEmpty() || seat.get().equalsIgnoreCase("pm") || seat.get().equalsIgnoreCase("main")) {
            return Optional.empty();
        }
        return Optional.of(refused("SEAT_NOT_ALLOWED", "the " + seat.get() + " seat may not " + action
            + "; only the pm and main call " + action + "; a hire of another seat may discard its own files"));
    }

    /** Puts back single files a hire changed (28h Stage 28 (h)): only for the caller that issued the hire, and only what the plan's answer names. */
    private ToolResponse discard(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        List<String> named = new ArrayList<>();
        arguments.path("files").forEach(file -> named.add(file.asText()));
        if (!arguments.path("files").isArray() || named.isEmpty()) {
            return ToolResponse.invalidParameter("files", "a discard needs the names of the files to put back, at least one");
        }
        String planId = arguments.path("planId").asText("");
        if (planId.isBlank()) {
            return ToolResponse.invalidParameter("planId", "a discard needs the plan id of the hire whose files are put back");
        }
        Optional<String> caller = CallerIdentity.serving().map(CallerIdentity::id);
        if (caller.isEmpty() || !HireRegistry.shared().mayBeStoppedBy(planId, caller.get())) {
            return ToolResponse.error("NOT_YOUR_HIRE", "plan " + planId + " was not issued by this caller or one below it, so its files are not put back",
                "Nothing was thrown away.");
        }
        Optional<JsonNode> answer = HireRegistry.shared().answerOfPlan(planId);
        if (answer.isEmpty() || !answer.get().path("changes").isArray()) {
            return ToolResponse.error("CHANGES_UNKNOWN", "the changes plan " + planId + " made are not known to this engine, so nothing is put back",
                "Nothing was thrown away.");
        }
        List<TreeAttribution.FileChange> changes = new ArrayList<>();
        answer.get().path("changes").forEach(file -> changes.add(new TreeAttribution.FileChange(file.path("path").asText(),
            file.hasNonNull("oldText") ? file.get("oldText").asText() : null, file.hasNonNull("newText") ? file.get("newText").asText() : null,
            file.path("cleanBefore").asBoolean(false))));
        List<String> omitted = new ArrayList<>();
        answer.get().path("changesOmitted").forEach(name -> omitted.add(name.asText()));
        List<TreeAttribution.OmittedFile> omittedFiles = new ArrayList<>();
        answer.get().path(TreeAttribution.OmittedFile.ANSWER_KEY).forEach(row -> TreeAttribution.OmittedFile.fromAnswer(row)
            .filter(one -> named.contains(one.path())).ifPresent(omittedFiles::add));
        List<String> strangers = named.stream()
            .filter(file -> changes.stream().noneMatch(change -> change.path().equals(file)) && !omitted.contains(file)).toList();
        if (!strangers.isEmpty()) {
            return ToolResponse.error("FILE_NOT_CHANGED_BY_PLAN", "plan " + planId + " did not change " + String.join(", ", strangers) + ", so nothing is put back",
                "Nothing was thrown away.");
        }
        TakeBack.Result result = TakeBack.of(HostProcesses.system(), folder.toString(),
            changes.stream().filter(change -> named.contains(change.path())).toList(), omitted.stream().filter(named::contains).toList(), omittedFiles);
        Path top = Path.of(git(folder, "rev-parse", "--show-toplevel"));
        for (String file : result.putBack()) {
            org.jawata.mcp.execution.WrittenFiles.shared().forget(planId, top, file);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("thrownAway", result.putBack());
        data.put("kept", result.kept());
        return ToolResponse.success(data);
    }

    /**
     * Bumps the repository's version by running its own build/bump-version.sh with the version (28h-bugfixes 2b_1 item 7). The script edits
     * the files; this runs it and answers its exit code, its last 20 output lines and the files it changed. A failing script is not undone.
     */
    private ToolResponse bump(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String version = arguments.path("version").asText("");
        if (!VERSION.matcher(version).matches()) {
            return ToolResponse.invalidParameter("version", "a bump needs the new version as three dot-separated numbers, such as 4.6.37: '" + version + "'");
        }
        Path top = Path.of(git(folder, "rev-parse", "--show-toplevel"));
        if (!Files.isRegularFile(top.resolve(BUMP_SCRIPT))) {
            return ToolResponse.invalidParameter("folder", "the repository has no " + BUMP_SCRIPT + ", so it cannot be bumped: '" + top + "'");
        }
        String bash = "bash";
        if (org.jawata.core.host.HostOS.current().isWindows()) {
            // 28hb-229: on Windows the bare name reaches the WSL launcher, not a bash that runs the script; Git for Windows brings one
            Optional<Path> found = ScriptBash.gitForWindowsBash(Path.of(git(top, "--exec-path")));
            if (found.isEmpty()) {
                return ToolResponse.error("BASH_NOT_FOUND", "no bash of Git for Windows was found beside git (" + git(top, "--exec-path")
                    + "), so " + BUMP_SCRIPT + " was not run; the bash of the Windows Subsystem for Linux is not used", "Nothing was changed.");
            }
            bash = found.get().toString();
        }
        HostProcessOutcome ran = HostProcesses.system().run(
            HostCommand.of(List.of(bash, BUMP_SCRIPT, version)).in(top).waitingAtMost(Duration.ofSeconds(SECONDS)));
        List<String> output = ran.output().strip().lines().toList();
        String tail = String.join("\n", output.subList(Math.max(0, output.size() - 20), output.size()));
        List<String> changed = changedFiles(top);
        int exitCode = ran instanceof HostProcessOutcome.Completed done ? done.exitCode() : -1;
        if (!ran.succeeded()) {
            return ToolResponse.error("BUMP_FAILED", BUMP_SCRIPT + " " + version + " ended with "
                + (exitCode < 0 ? ran.describe() : "exit code " + exitCode) + "; its last lines: " + tail
                + "; files changed so far: " + changed, "Nothing was undone.");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exitCode", exitCode);
        data.put("output", tail);
        data.put("changedFiles", changed);
        return ToolResponse.success(data);
    }

    /** The files git status shows changed or new, from the repository's top folder, sorted. */
    private static List<String> changedFiles(Path top) throws IOException, InterruptedException {
        return lines(git(top, "status", "--porcelain")).stream().map(line -> line.replaceFirst("^\\S+\\s+", "")).sorted().toList();
    }

    private ToolResponse commit(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String planId = arguments.path("planId").asText("");
        String message = arguments.path("message").asText("");
        JsonNode named = arguments.path("files");
        boolean withFiles = named.isArray() && !named.isEmpty();
        if (withFiles && !planId.isBlank()) {
            return ToolResponse.invalidParameter("files", "a commit takes either the plan id or the files to commit, not both: give the plan id, or the files");
        }
        if (withFiles && message.isBlank()) {
            return ToolResponse.invalidParameter("message", "a commit needs a message");
        }
        if (withFiles) {
            return commitNamed(folder, named, message);
        }
        if (planId.isBlank() || message.isBlank()) {
            return ToolResponse.invalidParameter(planId.isBlank() ? "planId" : "message", "a commit needs the hire's plan id and a message");
        }
        Optional<String> attributed = agentIn(message);
        if (attributed.isPresent()) {
            return refused("AGENT_ATTRIBUTION", "the message names an AI agent as co-author: " + attributed.get());
        }
        Optional<String> author = agentAuthor(folder);
        if (author.isPresent()) {
            return refused("AGENT_ATTRIBUTION", "the repository's configured author is an AI agent: " + author.get());
        }
        Optional<PlanLedger.PlanView> plan = plans.view().stream().filter(view -> view.id().toString().equals(planId)).findFirst();
        Optional<JsonNode> answer = HireRegistry.shared().answerOfPlan(planId);
        if (plan.isEmpty()) {
            if (answer.isEmpty()) {
                return refused("NO_SUCH_PLAN", "no plan " + planId + " is held by this engine, so whether its checks passed cannot be read");
            }
            // 28h-H13 (a): the ledger drops ended plans past a limit, so the gates the hire recorded in its answer stand in for the plan's steps.
            Optional<String> notShown = droppedPlanNotProven(planId, answer.get());
            if (notShown.isPresent()) {
                return refused("CHECKS_NOT_PASSED", notShown.get());
            }
        } else {
            // passedStep is the index of the last step whose gate passed, -1 for none, so every step has passed at the last index
            int passed = plan.get().passedStep() + 1;
            if (passed < plan.get().steps().size()) {
                // 28h z103, z125: the refusal names what did not pass, and recheck runs the open checks on the files as they stand.
                boolean recheck = arguments.path("recheck").asBoolean(false);
                List<String> open = recheck ? stillFailing(plan.get(), passed) : List.of(lastFailure(plan.get(), passed, answer));
                if (!open.isEmpty()) {
                    return refused("CHECKS_NOT_PASSED", "the step's checks have not all passed (" + passed + " of " + plan.get().steps().size()
                        + "), so it is not committed. " + String.join("; ", open)
                        + (recheck ? "" : ". commit with recheck=true runs the open checks again on the files as they stand"));
                }
            }
        }
        List<String> files = new ArrayList<>();
        if (answer.isEmpty() && plan.isPresent()) {
            // 28hb-55: a pm that still runs has no answer yet; the files its own calls wrote and that differ from HEAD stand in for changedFiles
            files.addAll(writtenAndChanged(folder, planId));
        } else if (answer.isPresent() && answer.get().path("changedFiles").isArray()) {
            answer.get().path("changedFiles").forEach(file -> files.add(file.asText()));
        } else {
            return refused("CHANGES_UNKNOWN", "the files plan " + planId + " produced are not known to this engine, so nothing is committed");
        }
        if (files.isEmpty() && answer.isEmpty()) {
            return refused("CHANGES_UNKNOWN", "no file plan " + planId + " is recorded as writing differs from HEAD inside the repository, so nothing is committed");
        }
        if (files.isEmpty()) {
            return refused("NOTHING_PRODUCED", "plan " + planId + " changed no file, so there is nothing to commit");
        }
        Path top = Path.of(git(folder, "rev-parse", "--show-toplevel"));
        // 28h z120: the change set is what changed in the tree while the hire ran, which holds what hires beside it wrote. A commit takes only
        // what this hire and those under it are recorded as writing; another hire's file stays out.
        List<String> own = new ArrayList<>();
        Map<String, String> leftOut = new LinkedHashMap<>();
        // 28h-bugfixes H13 (b), F29: a file the tree shows changed while the hire ran and no call recorded (a hooked brain's own editor writes
        // without asking) is the plan's work and is committed with it, except one another running hire claims, which stays in that hire's lane (F28)
        List<String> fromCensus = new ArrayList<>();
        for (String file : files) {
            if (goneFromDiskAndHead(top, file)) {
                continue;
            }
            java.util.Set<String> writers = org.jawata.mcp.execution.WrittenFiles.shared().writersOf(top, file);
            List<String> others = writers.stream().filter(writer -> !HireRegistry.shared().isOfAccount(writer, planId)).toList();
            if (writers.isEmpty()) {
                Optional<String> holder = HireRegistry.shared().claimantOutside(top.resolve(file), planId);
                if (holder.isPresent()) {
                    leftOut.put(file, "claimed by " + holder.get());
                } else {
                    own.add(file);
                    fromCensus.add(file);
                }
            } else if (others.isEmpty()) {
                own.add(file);
            } else if (others.size() == writers.size()) {
                leftOut.put(file, "written by " + String.join(", ", others.stream().map(HireRegistry.shared()::labelOf).toList()));
            } else {
                Optional<String> working = others.stream().filter(HireRegistry.shared()::isRunningPlan).findFirst();
                if (working.isPresent()) {
                    return refused("WRITTEN_BY_ANOTHER_HIRE", file + " was also written by " + HireRegistry.shared().labelOf(working.get())
                        + ", which still runs, so nothing is committed; commit when it has ended");
                }
                own.add(file);
            }
        }
        if (own.isEmpty()) {
            return refused("NOTHING_PRODUCED", "no changed file is recorded as written by plan " + planId + " or a hire under it, so nothing is committed."
                + (leftOut.isEmpty() ? "" : " Written or claimed by other hires: " + leftOut + "."));
        }
        // 28h-bugfixes H27 (f), his rule: we do not commit files which do not compile, nor files that use a change another file holds uncommitted
        List<String> untracked = lines(git(top, "ls-files", "--others", "--exclude-standard"));
        List<String> changedOutside = new ArrayList<>(lines(git(top, "diff", "--name-only", "HEAD")));
        changedOutside.addAll(untracked);
        changedOutside.removeAll(own);
        Optional<CommitCompiles.Refusal> notCompiling = CommitCompiles.refusal(engineTools.get(), top, own, changedOutside,
            file -> untracked.contains(file) ? null : changedLines(git(top, "diff", "-U0", "HEAD", "--", file)));
        if (notCompiling.isPresent()) {
            return refused(notCompiling.get().code(), notCompiling.get().why());
        }
        List<String> add = new ArrayList<>(List.of("add", "--"));
        add.addAll(own);
        git(top, add.toArray(String[]::new));
        List<String> commit = new ArrayList<>(List.of("commit", "-q", "-m", message, "--"));
        commit.addAll(own);
        git(top, commit.toArray(String[]::new));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("commit", git(top, "rev-parse", "HEAD"));
        data.put("files", own);
        if (!leftOut.isEmpty()) {
            data.put("leftOut", leftOut);
        }
        if (!fromCensus.isEmpty()) {
            data.put("fromCensus", fromCensus);
        }
        return ToolResponse.success(data);
    }

    /**
     * Commits exactly the named files (28hb-218), whether or not a hire wrote them: no plan is read and no hire's checks are asked. Each entry
     * is an absolute path or a path from the repository's top folder. One path outside the repository, or one git shows no change for, refuses
     * the whole call.
     */
    private ToolResponse commitNamed(Path folder, JsonNode named, String message) throws IOException, InterruptedException {
        Optional<String> attributed = agentIn(message);
        if (attributed.isPresent()) {
            return refused("AGENT_ATTRIBUTION", "the message names an AI agent as co-author: " + attributed.get());
        }
        Optional<String> author = agentAuthor(folder);
        if (author.isPresent()) {
            return refused("AGENT_ATTRIBUTION", "the repository's configured author is an AI agent: " + author.get());
        }
        Path top = Path.of(git(folder, "rev-parse", "--show-toplevel"));
        List<String> own = new ArrayList<>();
        for (JsonNode entry : named) {
            Path resolved = top.resolve(entry.asText()).normalize();
            if (!resolved.startsWith(top)) {
                return refused("OUTSIDE_REPOSITORY", entry.asText() + " lies outside the repository " + top + ", so nothing is committed");
            }
            own.add(top.relativize(resolved).toString().replace('\\', '/'));
        }
        List<String> untracked = lines(git(top, "ls-files", "--others", "--exclude-standard"));
        List<String> changed = new ArrayList<>(lines(git(top, "diff", "--name-only", "HEAD")));
        changed.addAll(untracked);
        for (String file : own) {
            if (!changed.contains(file)) {
                return refused("NOT_A_CHANGE", file + " is not a change git knows (it is not modified, deleted or new and unignored), so nothing is committed");
            }
        }
        List<String> changedOutside = new ArrayList<>(changed);
        changedOutside.removeAll(own);
        Optional<CommitCompiles.Refusal> notCompiling = CommitCompiles.refusal(engineTools.get(), top, own, changedOutside,
            file -> untracked.contains(file) ? null : changedLines(git(top, "diff", "-U0", "HEAD", "--", file)));
        if (notCompiling.isPresent()) {
            return refused(notCompiling.get().code(), notCompiling.get().why());
        }
        List<String> add = new ArrayList<>(List.of("add", "--"));
        add.addAll(own);
        git(top, add.toArray(String[]::new));
        List<String> commit = new ArrayList<>(List.of("commit", "-q", "-m", message, "--"));
        commit.addAll(own);
        git(top, commit.toArray(String[]::new));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("commit", git(top, "rev-parse", "HEAD"));
        data.put("files", own);
        return ToolResponse.success(data);
    }

    /** A reported file that a discard removed is absent on disk and not in HEAD, so there is nothing to add or commit for it (28hb-65 M1). */
    private static boolean goneFromDiskAndHead(Path top, String file) throws IOException, InterruptedException {
        return !Files.exists(top.resolve(file)) && git(top, "ls-tree", "--name-only", "HEAD", "--", file).isBlank();
    }

    /**
     * The files a running pm is recorded as writing (28hb-55), as paths from the repository's top folder: only those that lie inside the
     * repository and differ from HEAD, whether modified or not yet tracked. A path outside the repository is dropped.
     */
    private static List<String> writtenAndChanged(Path folder, String planId) throws IOException, InterruptedException {
        Path top = Path.of(git(folder, "rev-parse", "--show-toplevel"));
        Path root = org.jawata.mcp.execution.OwnWrites.placeOf(top.toString());
        List<String> differing = new ArrayList<>(lines(git(top, "diff", "--name-only", "HEAD")));
        differing.addAll(lines(git(top, "ls-files", "--others", "--exclude-standard")));
        java.util.Set<String> changed = new java.util.LinkedHashSet<>();
        for (String written : org.jawata.mcp.execution.WrittenFiles.shared().writtenBy(planId)) {
            Path place = org.jawata.mcp.execution.OwnWrites.placeOf(top.resolve(written).toString());
            if (place.startsWith(root) && differing.contains(root.relativize(place).toString().replace('\\', '/'))) {
                changed.add(root.relativize(place).toString().replace('\\', '/'));
            }
        }
        // 28h-bugfixes 28hb-65: and the files a hire under it wrote, ended or running. Its chief engineers' accepted pieces sat uncommitted
        // because only the pm's own writes were read here, and only the pm commits; the loop in commit still leaves out a file another
        // account wrote, and refuses one a hire still running also wrote.
        // A file a hire under it is still writing waits for that hire's end, so a pm never commits work in progress.
        for (String file : differing) {
            java.util.Set<String> writers = org.jawata.mcp.execution.WrittenFiles.shared().writersOf(top, file);
            boolean ours = writers.stream().anyMatch(writer -> HireRegistry.shared().isOfAccount(writer, planId));
            boolean inProgress = writers.stream().anyMatch(writer -> !writer.equals(planId) && HireRegistry.shared().isRunningPlan(writer));
            if (ours && !inProgress) {
                changed.add(file);
            }
        }
        return new ArrayList<>(changed);
    }

    /** Why the gates a hire recorded do not show that a plan the ledger no longer holds passed its checks; empty when every recorded gate passed. */
    private static Optional<String> droppedPlanNotProven(String planId, JsonNode answer) {
        String head = "plan " + planId + " is no longer held by the ledger, so the gates its hire recorded are read: ";
        JsonNode gates = answer.path("gates");
        if (!gates.isArray() || gates.isEmpty()) {
            return Optional.of(head + "no recorded gate shows its checks passed");
        }
        for (JsonNode gate : gates) {
            String tool = gate.path("tool").asText();
            if (!gate.path("answered").asBoolean(false)) {
                return Optional.of(head + tool + " did not answer: " + gate.path("notAnsweredBecause").asText("no reason given"));
            }
            if (gate.path("errorCount").asInt() > 0) {
                return Optional.of(head + tool + " reported " + gate.path("errorCount").asInt() + " error(s)");
            }
        }
        return Optional.empty();
    }

    /** The first check that did not pass, as the hire's own record has it: its step, tool, arguments and why. */
    private static String lastFailure(PlanLedger.PlanView plan, int index, Optional<JsonNode> answer) {
        GatedStep step = plan.steps().get(index);
        String why = "it has not been run";
        for (JsonNode gate : answer.map(a -> a.path("gates")).orElse(com.fasterxml.jackson.databind.node.MissingNode.getInstance())) {
            if (!step.tool().equals(gate.path("tool").asText())) {
                continue;
            }
            if (!gate.path("answered").asBoolean(false)) {
                why = "it did not answer: " + gate.path("notAnsweredBecause").asText("no reason given");
            } else if (gate.path("errorCount").asInt() > 0) {
                why = "it reported " + gate.path("errorCount").asInt() + " error(s)";
            }
        }
        return "Check " + (index + 1) + ", " + step.tool() + " " + step.gateArguments() + ": " + why;
    }

    /** Runs the plan's open checks again, in order, and names each that still does not pass; none means the files as they stand pass them. */
    private List<String> stillFailing(PlanLedger.PlanView plan, int from) {
        org.jawata.mcp.engine.ToolCalls tools = engineTools.get();
        List<String> open = new ArrayList<>();
        for (int index = from; index < plan.steps().size(); index++) {
            GatedStep step = plan.steps().get(index);
            String name = "Check " + (index + 1) + ", " + step.tool() + " " + step.gateArguments() + ": ";
            if (tools == null || step.tool().startsWith(PlanLedger.ANSWER_GATE_PREFIX)) {
                open.add(name + "it cannot be run again here");
                continue;
            }
            org.jawata.mcp.step.GateOutcome outcome = new ToolGateRunner(tools).run(step);
            if (!outcome.succeeded()) {
                open.add(name + "re-run did not answer: " + outcome.notAnsweredBecause());
            } else if (outcome.errorCount() > 0) {
                open.add(name + "re-run reported " + outcome.errorCount() + " error(s)");
            }
        }
        return open;
    }

    private ToolResponse release(Path folder, JsonNode arguments) throws IOException, InterruptedException {
        String tag = arguments.path("tag").asText("");
        String notes = arguments.path("notes").asText("");
        if (tag.isBlank() || notes.isBlank()) {
            return ToolResponse.invalidParameter(tag.isBlank() ? "tag" : "notes", "a release needs a tag and its notes");
        }
        String caller = CallerIdentity.serving().map(CallerIdentity::id).orElse("");
        if (!PersonsWords.gaveTheReleaseWord(caller) && !PersonsWords.recordedWordFits(caller, tag)) {
            return refused("NO_RELEASE_WORD", "the person's last message is not the release order (\"/release\", or the word \"release\" alone, at most with \"please\", \"it\" or \"now\"): a release is his decision and is made only on his"
                + " word" + PersonsWords.lastSaid(caller).map(text -> " (his last message: \"" + clip(text) + "\")").orElse(" (no message of his is known)"));
        }
        String upstream = git(folder, "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}");
        List<String> attributed = unpushedAgentCommits(folder, upstream);
        if (!attributed.isEmpty()) {
            return refused("AGENT_ATTRIBUTION", "unpushed commits name an AI agent as author or co-author: " + attributed
                + "; they are not pushed, and rewriting them is the person's decision");
        }
        String remote = upstream.contains("/") ? upstream.substring(0, upstream.indexOf('/')) : "origin";
        git(folder, "push", "-q");
        git(folder, "tag", "-a", tag, "-m", notes);
        git(folder, "push", "-q", remote, tag);
        PersonsWords.consumeRecordedWord(caller);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pushed", git(folder, "rev-parse", "HEAD"));
        data.put("tag", tag);
        if (arguments.path("publish").asBoolean(true)) {
            data.put("published", run(folder, List.of(ghProgram, "release", "create", tag, "--title", tag, "--notes", notes, "--latest")));
        }
        return ToolResponse.success(data);
    }

    static List<String> unpushedAgentCommits(Path folder, String upstream) throws IOException, InterruptedException {
        String unpushed = git(folder, "log", upstream + "..HEAD", "--format=%H%x1f%an <%ae>%x1f%B%x1e");
        List<String> attributed = new ArrayList<>();
        for (String entry : unpushed.split("\u001e")) {
            String[] parts = entry.strip().split("\u001f", 3);
            if (parts.length < 3) {
                continue;
            }
            boolean byAgent = AGENT.matcher(parts[1].toLowerCase(Locale.ROOT)).find() || agentIn(parts[2]).isPresent();
            if (byAgent) {
                attributed.add(parts[0].substring(0, Math.min(12, parts[0].length())));
            }
        }
        return attributed;
    }

    /** The co-author line naming an AI agent, if the message holds one. */
    static Optional<String> agentIn(String message) {
        var lines = CO_AUTHOR.matcher(message);
        while (lines.find()) {
            if (AGENT.matcher(lines.group(1).toLowerCase(Locale.ROOT)).find()) {
                return Optional.of(lines.group(1).strip());
            }
        }
        return Optional.empty();
    }

    static Optional<String> agentAuthor(Path folder) throws IOException, InterruptedException {
        String who = git(folder, "var", "GIT_AUTHOR_IDENT");
        return AGENT.matcher(who.toLowerCase(Locale.ROOT)).find() ? Optional.of(who) : Optional.empty();
    }

    /** The non-blank lines of a git answer. */
    static List<String> lines(String text) {
        return text.lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
    }

    /** The lines a zero-context diff changes in the new text, as zero-based {first, last} pairs; a pure deletion marks the line it follows. */
    static List<int[]> changedLines(String diff) {
        List<int[]> ranges = new ArrayList<>();
        java.util.regex.Matcher hunk = java.util.regex.Pattern.compile("(?m)^@@ -\\d+(?:,\\d+)? \\+(\\d+)(?:,(\\d+))? @@").matcher(diff);
        while (hunk.find()) {
            int start = Integer.parseInt(hunk.group(1));
            int count = hunk.group(2) == null ? 1 : Integer.parseInt(hunk.group(2));
            int first = Math.max(0, start - 1);
            ranges.add(new int[] {first, count == 0 ? first : first + count - 1});
        }
        return ranges;
    }

    static ToolResponse refused(String code, String why) {
        return ToolResponse.error(code, why, "Nothing was committed, pushed or tagged.");
    }

    private static String clip(String text) {
        String line = text.strip().replace('\n', ' ');
        return line.length() > 120 ? line.substring(0, 120) + "…" : line;
    }

    static String git(Path folder, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", folder.toString()));
        line.addAll(List.of(command));
        return run(folder, line);
    }

    static String run(Path folder, List<String> command) throws IOException, InterruptedException {
        // the host's process boundary starts every program the engine runs (HostBoundaryRulesTest)
        HostProcessOutcome ran = HostProcesses.system().run(HostCommand.of(command).in(folder).waitingAtMost(Duration.ofSeconds(SECONDS)));
        String text = ran.output().strip();
        if (ran instanceof HostProcessOutcome.TimedOut) {
            throw new IOException(String.join(" ", command) + " did not end within " + SECONDS + " s");
        }
        if (!ran.succeeded()) {
            throw new IOException(String.join(" ", command) + " failed (" + ran.describe() + "): " + text);
        }
        return text;
    }
}
