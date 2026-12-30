package org.jawata.mcp.learn;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The version of a stage's commits (28i R1.1 P107a): the head of the stage's repository, or one SHA-256 over the heads of several. The lock of a
 * checkpoint and the audit order both read the version here, so the version a checkpoint audit must have seen and the version an audit order hands
 * to the auditor cannot disagree.
 */
public final class StageHeads {

    /** The time git may take to answer for one folder. */
    private static final long TIMEOUT_SECONDS = 10;

    private StageHeads() {
    }

    /**
     * The version of the commits of the repositories.
     *
     * @param repositories the folders of the stage's repositories, in order
     * @return the head for one repository, the SHA-256 (lowercase hex) of the heads each followed by a newline for several, and the empty string
     *         for none or when any head cannot be read
     */
    public static String versionOf(List<String> repositories) {
        if (repositories == null || repositories.isEmpty()) {
            return "";
        }
        List<String> heads = new ArrayList<>();
        for (String folder : repositories) {
            String head = headOf(folder);
            if (head.isEmpty()) {
                return "";
            }
            heads.add(head);
        }
        if (heads.size() == 1) {
            return heads.get(0);
        }
        StringBuilder joined = new StringBuilder();
        for (String head : heads) {
            joined.append(head).append('\n');
        }
        return PlanRecordFile.sha256Hex(joined.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The first commit of the repository the document lies in whose change adds the line that carries the words: the oldest commit {@code git log
     * --reverse -S<words> -- <file>} lists, run in the document's folder, so a later edit of the document never moves it. A sign-off whose line is
     * not committed yet has none.
     *
     * @param document the path of the document the line stands in
     * @param words    the words of the sign-off line (blank words name no line)
     * @return the commit, or the empty string when the words are blank, the document lies in no repository, git cannot answer or no commit holds the line
     */
    public static String firstCommitHolding(String document, String words) {
        String line = words == null ? "" : words.strip();
        if (document == null || document.isBlank() || line.isEmpty()) {
            return "";
        }
        java.nio.file.Path file = java.nio.file.Path.of(document);
        java.nio.file.Path folder = file.getParent();
        if (folder == null) {
            return "";
        }
        try {
            org.jawata.core.host.HostProcessOutcome ran = org.jawata.core.host.HostProcesses.system().run(
                org.jawata.core.host.HostCommand.of("git", "-C", folder.toString(), "log", "--reverse", "--format=%H", "-S" + line, "--",
                    file.getFileName().toString()).withSeparateStderr().waitingAtMost(java.time.Duration.ofSeconds(TIMEOUT_SECONDS)));
            if (!ran.succeeded()) {
                return "";
            }
            String commits = ran.output().trim();
            int end = commits.indexOf('\n');
            return (end < 0 ? commits : commits.substring(0, end)).trim();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    /** The line {@code git -C folder rev-parse HEAD} prints, trimmed; the empty string when git cannot run, fails, times out or prints nothing. */
    private static String headOf(String folder) {
        if (folder == null || folder.isBlank()) {
            return "";
        }
        // the one launch boundary (HostBoundaryRulesTest): stdout kept apart from stderr, so the head is the only text read
        try {
            org.jawata.core.host.HostProcessOutcome ran = org.jawata.core.host.HostProcesses.system().run(
                org.jawata.core.host.HostCommand.of("git", "-C", folder, "rev-parse", "HEAD").withSeparateStderr()
                    .waitingAtMost(java.time.Duration.ofSeconds(TIMEOUT_SECONDS)));
            return ran.succeeded() ? ran.output().trim() : "";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "";
        }
    }
}
