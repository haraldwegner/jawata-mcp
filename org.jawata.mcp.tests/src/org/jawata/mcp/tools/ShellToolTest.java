package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z31: a hired worker does not run a shell itself. It hands the command to jawata, which runs it, so jawata sees who runs what: the leads
 * have no shell, and a command that runs more than a single test is the test staff's.
 */
class ShellToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().startsWith("windows");
    /** The system property naming the folder where each hire's log of its commands is kept. */
    static final String HIRE_LOG_PROPERTY = "jawata.hire.shell.log";

    @TempDir
    Path dir;

    private final CountDownLatch end = new CountDownLatch(1);
    private final List<Thread> held = new ArrayList<>();

    @AfterEach
    void endTheHires() throws InterruptedException {
        end.countDown();
        for (Thread thread : held) {
            thread.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z31: a hired worker's command is written to the log of its own hire, with its command, its exit code and its time")
    void aHiredWorkersCommandIsLoggedUnderItsHire(@org.junit.jupiter.api.io.TempDir Path logs) throws Exception {
        running("developer", "plan-z31-logged");
        String before = System.getProperty(HIRE_LOG_PROPERTY);
        System.setProperty(HIRE_LOG_PROPERTY, logs.toString());
        ToolResponse answer;
        try {
            answer = CallerIdentity.supplied("plan-z31-logged").speaking(
                () -> new ShellTool(() -> java.util.OptionalLong.empty(), java.util.Map.of()).execute(command("exit 3")));
        } finally {
            if (before == null) {
                System.clearProperty(HIRE_LOG_PROPERTY);
            } else {
                System.setProperty(HIRE_LOG_PROPERTY, before);
            }
        }

        java.nio.file.Path log = logs.resolve("plan-z31-logged.log");
        assertEquals(Integer.valueOf(3), field(answer, "exitCode"));
        assertTrue(java.nio.file.Files.exists(log), "the hire has no log of its own in " + logs);
        String text = java.nio.file.Files.readString(log);
        assertTrue(text.contains("command=exit 3"), text);
        assertTrue(text.contains("exit=3"), text);
        assertTrue(text.contains("seconds="), text);
    }

    private ObjectNode command(String line) {
        return JSON.createObjectNode().put("command", line).put("folder", dir.toString());
    }

    private static ToolResponse asCaller(String callerId, ObjectNode args) {
        return CallerIdentity.supplied(callerId).speaking(() -> new ShellTool().execute(args));
    }

    private static Object field(ToolResponse response, String name) {
        return response.getData() instanceof Map<?, ?> data ? data.get(name) : null;
    }

    private static String code(ToolResponse response) {
        return response.isSuccess() ? "success" : response.getError().getCode();
    }

    /** A hire of this seat the registry holds as running, with this plan id, until the test ends. */
    private void running(String seat, String planId) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "z31 " + planId, "", "", Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        held.add(thread);
        thread.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the " + seat + " hire did not register as running");
    }

    @Test
    @DisplayName("28h z31: the command runs in the folder and its exit code and output are answered, a failing command too")
    void aCommandRunsInItsFolder() throws Exception {
        java.nio.file.Files.writeString(dir.resolve("z31-marker.txt"), "x");

        ToolResponse listed = new ShellTool().execute(command(WINDOWS ? "dir /b" : "ls"));
        ToolResponse failed = new ShellTool().execute(command("exit 3"));

        assertAll(
            () -> assertEquals("success", code(listed)),
            () -> assertTrue(String.valueOf(field(listed, "output")).contains("z31-marker.txt"), "not run in the folder: " + field(listed, "output")),
            () -> assertEquals(Integer.valueOf(0), field(listed, "exitCode")),
            () -> assertEquals("success", code(failed), "a command that ends non-zero is an answer, not a fault of the tool"),
            () -> assertEquals(Integer.valueOf(3), field(failed, "exitCode")));
    }

    @Test
    @DisplayName("28h z31: a command past its time limit is ended and said so; a missing folder and a missing command are refused")
    void aSlowCommandAndBadArgumentsAreRefused() {
        ToolResponse slow = new ShellTool().execute(command(WINDOWS ? "ping -n 20 127.0.0.1 >nul" : "sleep 20").put("timeoutSeconds", 1));
        ToolResponse noFolder = new ShellTool().execute(JSON.createObjectNode().put("command", "ls").put("folder", dir.resolve("none").toString()));
        ToolResponse noCommand = new ShellTool().execute(JSON.createObjectNode().put("folder", dir.toString()));

        assertAll(
            () -> assertEquals("TIMEOUT", code(slow)),
            () -> assertFalse(noFolder.isSuccess(), "a folder that is not there was accepted"),
            () -> assertFalse(noCommand.isSuccess(), "a call with no command was accepted"),
            () -> assertTrue(new ShellTool().changesCode(), "a shell can write, so a read-only seat must not be offered it"));
    }

    @Test
    @DisplayName("28h z31: main and the leads have no shell; a worker has one, and a caller the engine does not know is not refused")
    void theLeadsHaveNoShell() throws Exception {
        running("pm", "plan-z31-pm");
        running("chief-engineer", "plan-z31-chief");
        running("test-manager", "plan-z31-manager");
        running("developer", "plan-z31-developer");

        ToolResponse pm = asCaller("plan-z31-pm", command("echo hi"));
        ToolResponse chief = asCaller("plan-z31-chief", command("echo hi"));
        ToolResponse manager = asCaller("plan-z31-manager", command("echo hi"));
        ToolResponse developer = asCaller("plan-z31-developer", command("echo hi"));
        ToolResponse stranger = asCaller("z31-nobody-registered", command("echo hi"));

        assertAll(
            () -> assertEquals("SHELL_NOT_ALLOWED", code(pm)),
            () -> assertEquals("SHELL_NOT_ALLOWED", code(chief)),
            () -> assertEquals("SHELL_NOT_ALLOWED", code(manager)),
            () -> assertEquals("success", code(developer)),
            () -> assertEquals("success", code(stranger)));
    }

    @Test
    @DisplayName("28h z31: a hired worker's text search over Java is refused as in its own shell; a declared one runs, and a caller nobody knows is left alone")
    void aTextSearchOverJavaIsRefused() throws Exception {
        running("developer", "plan-z31j-developer");

        ToolResponse search = asCaller("plan-z31j-developer", command("grep -n foo Foo.java"));
        ToolResponse declared = asCaller("plan-z31j-developer", command("grep -n foo Foo.java # jawata-fallback: a comment line"));
        ToolResponse stranger = asCaller("z31j-nobody-registered", command("grep -n foo Foo.java"));

        assertAll(
            () -> assertEquals("JAVA_BY_JAWATA", code(search)),
            () -> assertEquals("success", code(declared)),
            () -> assertEquals("success", code(stranger)));
    }

    @Test
    @DisplayName("28h z31 piece 4: a hired worker's command that writes a Java file is refused unless it carries jawata-author:; other writes run")
    void aWriteToJavaIsRefused() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(WINDOWS, "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        running("developer", "plan-z31a-developer");

        ToolResponse redirect = asCaller("plan-z31a-developer", command("echo x > Foo.java"));
        ToolResponse script = asCaller("plan-z31a-developer", command("python3 -c \"open('Foo.java','w')\""));
        ToolResponse inPlace = asCaller("plan-z31a-developer", command("sed -i s/a/b/ Foo.java"));
        ToolResponse copy = asCaller("plan-z31a-developer", command("cp notes.txt Foo.java"));
        ToolResponse read = asCaller("plan-z31a-developer", command("echo x > Foo.java # jawata-fallback: a read is not a write"));
        ToolResponse declared = asCaller("plan-z31a-developer", command("echo x > Foo.java # jawata-author: no tool writes this file"));
        ToolResponse text = asCaller("plan-z31a-developer", command("echo x > notes.txt"));
        ToolResponse looked = asCaller("plan-z31a-developer", command("ls Foo.java"));
        ToolResponse stranger = asCaller("z31a-nobody-registered", command("echo x > Foo.java"));

        assertAll(
            () -> assertEquals("JAVA_BY_JAWATA", code(redirect)),
            () -> assertEquals("JAVA_BY_JAWATA", code(script)),
            () -> assertEquals("JAVA_BY_JAWATA", code(inPlace)),
            () -> assertEquals("JAVA_BY_JAWATA", code(copy)),
            () -> assertEquals("JAVA_BY_JAWATA", code(read), "the read declaration does not open a write"),
            () -> assertEquals("success", code(declared)),
            () -> assertEquals("success", code(text)),
            () -> assertEquals("success", code(looked)),
            () -> assertEquals("success", code(stranger)));
    }

    @Test
    @DisplayName("28h z216: a hired worker's git commit or push in the shell is refused, however it is wrapped; other git commands run")
    void gitCommitAndPushAreRefused() throws Exception {
        running("developer", "plan-z216-developer");
        running("tester", "plan-z216-tester");

        ToolResponse commit = asCaller("plan-z216-developer", command("git commit -am done"));
        ToolResponse push = asCaller("plan-z216-tester", command("git push origin main"));
        ToolResponse elsewhere = asCaller("plan-z216-developer", command("git -C /tmp -c user.name=x commit -m done"));
        ToolResponse chained = asCaller("plan-z216-developer", command("git add -A && git commit -m done"));
        ToolResponse wrapped = asCaller("plan-z216-developer", command("bash -c 'git push'"));
        ToolResponse status = asCaller("plan-z216-developer", command("git status"));
        ToolResponse mentioned = asCaller("plan-z216-developer", command("echo git commit"));
        ToolResponse searched = asCaller("plan-z216-developer", command("git log --grep push"));
        ToolResponse stranger = asCaller("z216-nobody-registered", command("git push"));

        assertAll(
            () -> assertEquals("GIT_BY_JAWATA", code(commit)),
            () -> assertEquals("GIT_BY_JAWATA", code(push)),
            () -> assertEquals("GIT_BY_JAWATA", code(elsewhere)),
            () -> assertEquals("GIT_BY_JAWATA", code(chained)),
            () -> assertEquals("GIT_BY_JAWATA", code(wrapped)),
            () -> assertEquals("success", code(status)),
            () -> assertEquals("success", code(mentioned)),
            () -> assertEquals("success", code(searched)),
            () -> assertEquals("success", code(stranger)));
    }

    @Test
    @DisplayName("28hb-84 (K27): a hired worker's git command that puts files back or takes them away is refused; one that only looks is not")
    void whatPutsEveryonesWorkBackIsRefusedInAWorkersShell() throws Exception {
        running("developer", "plan-k27-developer");

        ToolResponse stash = asCaller("plan-k27-developer", command("git stash"));
        ToolResponse checkout = asCaller("plan-k27-developer", command("git checkout -- ."));
        ToolResponse hard = asCaller("plan-k27-developer", command("git status && git reset --hard"));
        ToolResponse clean = asCaller("plan-k27-developer", command("bash -c 'git clean -fd'"));
        ToolResponse dryRun = asCaller("plan-k27-developer", command("git clean -n"));
        ToolResponse listed = asCaller("plan-k27-developer", command("git stash list"));

        assertAll(
            () -> assertEquals("GIT_BY_JAWATA", code(stash)),
            () -> assertTrue(stash.getError().getMessage().contains("discard"), stash.getError().getMessage()),
            () -> assertEquals("GIT_BY_JAWATA", code(checkout)),
            () -> assertEquals("GIT_BY_JAWATA", code(hard)),
            () -> assertEquals("GIT_BY_JAWATA", code(clean)),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(dryRun))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(listed))));
    }

    @Test
    @DisplayName("28hb-2: a hired worker's gh release create, upload, edit or delete in the shell is refused, however it is wrapped")
    void aGhReleaseThatPublishesIsRefusedInAWorkersShell() throws Exception {
        running("developer", "plan-28hb2-developer");

        ToolResponse create = asCaller("plan-28hb2-developer", command("gh release create v1 --notes x"));
        ToolResponse upload = asCaller("plan-28hb2-developer", command("gh release upload v1 a.zip"));
        ToolResponse edit = asCaller("plan-28hb2-developer", command("gh release edit v1 --draft=false"));
        ToolResponse delete = asCaller("plan-28hb2-developer", command("gh release delete v1"));
        ToolResponse repo = asCaller("plan-28hb2-developer", command("gh -R org/repo release create v1"));
        ToolResponse wrapped = asCaller("plan-28hb2-developer", command("bash -c \"gh release create v1\""));

        assertAll(
            () -> assertEquals("GIT_BY_JAWATA", code(create)),
            () -> assertTrue(create.getError().getMessage().contains("gh release")),
            () -> assertEquals("GIT_BY_JAWATA", code(upload)),
            () -> assertTrue(upload.getError().getMessage().contains("gh release")),
            () -> assertEquals("GIT_BY_JAWATA", code(edit)),
            () -> assertTrue(edit.getError().getMessage().contains("gh release")),
            () -> assertEquals("GIT_BY_JAWATA", code(delete)),
            () -> assertTrue(delete.getError().getMessage().contains("gh release")),
            () -> assertEquals("GIT_BY_JAWATA", code(repo)),
            () -> assertTrue(repo.getError().getMessage().contains("gh release")),
            () -> assertEquals("GIT_BY_JAWATA", code(wrapped)),
            () -> assertTrue(wrapped.getError().getMessage().contains("gh release")));
    }

    @Test
    @DisplayName("28hb-2: a hired worker's gh commands that only read, such as gh release list, view and gh pr list, are not refused")
    void aGhCommandThatOnlyReadsIsNotRefused() throws Exception {
        running("developer", "plan-28hb2-reader");

        ToolResponse list = asCaller("plan-28hb2-reader", command("gh release list"));
        ToolResponse view = asCaller("plan-28hb2-reader", command("gh release view v1"));
        ToolResponse pr = asCaller("plan-28hb2-reader", command("gh pr list"));

        assertAll(
            () -> assertFalse("GIT_BY_JAWATA".equals(code(list))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(view))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(pr))));
    }

    @Test
    @DisplayName("28hb-2: a gh command of odd shape is judged by its words: options before or between release and the verb are skipped, a value option swallows the next word")
    void aGhCommandOfOddShapeIsJudgedByItsWords() throws Exception {
        running("developer", "plan-28hb2-odd");

        ToolResponse bare = asCaller("plan-28hb2-odd", command("gh"));
        ToolResponse releaseOnly = asCaller("plan-28hb2-odd", command("gh release"));
        ToolResponse repoOnly = asCaller("plan-28hb2-odd", command("gh -R"));
        ToolResponse releaseRepoOnly = asCaller("plan-28hb2-odd", command("gh release -R"));
        ToolResponse repoLong = asCaller("plan-28hb2-odd", command("gh --repo org/repo"));
        ToolResponse valueThenVerb = asCaller("plan-28hb2-odd", command("gh release -R org/repo create v1"));
        ToolResponse repoBeforeRelease = asCaller("plan-28hb2-odd", command("gh --repo org/repo release delete v1"));
        ToolResponse plainBetween = asCaller("plan-28hb2-odd", command("gh release --draft edit v1"));
        ToolResponse plainBefore = asCaller("plan-28hb2-odd", command("gh --version release create v1"));
        ToolResponse exe = asCaller("plan-28hb2-odd", command("gh.exe release create v1"));
        ToolResponse download = asCaller("plan-28hb2-odd", command("gh release download v1"));
        ToolResponse list = asCaller("plan-28hb2-odd", command("gh release list"));
        ToolResponse swallowed = asCaller("plan-28hb2-odd", command("gh release -R create"));
        ToolResponse api = asCaller("plan-28hb2-odd", command("gh api repos/x/y/releases"));

        assertAll(
            () -> assertFalse("GIT_BY_JAWATA".equals(code(bare))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(releaseOnly))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(repoOnly))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(releaseRepoOnly))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(repoLong))),
            () -> assertEquals("GIT_BY_JAWATA", code(valueThenVerb)),
            () -> assertEquals("GIT_BY_JAWATA", code(repoBeforeRelease)),
            () -> assertEquals("GIT_BY_JAWATA", code(plainBetween)),
            () -> assertEquals("GIT_BY_JAWATA", code(plainBefore)),
            () -> assertEquals("GIT_BY_JAWATA", code(exe)),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(download))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(list))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(swallowed))),
            () -> assertFalse("GIT_BY_JAWATA".equals(code(api))));
    }

    @Test
    @DisplayName("28h-bugfixes H31: a variable the studio's AppImage launcher set into its mount does not reach a command, and a path list keeps its other entries")
    void theAppImageLaunchersVariablesDoNotReachACommand() {
        org.junit.jupiter.api.Assumptions.assumeFalse(WINDOWS, "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        String mount = dir.resolve(".mount_jawataTest").toString();
        ShellTool underAnAppImage = new ShellTool(java.util.OptionalLong::empty, java.util.Map.of(
            "APPDIR", mount,
            "PYTHONHOME", mount + "/usr/",
            "PYTHONPATH", mount + "/usr/share/pyshared/:",
            "JAWATA_H31_LIST", mount + "/usr/bin/:/usr/bin",
            "JAWATA_H31_PLAIN", "kept"));

        ToolResponse ran = underAnAppImage.execute(command(
            "echo \"home=${PYTHONHOME:-none} path=${PYTHONPATH:-none} appdir=${APPDIR:-none} list=${JAWATA_H31_LIST:-none} plain=${JAWATA_H31_PLAIN:-none}\""));

        String[] lines = String.valueOf(field(ran, "output")).strip().split("\n");
        assertEquals("home=none path=none appdir=none list=/usr/bin plain=kept", lines[lines.length - 1].strip(),
            "the launcher's variables reached the command (the login profile may print lines before it): " + ran.getData());
    }

    @Test
    @DisplayName("28h z31: a command that runs more than a single test is refused while the machine is short of memory; another command still runs")
    void aWiderRunNeedsFreeMemory() {
        ShellTool shortOfMemory = new ShellTool(() -> java.util.OptionalLong.of(10));

        ToolResponse suite = shortOfMemory.execute(command("bash build/run-suite.sh"));
        ToolResponse other = shortOfMemory.execute(command("echo hi"));

        assertAll(
            () -> assertEquals("TOO_LITTLE_MEMORY", code(suite)),
            () -> assertEquals("success", code(other)));
    }

    @Test
    @DisplayName("28h z31: a command that runs more than a single test is refused to a developer and a test writer; the tester runs it")
    void aWiderTestRunIsTheTestStaffs() throws Exception {
        running("developer", "plan-z31w-developer");
        running("test-writer", "plan-z31w-writer");
        running("tester", "plan-z31w-tester");

        ToolResponse suite = asCaller("plan-z31w-developer", command("bash build/run-suite.sh 4 --full"));
        ToolResponse single = asCaller("plan-z31w-developer", command("echo -Dtest=OneTest"));
        ToolResponse writer = asCaller("plan-z31w-writer", command("bash build/run-suite.sh 4 --full"));
        ToolResponse writerSingle = asCaller("plan-z31w-writer", command("echo -Dtest=OneTest"));
        ToolResponse tester = asCaller("plan-z31w-tester", command("bash build/run-suite.sh 4 --full"));

        assertAll(
            () -> assertEquals("PACKAGE_RUN_NOT_ALLOWED", code(suite)),
            () -> assertTrue(!suite.isSuccess() && suite.getError().getMessage().contains("developer"), "the refusal names the seat"),
            () -> assertEquals("success", code(single)),
            () -> assertEquals("PACKAGE_RUN_NOT_ALLOWED", code(writer), "the test writer started a full run on its own"),
            () -> assertEquals("success", code(writerSingle)),
            () -> assertEquals("success", code(tester)));
    }

    @Test
    @DisplayName("28h-bugfixes 2a step 0b: with autocontinue off main's shell has none of a hired worker's rules (it writes and searches Java, commits, pushes, starts a wider test run); on, with no switch known, and for the pm, it is refused")
    void theSwitchDecidesMainsShell() throws Exception {
        String key = "principal-m2-shell";
        HireRegistry.shared().speaksFor(key, "m2-shell-chat");
        running("pm", "plan-m2-shell-pm");
        java.nio.file.Files.createDirectory(dir.resolve("work"));
        Path work = dir.resolve("work");
        for (String setUp : List.of("git init -q --bare ../remote.git", "git init -q", "git config user.name test",
            "git config user.email test@example.test", "git config commit.gpgsign false", "git remote add origin ../remote.git")) {
            assertEquals(Integer.valueOf(0), field(new ShellTool().execute(in(work, setUp)), "exitCode"), setUp);
        }
        try {
            ToolResponse unknown = asCaller(key, command("echo hi"));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            ToolResponse write = asCaller(key, in(work, "echo class Foo > Foo.java"));
            ToolResponse search = asCaller(key, in(work, (WINDOWS ? "findstr" : "grep") + " class Foo.java"));
            ToolResponse commit = asCaller(key, in(work, "git add Foo.java && git commit -q -m main-commits"));
            ToolResponse push = asCaller(key, in(work, "git push -q origin HEAD:refs/heads/pushed"));
            ToolResponse wider = asCaller(key, in(work, "bash build/run-suite.sh"));
            ToolResponse remoteLog = new ShellTool().execute(command("git --git-dir=remote.git log --oneline pushed"));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.TEAM);
            ToolResponse on = asCaller(key, command("echo hi"));
            ToolResponse pm = asCaller("plan-m2-shell-pm", command("echo hi"));
            assertAll(
                () -> assertEquals("SHELL_NOT_ALLOWED", code(unknown), "main with no switch known ran the shell"),
                () -> assertEquals("success", code(write), "main with autocontinue off was refused a Java write"),
                () -> assertEquals("success", code(search), "main with autocontinue off was refused a Java search"),
                () -> assertEquals("success", code(commit), "main with autocontinue off was refused a commit"),
                () -> assertEquals("success", code(push), "main with autocontinue off was refused a push"),
                () -> assertEquals("success", code(wider), "main with autocontinue off was refused a wider test run"),
                () -> assertTrue(String.valueOf(field(remoteLog, "output")).contains("main-commits"),
                    "main's commit did not reach the remote: " + field(remoteLog, "output")),
                () -> assertEquals("SHELL_NOT_ALLOWED", code(on), "main with autocontinue on ran the shell"),
                () -> assertTrue(code(on).equals("success") || on.getError().getMessage().contains("the mode is Team"), "the refusal does not name the switch"),
                () -> assertEquals("SHELL_NOT_ALLOWED", code(pm), "CONTROL: the pm ran the shell"));
        } finally {
            org.jawata.mcp.execution.PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("1.5 a2: main's shell by mode: Single runs it as autonomy off does, Team refuses it by name as autonomy on does, with no mode known it is refused")
    void theModeDecidesMainsShell() {
        String key = "principal-a2-shell-mode";
        HireRegistry.shared().speaksFor(key, "a2-shell-mode-chat");
        try {
            ToolResponse unknown = asCaller(key, command("echo hi"));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            ToolResponse single = asCaller(key, command("echo hi"));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            ToolResponse off = asCaller(key, command("echo hi"));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.TEAM);
            ToolResponse team = asCaller(key, command("echo hi"));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.TEAM);
            ToolResponse on = asCaller(key, command("echo hi"));
            assertAll(
                () -> assertEquals("SHELL_NOT_ALLOWED", code(unknown), "main with no mode known ran the shell"),
                () -> assertEquals("success", code(single), "main in Single was refused the shell"),
                () -> assertEquals(code(off), code(single), "Single is not what autonomy off gives"),
                () -> assertEquals("SHELL_NOT_ALLOWED", code(team), "main in Team ran the shell"),
                () -> assertEquals(code(on), code(team), "Team is not what autonomy on gives"),
                () -> assertTrue(team.getError().getMessage().contains("the mode is Team"), "the refusal in Team does not name the switch"),
                () -> assertEquals(on.getError().getMessage(), team.getError().getMessage(), "Team and autonomy on refuse in different words"));
        } finally {
            org.jawata.mcp.execution.PrincipalGrant.remove(key);
        }
    }

    private static ObjectNode in(Path folder, String line) {
        return JSON.createObjectNode().put("command", line).put("folder", folder.toString());
    }
}
