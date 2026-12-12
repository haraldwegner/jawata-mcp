package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.jawata.core.host.HostCommand;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i step 1.9 I5a: the job runner says whether a suite is running among the jobs started through it, so a second suite can be refused while
 * one runs. A job is a suite when {@code TestCommands.runsMoreThanOneTest} says its command is, judged once when it is started; it counts
 * only while it runs. Each test holds its own {@link ShellJobs}, so a job another test left on the shared registry cannot change the answer.
 */
class ShellToolSuiteRunningTest {

    private static final String OWNER = "i5a-owner";

    @TempDir
    Path folder;

    private ShellJobs jobs;
    private final List<String> started = new ArrayList<>();

    @BeforeEach
    void setUp() {
        Assumptions.assumeFalse(org.jawata.core.host.HostOS.current().isWindows(), "the stub is a POSIX script: the fixture is a POSIX shell script");
        jobs = new ShellJobs();
    }

    @AfterEach
    void stopWhatRuns() throws InterruptedException {
        for (String jobId : started) {
            jobs.stop(jobId, OWNER);
        }
    }

    /** A stand-in for the repository's release gate: a script of that name that sleeps, started through the job runner as the shell would. */
    private String startSuite(int seconds) throws IOException {
        Path script = folder.resolve("release-gate.sh");
        Files.writeString(script, "#!/bin/bash\nsleep " + seconds + "\n");
        return start(script.toString(), List.of("bash", script.toString()));
    }

    private String startNonSuite(int seconds) throws IOException {
        String command = "sleep " + seconds;
        return start(command, List.of("bash", "-c", command));
    }

    private String start(String commandText, List<String> argv) throws IOException {
        String jobId = jobs.start(HostCommand.of(argv).in(folder), commandText, OWNER, Duration.ofSeconds(60)).jobId();
        started.add(jobId);
        return jobId;
    }

    @Test
    @DisplayName("I5a (1): with no job started, no suite is running")
    void noJobIsNoSuite() {
        assertFalse(jobs.suiteJobRunning());
    }

    @Test
    @DisplayName("I5a (2): while a job whose command is a suite runs, a suite is running")
    void aRunningSuiteJobCounts() throws IOException {
        startSuite(5);

        assertTrue(jobs.suiteJobRunning());
    }

    @Test
    @DisplayName("I5a (3): while only a job that is not a suite runs, no suite is running")
    void aRunningNonSuiteJobDoesNotCount() throws IOException {
        startNonSuite(5);

        assertFalse(jobs.suiteJobRunning());
    }

    @Test
    @DisplayName("I5a (4): once the suite job has ended, no suite is running again")
    void anEndedSuiteJobNoLongerCounts() throws Exception {
        String jobId = startSuite(1);

        ShellJobs.Status ended = jobs.await(jobId, OWNER, 20).orElseThrow();

        assertTrue(!"running".equals(ended.state()), "CONTROL: the stand-in suite did not end within 20 s: " + ended.state());
        assertFalse(jobs.suiteJobRunning());
    }

    @Test
    @DisplayName("I5a (5): a suite job and a job that is not one running together: a suite is running")
    void aSuiteAmongOtherJobsCounts() throws IOException {
        startNonSuite(5);
        startSuite(5);

        assertTrue(jobs.suiteJobRunning());
    }
}
