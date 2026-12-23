package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/**
 * One release of one repository, asked in three steps by {@link PublishTool#release}: {@link #of} reads the repository's HEAD, {@link #refusal}
 * answers why the release is refused (the release order, the held HEAD error, the unpushed agent commits), and {@link #publish} pushes the
 * branch, makes the annotated tag, pushes it, marks the order's repository published and publishes the GitHub release through gh.
 *
 * @param folder    the repository, or a folder inside it
 * @param tag       the tag to make
 * @param notes     the release notes, also the tag's message
 * @param head      the HEAD commit, or empty when HEAD cannot be read
 * @param headError the IOException that HEAD's read caught, or null when HEAD was read
 */
record ReleaseCandidate(Path folder, String tag, String notes, String head, IOException headError) {

    /** The repository that publishes the engine: a repository whose build/engine.pin names an engine version is released only when that release is there. */
    static final String ENGINE_HOME = "haraldwegner/jawata-mcp";

    /**
     * The suffix of the asset the engine's release must carry for a repository that pins it: the linux-x64 download, which the release
     * workflow names jawata-$TAG-linux-x64.tar.gz (release.yml:198-199); the arm64 copy does not end that way.
     */
    static final String ENGINE_DOWNLOAD_SUFFIX = "-linux-x64.tar.gz";

    /**
     * Reads the repository's HEAD. A folder with no commit keeps its error: the order's refusals still come first, and only a release that would
     * reach the gate check throws it.
     */
    static ReleaseCandidate of(Path folder, String tag, String notes) throws InterruptedException {
        String head = "";
        IOException noHead = null;
        try {
            head = GitTool.git(folder, "rev-parse", "HEAD");
        } catch (IOException unreadable) {
            noHead = unreadable;
        }
        return new ReleaseCandidate(folder, tag, notes, head, noHead);
    }

    /** The upstream branch of the repository's current branch, read each time it is asked. */
    String upstream() throws IOException, InterruptedException {
        return GitTool.git(folder, "rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}");
    }

    /**
     * The refusal of this release, or nothing when it may go on: the order's refusal first (with the prefix rule), then the held HEAD error when
     * the refusal is none or NO_GATE_RUN, then TAG_EXISTS when the tag already exists in this clone, then ENGINE_DOWNLOAD when build/engine.pin
     * names an engine release that gh cannot look up (ENGINE_LOOKUP_FAILED) or that carries no asset whose name ends in -linux-x64.tar.gz (ENGINE_DOWNLOAD), then the agent attribution of the unpushed commits, then the credit lines of the
     * prose files the release adds, then the credit line of the release notes.
     * @param remote the remote whose gh reads the engine release that build/engine.pin names
     */
    Optional<ToolResponse> refusal(ProjectRecord orderOf, GitRemote remote) throws IOException, InterruptedException {
        String repository = repository();
        Optional<ReleaseOrder.Refusal> refusal = orderOf == null
            ? Optional.of(new ReleaseOrder.Refusal("NO_RELEASE_WORD", ProjectRecord.NONE_HELD))
            : orderOf.releaseRefusal(repository, head, tag);
        if (headError != null && refusal.map(found -> found.code().equals("NO_GATE_RUN")).orElse(true)) {
            throw headError;
        }
        if (refusal.isPresent()) {
            ReleaseOrder.Refusal refused = refusal.get();
            boolean aboutTheOrder = refused.code().equals("NO_RELEASE_WORD") && refused.text().startsWith(ReleaseOrder.NEEDED);
            return Optional.of(GitTool.refused(refused.code(), aboutTheOrder
                ? "a release is the person's decision and is made only on his release order, which a typed word alone does not give: " + refused.text()
                : refused.text()));
        }
        if (tagExists()) {
            return Optional.of(GitTool.refused("TAG_EXISTS", "tag " + tag + " exists in this clone; it was not pushed. If no release of it was published, delete it with `git tag -d " + tag + "` and release again"));
        }
        Optional<String> pin = enginePin();
        if (pin.isPresent()) {
            if (pin.get().isEmpty()) {
                return Optional.of(GitTool.refused("ENGINE_DOWNLOAD", "build/engine.pin holds no engine version"));
            }
            boolean downloadFound;
            try {
                downloadFound = engineReleaseHasDownload(remote, pin.get());
            } catch (IOException lookupFailed) {
                return Optional.of(GitTool.refused("ENGINE_LOOKUP_FAILED", "the engine release v" + pin.get() + " could not be looked up: "
                    + lookupFailed.getMessage() + "; the engine's Release run may not have cut it yet"));
            }
            if (!downloadFound) {
                return Optional.of(GitTool.refused("ENGINE_DOWNLOAD", "the engine release v" + pin.get() + " carries no linux-x64 download: wait until the engine's Release run attached it (`git ci_runs` on the engine's release commit), then release again"));
            }
        }
        List<String> attributed = GitTool.unpushedAgentCommits(folder, upstream());
        if (!attributed.isEmpty()) {
            return Optional.of(GitTool.refused("AGENT_ATTRIBUTION", "unpushed commits name an AI agent as author, committer or co-author: " + attributed
                + "; they are not pushed, and rewriting them is the person's decision"));
        }
        List<String> credits = GitTool.agentCreditsInProse(folder, upstream());
        if (!credits.isEmpty()) {
            return Optional.of(GitTool.refused("AGENT_ATTRIBUTION", "credit lines naming an AI agent in files this release adds: " + credits
                + "; nothing was pushed; the release order stays open and the release goes on once they are scrubbed"));
        }
        Optional<String> notesCredit = GitTool.agentCreditIn(notes);
        if (notesCredit.isPresent()) {
            return Optional.of(GitTool.refused("AGENT_ATTRIBUTION", "a credit line naming an AI agent in the release notes: " + notesCredit.get()
                + "; nothing was pushed; the release order stays open and the release goes on once it is scrubbed"));
        }
        return Optional.empty();
    }

