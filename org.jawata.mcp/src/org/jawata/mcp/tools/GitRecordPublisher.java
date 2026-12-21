package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.RecordPublisher;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The git adapter of the project record's port (28i 1.3, part B2b): commits the record file alone, through the git tool's own commit of named
 * files, and pushes the current branch to its upstream through {@link GitRemote}, never forced.
 */
public final class GitRecordPublisher implements RecordPublisher {

    /** The push the publisher makes; {@link GitRemote#push} unless a test hands in a recording one. */
    @FunctionalInterface
    interface Push {
        ToolResponse push(Path folder, JsonNode arguments) throws IOException, InterruptedException;
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private final GitTool git;
    private final Push push;

    GitRecordPublisher(GitTool git, Push push) {
        this.git = git;
        this.push = push;
    }

    /**
     * The publisher for a plans folder: present when the folder is inside a git work tree.
     *
     * @param folder the plans folder the host handed over
     * @param plans  the ledger the engine's git tool is built over
     * @return the publisher, or empty when the folder is no git work tree
     */
    public static Optional<RecordPublisher> over(Path folder, PlanLedger plans) {
        try {
            if (!"true".equals(GitTool.git(folder, "rev-parse", "--is-inside-work-tree"))) {
                return Optional.empty();
            }
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        return Optional.of(new GitRecordPublisher(new GitTool(plans), new GitRemote("gh")::push));
    }

    /**
     * Commits the record file alone and pushes the current branch to its upstream. Commits left unpushed by an earlier refusal go with this
     * push. A refused push keeps the commit; a file outside a git work tree, or a commit that fails, publishes nothing.
     */
    @Override
    public PushState publish(Path recordFile, String message) {
        String commit = "";
        try {
            Path real = recordFile.toRealPath();
            Path folder = real.getParent();
            GitTool.git(folder, "rev-parse", "--show-toplevel");
            ToolResponse committed = git.commitNamed(folder, JSON.createArrayNode().add(real.toString()), message);
            if (!committed.isSuccess()) {
                return new PushState(NOT_PUBLISHED, committed.getError().getMessage(), "");
            }
            commit = GitTool.git(folder, "rev-parse", "HEAD");
            return pushTheCommit(folder, commit);
        } catch (IOException e) {
            return new PushState(commit.isEmpty() ? NOT_PUBLISHED : PUSH_REFUSED, e.getMessage(), commit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new PushState(commit.isEmpty() ? NOT_PUBLISHED : PUSH_REFUSED, "interrupted", commit);
        }
    }

    /**
     * Pushes the commits the record file's repository already holds, once more, and does nothing else: no commit, no other git action of the
     * engine. The push is the one of {@link #publish}; a folder that is no git work tree publishes nothing.
     */
    @Override
    public PushState pushAgain(Path recordFile) {
        String commit = "";
        try {
            Path folder = recordFile.toRealPath().getParent();
            commit = GitTool.git(folder, "rev-parse", "HEAD");
            return pushTheCommit(folder, commit);
        } catch (IOException e) {
            return new PushState(commit.isEmpty() ? NOT_PUBLISHED : PUSH_REFUSED, e.getMessage(), commit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new PushState(commit.isEmpty() ? NOT_PUBLISHED : PUSH_REFUSED, "interrupted", commit);
        }
    }

    /** The one push of the publisher: pushes the folder's current branch and answers {@code pushed}, or the refusal with git's own reason and the commit. */
    private PushState pushTheCommit(Path folder, String commit) throws IOException, InterruptedException {
        ToolResponse pushed = push.push(folder, JSON.createObjectNode());
        if (!pushed.isSuccess()) {
            return new PushState(PUSH_REFUSED, pushed.getError().getMessage(), commit);
        }
        return new PushState(PUSHED, "", commit);
    }
}