    /**
     * Publishes the release: push the branch, make the annotated tag, push the tag, mark the order's repository published, then publish the
     * GitHub release through gh when asked. The refusal must have been asked and found none before this is called.
     */
    ToolResponse publish(ProjectRecord orderOf, GitRemote remote, boolean publishToGitHub) throws IOException, InterruptedException {
        GitTool.git(folder, "tag", "-a", tag, "-m", notes);
        ToolResponse pushed;
        try {
            pushed = remote.push(folder, JsonNodeFactory.instance.objectNode());
        } catch (IOException | InterruptedException | RuntimeException failed) {
            deleteTag();
            throw failed;
        }
        if (!pushed.isSuccess()) {
            deleteTag();
            return pushed;
        }
        remote.pushTag(folder, tag);
        orderOf.repositoryPublished(repository());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("pushed", GitTool.git(folder, "rev-parse", "HEAD"));
        data.put("tag", tag);
        if (publishToGitHub) {
            data.put("published", GitTool.run(folder, List.of(remote.ghProgram, "release", "create", tag, "--title", tag, "--notes", notes, "--latest")));
        }
        return ToolResponse.success(data);
    }

    /**
     * Whether the tag already exists in this clone: {@code rev-parse --verify} of the exact ref, so a tag whose name only starts with this one does
     * not match. Read through the host's process boundary, because GitTool's run throws on every non-zero exit, which a missing tag is.
     */
    boolean tagExists() throws IOException, InterruptedException {
        HostProcessOutcome ran = HostProcesses.system().run(HostCommand.of(List.of("git", "-C", folder.toString(), "rev-parse", "-q", "--verify",
            "refs/tags/" + tag)).in(folder).waitingAtMost(Duration.ofSeconds(120)));
        if (ran instanceof HostProcessOutcome.TimedOut) {
            throw new IOException("git rev-parse of tag " + tag + " did not end within 120 s");
        }
        return ran.succeeded();
    }

    /** Deletes the local tag this release made; a failed deletion does not replace the answer that refused the release. */
    private void deleteTag() {
        try {
            GitTool.git(folder, "tag", "-d", tag);
        } catch (IOException ignored) {
            // the refusal or exception that calls this is the answer
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** The engine version build/engine.pin holds, stripped: empty when the file holds no version, and nothing when the folder has no pin file. */
    Optional<String> enginePin() throws IOException {
        java.nio.file.Path pin = folder.resolve("build").resolve("engine.pin");
        if (!java.nio.file.Files.exists(pin)) {
            return Optional.empty();
        }
        return Optional.of(java.nio.file.Files.readString(pin).strip());
    }

    /**
     * Whether the engine release of that version carries an asset whose name ends in {@link #ENGINE_DOWNLOAD_SUFFIX}. A lookup that fails
     * (gh cannot find or read the release) is not an answer about the assets: the IOException propagates, and the refusal names it as
     * ENGINE_LOOKUP_FAILED.
     */
    boolean engineReleaseHasDownload(GitRemote remote, String version) throws IOException, InterruptedException {
        com.fasterxml.jackson.databind.JsonNode release = remote.release(folder, ENGINE_HOME, "v" + version);
        for (com.fasterxml.jackson.databind.JsonNode asset : release.path("assets")) {
            if (asset.path("name").asText().endsWith(ENGINE_DOWNLOAD_SUFFIX)) {
                return true;
            }
        }
        return false;
    }

    private String repository() {
        return folder.toAbsolutePath().normalize().toString();
    }
}
