package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.EngineState;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SeatTree;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.EngineSettings;
import org.jawata.spi.host.HostCapabilities;
import org.jawata.spi.host.McpEndpoint;
import org.jawata.spi.host.PersonChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sprint 28h, S7a (D1): the principal seat answers a host's prompt through a hired brain. The brain here is the stand-in ACP agent (the test
 * resource {@code FakeAcpAgent.java.txt}); that the same holds against a real vendor's brain is the stage's live exit, run separately.
 */
class PrincipalBrainTest {

    private Path dir;
    private AcpBrainSession.Program fake;

    @BeforeEach
    void putTheStandInAgentOnDisk() throws IOException {
        dir = Files.createTempDirectory("jawata-principal-");
        try (InputStream in = PrincipalBrainTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        fake = new AcpBrainSession.Program(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            dir.resolve("FakeAcpAgent.java").toString()), Map.of("FAKE_ACP_STATE", dir.toString())).named("claude-code");
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private PrincipalBrain brain(Optional<AcpBrainSession.Program> program) {
        return new PrincipalBrain(HostProcesses.system(), program, HireSite.in(dir), null, List.of("inspect", "rename_symbol"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of("rename_symbol")), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
    }

    private static String ask(PrincipalBrain brain, String prompt, List<String> pieces) {
        brain.answer(prompt, pieces::add);
        return String.join("", pieces);
    }

    @Test
    @DisplayName("28h Stage 27 (z2), autocontinue on: an edit of the main seat's own editor on a file that is not a document is corrected in the chat, and an edit of a document is not")
    void anOwnEditOutsideTheDocumentsIsCorrectedInTheChat() throws Exception {
        PrincipalBrain brain = brain(Optional.of(fake));
        brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, ""); // 28h-bugfixes 1a M2: main writes no code while autocontinue is on
        try {
            String code = ask(brain, "OWNEDIT:/p/Foo.java", new ArrayList<>());
            String document = ask(brain, "OWNEDIT:/p/notes.md", new ArrayList<>());

            assertAll(
                () -> assertTrue(code.contains("Do not edit code, but hire") && code.contains("/p/Foo.java"), "no correction in the chat: " + code),
                () -> assertFalse(document.contains("Do not edit code"), "a document edit was corrected: " + document));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("C27 audit (z2), autocontinue on: the correction of an own code edit is also told to the brain at its next turn, once, and a document edit leaves nothing to tell")
    void theOwedCorrectionIsToldToTheBrainAtItsNextTurn() throws Exception {
        PrincipalBrain brain = brain(Optional.of(fake));
        brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, ""); // 28h-bugfixes 1a M2: main writes no code while autocontinue is on
        try {
            ask(brain, "OWNEDIT:/p/Foo.java", new ArrayList<>());
            String next = ask(brain, "ASKCORRECTION", new ArrayList<>());
            String after = ask(brain, "ASKCORRECTION", new ArrayList<>());
            ask(brain, "OWNEDIT:/p/notes.md", new ArrayList<>());
            String document = ask(brain, "ASKCORRECTION", new ArrayList<>());

            assertAll(
                () -> assertEquals("told", next, "the brain was not told at its next turn: " + next),
                () -> assertEquals("not told", after, "the correction was told twice: " + after),
                () -> assertEquals("not told", document, "a document edit left a correction owed: " + document));
        } finally {
            brain.close();
        }
    }

    private static void git(Path in, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=probe", "-c", "user.email=probe@invalid"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).directory(in.toFile()).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        assertEquals(0, process.waitFor(), "git " + String.join(" ", args));
    }

    @Test
    @DisplayName("C27, autocontinue on: code the main seat wrote with its own editor is put back when the file was clean before the turn, and the person and the brain are told; a document or a data file is left")
    void codeTheMainSeatWroteIsPutBack() throws Exception {
        Path foo = Files.createDirectories(dir.resolve("src")).resolve("Foo.java");
        Files.writeString(foo, "class Foo {}\n");
        Path notes = dir.resolve("notes.md");
        Files.writeString(notes, "# notes\n");
        Path table = dir.resolve("table.csv");
        Files.writeString(table, "a,b\n");
        git(dir, "init", "-q");
        // no line-ending conversion: a Windows runner's default turns a restored file's LF into CRLF, and the text is what is compared (CI, 2026-11-20)
        git(dir, "config", "core.autocrlf", "false");
        git(dir, "add", "src/Foo.java", "notes.md", "table.csv");
        git(dir, "commit", "-q", "-m", "base");
        PrincipalBrain brain = brain(Optional.of(fake));
        brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, ""); // 28h-bugfixes 1a M2: main writes no code while autocontinue is on
        try {
            String code = ask(brain, "OWNWRITE:" + foo, new ArrayList<>());
            String told = ask(brain, "ASKCORRECTION", new ArrayList<>());
            String document = ask(brain, "OWNWRITE:" + notes, new ArrayList<>());
            String data = ask(brain, "OWNWRITE:" + table, new ArrayList<>());

            assertAll(
                () -> assertEquals("class Foo {}\n", Files.readString(foo), "the code the main seat wrote was left on disk"),
                () -> assertTrue(code.contains("Put back") && code.contains("Foo.java"), "the person was not told what was put back: " + code),
                () -> assertEquals("told", told, "the brain was not told at its next turn"),
                () -> assertEquals("changed by the brain\n", Files.readString(notes), "a document was put back"),
                () -> assertEquals("changed by the brain\n", Files.readString(table), "a data file was put back"),
                () -> assertFalse(document.contains("Put back") || data.contains("Put back"), "a document or data write was reported as put back"));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("z114, autocontinue on: while a hire works, a code file the hire changes during the main seat's turn is left, and the main seat's own write is still put back")
    void aHiresWriteDuringTheTurnIsLeft() throws Exception {
        Path foo = Files.createDirectories(dir.resolve("src")).resolve("Foo.java");
        Path bar = dir.resolve("src").resolve("Bar.java");
        Files.writeString(foo, "class Foo {}\n");
        Files.writeString(bar, "class Bar {}\n");
        git(dir, "init", "-q");
        git(dir, "config", "core.autocrlf", "false");
        git(dir, "add", "src/Foo.java", "src/Bar.java");
        git(dir, "commit", "-q", "-m", "base");
        PrincipalBrain brain = brain(Optional.of(fake));
        brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, ""); // 28h-bugfixes 1a M2: main writes no code while autocontinue is on
        List<String> pieces = new ArrayList<>();
        try (org.jawata.mcp.execution.HireRegistry.Registration working =
                org.jawata.mcp.execution.HireRegistry.shared().begin("developer", "z114 hire", "", "z114-key", Optional.empty())) {
            brain.answer("OWNWRITE:" + foo, piece -> {
                if (pieces.isEmpty()) {
                    try {
                        Files.writeString(bar, "class Bar { int written; }\n");
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }
                pieces.add(piece);
            });
        } finally {
            brain.close();
        }
        String said = String.join("", pieces);
        assertAll(
            () -> assertEquals("class Bar { int written; }\n", Files.readString(bar), "the hire's write was taken back: " + said),
            () -> assertEquals("class Foo {}\n", Files.readString(foo), "the main seat's own write was left: " + said));
    }

    @Test
    @DisplayName("the person's stop reaches the brain, whose reply ends the turn that an interrupt cannot end (D53 (f))")
    void aStopEndsTheTurnThroughTheBrain() throws Exception {
        PrincipalBrain brain = brain(Optional.of(fake));
        java.util.concurrent.CountDownLatch waiting = new java.util.concurrent.CountDownLatch(1);
        Thread turn = new Thread(() -> brain.answer("WAITCANCEL", piece -> waiting.countDown()));
        turn.start();
        try {
            assertTrue(waiting.await(60, java.util.concurrent.TimeUnit.SECONDS), "the brain never began its turn");

            brain.cancel();

            turn.join(15_000);
            assertFalse(turn.isAlive(), "the turn went on after the person stopped it");
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28h S19: a model picked while a turn runs does not wait for the turn, Stop still ends the turn, and the pick holds from the next message")
    void aModelPickedWhileATurnRunsBlocksNeitherThePickNorTheStop() throws Exception {
        // His report, 2026-11-17: with a long job running he could not stop, switch autocontinue on or change the model; everything was blocked.
        // The brain answers an option change only when its turn is over, so a pick that waits for the answer waits for the whole turn, and it
        // held the lock Stop needs. The stand-in agent drops what it is sent during WAITCANCEL, as such a brain would leave it unanswered.
        PrincipalBrain brain = brain(Optional.of(fakeWithModels()));
        java.util.concurrent.CountDownLatch begun = new java.util.concurrent.CountDownLatch(1);
        Thread turn = new Thread(() -> brain.answer("WAITCANCEL", piece -> begun.countDown()));
        turn.setDaemon(true);
        turn.start();
        try {
            assertTrue(begun.await(60, java.util.concurrent.TimeUnit.SECONDS), "the brain never began its turn");

            boolean[] picked = new boolean[1];
            Thread pick = new Thread(() -> picked[0] = brain.useModel("b"));
            pick.setDaemon(true);
            pick.start();
            pick.join(5_000);
            assertFalse(pick.isAlive(), "the pick waited for the running turn");
            assertTrue(picked[0], "the pick was refused although the brain offers that model");
            assertEquals(Optional.of("b"), brain.currentModelValue(), "the row does not name the model that was picked");

            Thread stop = new Thread(brain::cancel);
            stop.setDaemon(true);
            stop.start();
            stop.join(5_000);
            assertFalse(stop.isAlive(), "Stop waited behind the pick");
            turn.join(15_000);
            assertFalse(turn.isAlive(), "the turn went on after the person stopped it");

            assertEquals("b", ask(brain, "WHICHMODEL", new ArrayList<>()), "the pick was not applied from the next message");
        } finally {
            Thread closing = new Thread(brain::close);
            closing.setDaemon(true);
            closing.start();
        }
    }

    @Test
    @DisplayName("D53: the conversation runs in the folder the host opened, and without one in the folder the engine started in")
    void theBrainRunsInTheFolderTheHostOpened(@org.junit.jupiter.api.io.TempDir java.nio.file.Path opened) throws Exception {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            // both sides resolved: Windows may report the same folder under its short name (RUNNER~1)
            assertEquals(dir.toRealPath(), java.nio.file.Path.of(ask(brain, "WHICHFOLDER", new ArrayList<>())).toRealPath(), "before a host names a folder the brain runs where the engine said");
            brain.close();

            brain.workIn(opened.toString());

            assertEquals(opened.toRealPath(), java.nio.file.Path.of(ask(brain, "WHICHFOLDER", new ArrayList<>())).toRealPath(), "the brain did not run in the folder the person opened");
            brain.workIn("");
            brain.close();
            assertEquals(opened.toRealPath(), java.nio.file.Path.of(ask(brain, "WHICHFOLDER", new ArrayList<>())).toRealPath(), "a host that names no folder moved the conversation");
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("a new conversation on the same connection knows nothing of the last one (D53 (g))")
    void aNewConversationStartsFresh() {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            ask(brain, "REMEMBER:EARLIERWORD", new ArrayList<>());

            brain.prepare();

            assertEquals("nothing", ask(brain, "RECALL", new ArrayList<>()), "the new conversation went on in the brain session of the last one");
            assertEquals("does not know", ask(brain, "ASKTRANSCRIPT", new ArrayList<>()), "what was said in the last conversation was carried into this one");
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("a prompt reaches the hired brain, its answer reaches the host as text, and a hire record names the program that ran")
    void aPromptIsAnsweredByTheHiredBrainAndRecorded() {
        PrincipalBrain brain = brain(Optional.of(fake));
        List<String> pieces = new ArrayList<>();

        String answer = ask(brain, "REMEMBER:bluebird", pieces);

        assertEquals("noted", answer);
        assertFalse(answer.contains("no brain"), "the no-brain sentence was given in place of an answer");
        assertEquals(1, brain.records().size());
        PrincipalBrain.HireRecord record = brain.records().get(0);
        assertEquals("main", record.seat());
        assertTrue(record.command().get(1).endsWith("FakeAcpAgent.java"), "the record does not name the program that ran: " + record.command());
        assertTrue(record.brainSessionId().isPresent() && record.clean(), record.toString());
    }

    private PrincipalBrain brainWithStance(AcpBrainSession.Program program) {
        return new PrincipalBrain(HostProcesses.system(), Optional.of(program), HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), () -> Optional.of("THE-MAIN-STANCE"));
    }

    private static String asked(PrincipalBrain brain, String prompt) {
        return ask(brain, prompt, new ArrayList<>());
    }

    @Test
    @DisplayName("D53 (g): a conversation is answered by one brain process, however many messages it has")
    void aConversationKeepsOneBrainProcess() {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            assertEquals(asked(brain, "WHICHPROCESS"), asked(brain, "WHICHPROCESS"));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("D53 (g): closing the conversation ends its brain process, and a message afterwards starts a new one on the same brain session")
    void closingTheConversationEndsItsProcess() {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            String first = asked(brain, "WHICHPROCESS");
            long pid = Long.parseLong(first);
            brain.close();
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "the brain's process outlived its conversation");
            assertFalse(first.equals(asked(brain, "WHICHPROCESS")), "no new process was started");
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("D53 (g): prepare starts the brain before the first message, and the first message uses that process")
    void prepareStartsTheBrainAheadOfTheFirstMessage() throws Exception {
        // by process id and not by command line: Windows does not report another process's command line
        java.util.Set<Long> before = ProcessHandle.current().descendants().map(ProcessHandle::pid).collect(java.util.stream.Collectors.toSet());
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            brain.prepare();
            long deadline = System.currentTimeMillis() + 30_000;
            java.util.Set<Long> warm = java.util.Set.of();
            while (System.currentTimeMillis() < deadline && warm.isEmpty()) {
                warm = ProcessHandle.current().descendants().map(ProcessHandle::pid).filter(pid -> !before.contains(pid)).collect(java.util.stream.Collectors.toSet());
                Thread.sleep(20);
            }
            assertTrue(warm.contains(Long.valueOf(asked(brain, "WHICHPROCESS"))), "the first message did not use the process prepare started: " + warm);
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("D53 (h): the main seat's instructions reach the brain with the first message and not with the later ones")
    void theMainSeatsTextGoesWithTheFirstMessageOnly() {
        PrincipalBrain brain = brainWithStance(fake);
        try {
            assertEquals("with stance", asked(brain, "ASKSTANCE"));
            assertEquals("no stance", asked(brain, "ASKSTANCE"));
        } finally {
            brain.close();
        }
        PrincipalBrain greeted = brainWithStance(fake);
        try {
            assertEquals("told", asked(greeted, "ASKGREETING"), "D53 (g): the rules ran on a greeting, 15 to 28 s to the first word");
        } finally {
            greeted.close();
        }
    }

    @Test
    @DisplayName("D53 (i): the principal moved to another brain takes effect at the next message, with what was said given through the recorded handover")
    void anotherBrainTakesOverAtTheNextMessageWithTheConversation() throws Exception {
        PrincipalBrain brain = brainWithStance(fake);
        String registry = "{\"other\":" + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("command", fake.command(), "env", fake.environment())) + "}";
        try {
            String before = asked(brain, "WHICHPROCESS EARLIERWORD");
            assertTrue(brain.useBrain(registry, "other"));
            assertTrue(ProcessHandle.of(Long.parseLong(before)).orElseThrow().isAlive(), "the choice ended the running process at once");
            // the server hands the new brain the recorded conversation at the pick (AcpServer#setPrincipalBrain), as a reopen does
            brain.reopen("conv-switch", List.of(new AgentRecorder.Turn(List.of("remember EARLIERWORD"), List.of("noted"), List.of())));
            assertEquals("knows", asked(brain, "ASKTRANSCRIPT"));
            assertFalse(before.equals(asked(brain, "WHICHPROCESS")), "the message after the choice still went to the old process");
            assertFalse(brain.useBrain(registry, "not-offered"), "a brain the registry does not name was accepted");
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("D53 (e): a picture goes to a brain that takes pictures, and a brain that does not is sent none and the person is told")
    void aPictureGoesOnlyToABrainThatTakesIt() {
        JsonNode picture = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("type", "image").put("mimeType", "image/png").put("data", "AAA");
        Map<String, String> env = new java.util.HashMap<>(fake.environment());
        env.put("FAKE_ACP_IMAGES", "yes");
        PrincipalBrain takes = brain(Optional.of(new AcpBrainSession.Program(fake.command(), env)));
        PrincipalBrain doesNot = brain(Optional.of(fake));
        try {
            takes.attachImages(List.of(picture));
            assertEquals("1", asked(takes, "COUNTIMAGES"));
            assertEquals("0", asked(takes, "COUNTIMAGES"), "a picture was sent again with the next message");
            doesNot.attachImages(List.of(picture));
            String said = asked(doesNot, "COUNTIMAGES");
            assertTrue(said.contains("does not take pictures") && said.endsWith("0"), said);
        } finally {
            takes.close();
            doesNot.close();
        }
    }

    @Test
    @DisplayName("28h z55: a turn on a brain that opens no session reaches the host as the no-session sentence, never as silence")
    void aTurnOnABrainThatOpensNoSessionIsAnsweredWithTheNoSessionSentence() {
        AcpBrainSession.Program notConnected = new AcpBrainSession.Program(fake.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_LOGIN", "never"));
        PrincipalBrain brain = brain(Optional.of(notConnected));
        try {
            String said = ask(brain, "hello", new ArrayList<>());
            assertTrue(said.contains("did not open a session"), "the host was told nothing: [" + said + "]");
            assertTrue(said.contains("press Connect beside it in jawata studio"), said);
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28h review: when the automatic login fails in other words, the person still learns a login is wanted and how; other wordings of 'log in' get the hint too")
    void aFailedLoginStillSaysHowToConnect() {
        AcpBrainSession.Program failing = new AcpBrainSession.Program(fake.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_LOGIN", "fails"));
        PrincipalBrain brain = brain(Optional.of(failing));
        try {
            String said = ask(brain, "hello", new ArrayList<>());
            assertTrue(said.contains("the account is locked") && said.contains("press Connect beside it in jawata studio"), said);
        } finally {
            brain.close();
        }
        assertTrue(PrincipalBrain.noSession(Optional.of("Claude Code"), "Please run /login first").contains("press Connect"), "another wording");
        assertTrue(PrincipalBrain.noSession(Optional.of("Codex"), "you are not logged in").contains("press Connect"), "another wording");
        for (String said : List.of("token expired, try logging in again", "please log into your account", "sign into continue", "your session token has expired")) {
            assertTrue(PrincipalBrain.noSession(Optional.of("Codex"), said).contains("press Connect"), said);
        }
        assertFalse(PrincipalBrain.noSession(Optional.of("Codex"), "the logging input could not be read").contains("press Connect"), "CONTROL: not a login");
    }

    @Test
    @DisplayName("a brain that opened no session is named with what it said and how to connect it (28h z55); agy is the Antigravity brain (z54)")
    void aBrainThatOpenedNoSessionIsNamedAndToldHowToConnect() {
        assertEquals(Optional.of("antigravity"), PrincipalBrain.vendorOf(List.of("/home/h/.local/bin/agy", "acp")));
        String said = PrincipalBrain.noSession(Optional.of("Cursor-Grok"), "Authentication required");
        assertTrue(said.startsWith("Cursor-Grok did not open a session: Authentication required."), said);
        assertTrue(said.contains("press Connect beside it in jawata studio"), said);
        assertTrue(PrincipalBrain.noSession(Optional.empty(), "").startsWith("The brain did not open a session. If it is not connected"));
        // 28h-C27-54: a brain that gave another reason is quoted, and not told to log in
        assertEquals("Cursor-Grok did not open a session: model not available.",
            PrincipalBrain.noSession(Optional.of("Cursor-Grok"), "model not available"));
    }

    @Test
    @DisplayName("the vendor of a brain is read from the command line that starts it: Cursor's agent, Copilot, the Claude and Codex adapters; a program that is none of them names no vendor")
    void aCommandLineNamesTheBrainsVendor() {
        assertEquals(Optional.of("cursor"), PrincipalBrain.vendorOf(List.of("agent", "acp")));
        assertEquals(Optional.of("cursor"), PrincipalBrain.vendorOf(List.of("/home/h/.local/bin/agent", "acp")));
        assertEquals(Optional.of("copilot"), PrincipalBrain.vendorOf(List.of("copilot", "--acp")));
        assertEquals(Optional.of("claude-code"), PrincipalBrain.vendorOf(List.of("npx", "-y", "@zed-industries/claude-code-acp")));
        assertEquals(Optional.of("codex"), PrincipalBrain.vendorOf(List.of("C:\\tools\\codex-acp.exe")));
        assertEquals(Optional.empty(), PrincipalBrain.vendorOf(List.of("java", "FakeAcpAgent.java")), "a vendor was invented for a program that names none");
        assertEquals(Optional.empty(), PrincipalBrain.vendorOf(List.of()));
    }

    @Test
    @DisplayName("the hire record names the vendor of the brain that ran, and none for a program that names none")
    void theHireRecordNamesTheVendor() throws IOException {
        PrincipalBrain unnamed = brain(Optional.of(fake));
        ask(unnamed, "REMEMBER:bluebird", new ArrayList<>());
        assertEquals(Optional.empty(), unnamed.records().get(0).vendor(), "CONTROL: a stand-in that names no vendor was given one");

        // A brain is named by the program's own file name, so the test needs an executable called "agent". The stand-in is a regular shell script
        // in the test's own folder that runs the java of java.home with all its arguments: a symbolic link would be followed by the guard to the
        // real java outside the temporary folder and refused. On Windows a script cannot be run this way, so the cell cannot be built there.
        org.junit.jupiter.api.Assumptions.assumeFalse(System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win"),
            "the brain fixture is a POSIX shell script named agent, which Windows cannot run");
        Path agent = dir.resolve("agent");
        String javaPath = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        try {
            Files.writeString(agent, "#!/bin/sh\nexec \"" + javaPath + "\" \"$@\"\n");
            org.junit.jupiter.api.Assumptions.assumeTrue(agent.toFile().setExecutable(true),
                "no POSIX permissions here: this machine cannot mark a script executable");
        } catch (IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "this machine cannot make a script: " + e);
        }
        PrincipalBrain named = brain(Optional.of(new AcpBrainSession.Program(List.of(agent.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            fake.environment())));

        ask(named, "REMEMBER:bluebird", new ArrayList<>());

        assertEquals(Optional.of("cursor"), named.records().get(0).vendor(), named.records().get(0).toString());
    }

    @Test
    @DisplayName("R9, R10: the principal brain hands the host the brain's thinking and its plan as they stream, in order, and the answer stays the answer")
    void theBrainsThinkingAndPlanReachTheHost() {
        PrincipalBrain brain = brain(Optional.of(fake));
        List<String> pieces = new ArrayList<>();
        List<String> thinking = new ArrayList<>();

        brain.answer("THINK", pieces::add, null, update -> thinking.add(update.path("sessionUpdate").asText()));

        assertEquals(List.of("agent_thought_chunk", "plan", "agent_thought_chunk"), thinking);
        assertEquals("thought", String.join("", pieces), "the thinking was taken for the answer, or the answer was lost");
    }

    @Test
    @DisplayName("S3, D30: the principal brain presents a session id of its own to the resident, the same on every prompt of one brain and different between two brains")
    void thePrincipalBrainPresentsItsOwnSessionId() {
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "key");
        java.util.function.Supplier<PrincipalBrain> fresh = () -> new PrincipalBrain(HostProcesses.system(), Optional.of(fake), HireSite.in(dir), endpoint,
            List.of("inspect"), new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
        PrincipalBrain one = fresh.get();
        PrincipalBrain other = fresh.get();

        String first = ask(one, "SERVERS", new ArrayList<>());
        String again = ask(one, "SERVERS", new ArrayList<>());
        String second = ask(other, "SERVERS", new ArrayList<>());

        java.util.regex.Matcher id = java.util.regex.Pattern.compile("principal-[0-9a-f-]+").matcher(first);
        assertTrue(id.find(), "the brain presented no session id of its own: " + first);
        assertTrue(again.contains(id.group()), "a second prompt of the same brain presented another id: " + again);
        assertFalse(second.contains(id.group()), "two brains presented the same id: " + second);
    }

    private static final String THE_HOST_WORKSPACE = "host-ws";

    /** What a real principal brain, opened through an AcpServer as the main brain of a chat, was told as its tool servers by its session/new; the door of main. */
    private record TheDoorOfMain(String chat, String key, com.fasterxml.jackson.databind.JsonNode servers) {
        String env(String name) {
            for (JsonNode entry : servers.get(0).path("env")) {
                if (name.equals(entry.path("name").asText())) {
                    return entry.path("value").asText();
                }
            }
            return null;
        }
    }

    /**
     * Opens one chat on a real PrincipalBrain (the stand-in program) behind an AcpServer, as the engine does: the chat's session/new carries its window,
     * folders and cwd, the server declares them into a SessionFolders, and the brain's endpoint builds its door from DoorSource over that. It waits until
     * the brain's own thread has opened the stand-in's session, and answers what the stand-in received. No prompt goes through the server.
     */
    private TheDoorOfMain theDoorOfMainForAChatOfWindow(String window, String javaWorkspace) throws Exception {
        org.jawata.mcp.access.SessionFolders folders = new org.jawata.mcp.access.SessionFolders();
        java.util.function.Function<String, String> rootOf = org.jawata.mcp.execution.HireRegistry.shared()::rootOf;
        folders.useLineage(rootOf);
        Map<String, String> settings = Map.of(org.jawata.mcp.engine.DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder",
            org.jawata.mcp.engine.DoorSource.ROUTES_SETTING, "/opt/door/routes.json");
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "key").withDoors(
            org.jawata.mcp.engine.DoorSource.over(key -> Optional.ofNullable(settings.get(key)), folders, rootOf, () -> THE_HOST_WORKSPACE));
        PrincipalBrain principal = new PrincipalBrain(HostProcesses.system(), Optional.of(fake), HireSite.in(dir), endpoint, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        AcpServer server = new AcpServer(principal, () -> List.of(), message -> said.add(json.valueToTree(message)));
        server.offerSessionWindows(new SessionWindows() {
            @Override
            public void declare(String session, String cwd, JsonNode params) {
                folders.declare(session, List.of(Path.of(cwd)), Optional.ofNullable(javaWorkspace), params.path("_meta").path("jawata/window").asText(), cwd);
            }

            @Override
            public void forget(String session) {
                folders.forget(session);
            }
        });
        try {
            com.fasterxml.jackson.databind.node.ObjectNode params = json.createObjectNode().put("cwd", dir.toString());
            params.putObject("_meta").put("jawata/window", window).putArray("jawata/folders").add(dir.toString());
            server.receive(org.jawata.mcp.protocol.JsonRpcMessage.request(1, "session/new", params));
            String chat = said.stream().filter(m -> m.path("id").asInt(-1) == 1).findFirst().orElseThrow().path("result").path("sessionId").asText();
            // the brain's own thread opens the stand-in's session beside the session/new; its update to the host says it is done
            long deadline = System.currentTimeMillis() + 30_000;
            while (System.currentTimeMillis() < deadline && said.stream().noneMatch(m -> chat.equals(m.path("params").path("sessionId").asText())
                    && "config_option_update".equals(m.path("params").path("update").path("sessionUpdate").asText()))) {
                Thread.sleep(20);
            }
            String echoed = ask(principal, "SERVERS", new ArrayList<>());
            assertTrue(echoed.contains("[{"), "the stand-in answered no tool servers: " + echoed);
            return new TheDoorOfMain(chat, principal.toolSessionKey().orElseThrow(), json.readTree(echoed.substring(echoed.indexOf("[{"))));
        } finally {
            server.closed();
            principal.close();
        }
    }

    @Test
    @DisplayName("B1FIX: a real principal brain, opened as the main brain of a chat, is given at its session/new a door that carries the chat it was opened for: the chat's session, window and cwd")
    void theDoorOfARealMainBrainCarriesItsChatBeforeAnyPrompt() throws Exception {
        TheDoorOfMain door = theDoorOfMainForAChatOfWindow("win-a", "other-ws");

        assertEquals(1, door.servers().size(), "the brain was not given exactly one tool server: " + door.servers());
        assertEquals("jawata", door.servers().get(0).path("name").asText(), door.servers().toString());
        assertEquals("/opt/door/jawata-forwarder", door.servers().get(0).path("command").asText(), door.servers().toString());
        assertEquals(door.key(), door.env("JAWATA_DOOR_SESSION"), "the door does not carry the brain's own key: " + door.servers());
        assertEquals(door.chat(), door.env("JAWATA_DOOR_CHAT_SESSION"), "the door of main does not carry the chat it was opened for: " + door.servers());
        assertEquals("win-a", door.env("JAWATA_DOOR_WINDOW"), "the door of main names no window of its chat: " + door.servers());
        assertEquals(dir.toString(), door.env("JAWATA_DOOR_CWD"), "the door of main names no cwd of its chat: " + door.servers());
    }

    @Test
    @DisplayName("B1FIX: the door of a real main brain names the Java workspace of its chat's window when another workspace holds it, and none where the host holds it")
    void theDoorOfARealMainBrainNamesTheJavaWorkspaceOnlyWhenAnotherHoldsIt() throws Exception {
        TheDoorOfMain another = theDoorOfMainForAChatOfWindow("win-a", "other-ws");
        TheDoorOfMain theHost = theDoorOfMainForAChatOfWindow("win-host", THE_HOST_WORKSPACE);

        assertEquals("other-ws", another.env("JAWATA_DOOR_JAVA_WORKSPACE"), "the Java workspace another workspace holds is not in the door: " + another.servers());
        assertEquals("", theHost.env("JAWATA_DOOR_JAVA_WORKSPACE"), "the host's own Java workspace is named in the door: " + theHost.servers());
        assertEquals("win-host", theHost.env("JAWATA_DOOR_WINDOW"), "the door of the host's chat names no window: " + theHost.servers());
        assertEquals(theHost.chat(), theHost.env("JAWATA_DOOR_CHAT_SESSION"), "the door of the host's chat does not carry its chat: " + theHost.servers());
    }

    /** One connection of a real principal brain (the stand-in program) behind an AcpServer, on which several chats are opened and prompted, as two windows of one editor do. */
    private final class OneConnection implements AutoCloseable {
        private final org.jawata.mcp.access.SessionFolders folders = new org.jawata.mcp.access.SessionFolders();
        private final Map<String, String> javaOfWindow = new java.util.concurrent.ConcurrentHashMap<>();
        private final List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        private final PrincipalBrain principal;
        private final AcpServer server;
        private int ids;

        OneConnection() {
            java.util.function.Function<String, String> rootOf = org.jawata.mcp.execution.HireRegistry.shared()::rootOf;
            folders.useLineage(rootOf);
            Map<String, String> settings = Map.of(org.jawata.mcp.engine.DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder",
                org.jawata.mcp.engine.DoorSource.ROUTES_SETTING, "/opt/door/routes.json");
            SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "key").withDoors(
                org.jawata.mcp.engine.DoorSource.over(key -> Optional.ofNullable(settings.get(key)), folders, rootOf, () -> THE_HOST_WORKSPACE));
            principal = new PrincipalBrain(HostProcesses.system(), Optional.of(fake), HireSite.in(dir), endpoint, List.of("inspect"),
                new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
            server = new AcpServer(principal, () -> List.of(), message -> said.add(json.valueToTree(message)));
            server.offerSessionWindows(new SessionWindows() {
                @Override
                public void declare(String session, String cwd, JsonNode params) {
                    String window = params.path("_meta").path("jawata/window").asText();
                    folders.declare(session, List.of(Path.of(cwd)), Optional.ofNullable(javaOfWindow.get(window)), window, cwd);
                }

                @Override
                public void forget(String session) {
                    folders.forget(session);
                }
            });
        }

        /** Opens a chat of the window, whose Java the given workspace holds, with a working folder of its own; answers its session id once the brain is up. */
        String open(String window, String javaWorkspace) throws Exception {
            javaOfWindow.put(window, javaWorkspace);
            Path cwd = Files.createDirectories(dir.resolve(window));
            com.fasterxml.jackson.databind.node.ObjectNode params = json.createObjectNode().put("cwd", cwd.toString());
            params.putObject("_meta").put("jawata/window", window).putArray("jawata/folders").add(cwd.toString());
            int id = ++ids;
            server.receive(org.jawata.mcp.protocol.JsonRpcMessage.request(id, "session/new", params));
            String chat = said.stream().filter(m -> m.path("id").asInt(-1) == id).findFirst().orElseThrow().path("result").path("sessionId").asText();
            long deadline = System.currentTimeMillis() + 30_000;
            while (System.currentTimeMillis() < deadline && said.stream().noneMatch(m -> chat.equals(m.path("params").path("sessionId").asText())
                    && "config_option_update".equals(m.path("params").path("update").path("sessionUpdate").asText()))) {
                Thread.sleep(20);
            }
            return chat;
        }

        /** Sends one prompt to the chat as the person's message, which the server answers when the turn ends; answers the text the brain wrote in that turn. */
        String prompt(String chat, String text) {
            int before = said.size();
            int id = ++ids;
            com.fasterxml.jackson.databind.node.ObjectNode params = json.createObjectNode().put("sessionId", chat);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            server.receive(org.jawata.mcp.protocol.JsonRpcMessage.request(id, "session/prompt", params));
            assertTrue(said.stream().anyMatch(m -> m.path("id").asInt(-1) == id && m.path("result").has("stopReason")), "the prompt was not answered: " + said);
            StringBuilder written = new StringBuilder();
            said.stream().skip(before).filter(m -> chat.equals(m.path("params").path("sessionId").asText())
                && "agent_message_chunk".equals(m.path("params").path("update").path("sessionUpdate").asText()))
                .forEach(m -> written.append(m.path("params").path("update").path("content").path("text").asText()));
            return written.toString();
        }

        /** The door the stand-in was told in the turn of {@code chat}, read from what it answered to SERVERS. */
        TheDoorOfMain doorOf(String chat, String answered) throws java.io.IOException {
            assertTrue(answered.contains("[{"), "the stand-in answered no tool servers: " + answered);
            return new TheDoorOfMain(chat, principal.toolSessionKey().orElseThrow(), json.readTree(answered.substring(answered.indexOf("[{"))));
        }

        @Override
        public void close() {
            server.closed();
            principal.close();
        }
    }

    private void assertTheDoorNames(TheDoorOfMain door, String chat, String window, String javaWorkspace) {
        assertEquals(chat, door.env("JAWATA_DOOR_CHAT_SESSION"), "the door does not name the chat prompted: " + door.servers());
        assertEquals(window, door.env("JAWATA_DOOR_WINDOW"), "the door does not name the window of the chat prompted: " + door.servers());
        assertEquals(dir.resolve(window).toString(), door.env("JAWATA_DOOR_CWD"), "the door does not name the cwd of the chat prompted: " + door.servers());
        assertEquals(javaWorkspace, door.env("JAWATA_DOOR_JAVA_WORKSPACE"), "the door does not name the Java workspace of the chat prompted: " + door.servers());
    }

    @Test
    @DisplayName("B1FIX2: two chats opened on one connection, the first prompt of the connection goes to the second chat: the door the brain works under names the second chat, its window, cwd and Java workspace")
    void theFirstPromptToASecondChatGetsTheDoorOfThatChat() throws Exception {
        try (OneConnection connection = new OneConnection()) {
            connection.open("win-a", "ws-a");
            String second = connection.open("win-b", "ws-b");

            assertTheDoorNames(connection.doorOf(second, connection.prompt(second, "SERVERS")), second, "win-b", "ws-b");
        }
    }

    @Test
    @DisplayName("B1FIX2: after the second chat's turn, a prompt to the first chat gets the door of the first chat, its window, cwd and Java workspace")
    void aPromptToTheFirstChatAfterwardsGetsTheDoorOfTheFirstChat() throws Exception {
        try (OneConnection connection = new OneConnection()) {
            String first = connection.open("win-a", "ws-a");
            String second = connection.open("win-b", "ws-b");
            assertTheDoorNames(connection.doorOf(second, connection.prompt(second, "SERVERS")), second, "win-b", "ws-b");

            assertTheDoorNames(connection.doorOf(first, connection.prompt(first, "DOORNOW")), first, "win-a", "ws-a");
        }
    }

    @Test
    @DisplayName("B1FIX2, control: two prompts to the same single chat do not rebuild the conversation, so what the first was told the second still knows")
    void twoPromptsToOneChatKeepTheConversation() throws Exception {
        try (OneConnection connection = new OneConnection()) {
            String chat = connection.open("win-a", "ws-a");
            connection.prompt(chat, "REMEMBER:bluebird");

            assertEquals("bluebird", connection.prompt(chat, "RECALL"), "the second prompt of the same chat did not know what the first was told");
        }
    }

    @Test
    @DisplayName("S10 (F7): the key the principal brain reports for its tool calls is the session id it presents to the resident, and a brain that cannot call the resident reports none")
    void theBrainReportsTheKeyItsCallsCarry() {
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "key");
        PrincipalBrain connected = new PrincipalBrain(HostProcesses.system(), Optional.of(fake), HireSite.in(dir), endpoint,
            List.of("inspect"), new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));

        String presented = ask(connected, "SERVERS", new ArrayList<>());

        java.util.regex.Matcher id = java.util.regex.Pattern.compile("principal-[0-9a-f-]+").matcher(presented);
        assertTrue(id.find(), "the brain presented no session id of its own: " + presented);
        assertEquals(Optional.of(id.group()), connected.toolSessionKey(), "the reported key is not the one the brain's calls carried");
        assertEquals(Optional.empty(), brain(Optional.of(fake)).toolSessionKey(), "control: a brain with no endpoint to call has no key to report");
    }

    @Test
    @DisplayName("the second prompt of the same brain continues the first one's session")
    void theSecondPromptKnowsWhatTheFirstSaw() {
        PrincipalBrain brain = brain(Optional.of(fake));

        ask(brain, "REMEMBER:bluebird", new ArrayList<>());
        String recalled = ask(brain, "RECALL", new ArrayList<>());
        String fresh = ask(brain(Optional.of(fake)), "RECALL", new ArrayList<>());

        assertEquals("bluebird", recalled);
        assertEquals("nothing", fresh, "CONTROL: a brain that was not continued knew it anyway");
    }

    @Test
    @DisplayName("autocontinue on, the principal is a lead: its brain is refused a code-changing tool and allowed a reading one")
    void theLeadCannotChangeCode() {
        PrincipalBrain brain = brain(Optional.of(fake));
        brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, ""); // 28h-bugfixes 1a M2: off, main works itself

        String changing = ask(brain, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
        String reading = ask(brain, "CALL:mcp__jawata__inspect", new ArrayList<>());

        assertEquals("permission:reject_once", changing);
        assertEquals("permission:allow_once", reading);
    }

    @Test
    @DisplayName("28h D57 (j), autocontinue on: the principal changes no code with its brain's own tools either: they are asked to be left out, and its shell is refused")
    void thePrincipalsOwnEditorsAndShellAreWithheld() {
        PrincipalBrain asked = brain(Optional.of(fake));
        asked.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
        PrincipalBrain shelled = brain(Optional.of(fake));
        shelled.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
        String withheld = ask(asked, "WITHHELD", new ArrayList<>());
        String shell = ask(shelled, "SHELL:ls", new ArrayList<>());

        assertTrue(withheld.contains("\"Edit\"") && withheld.contains("\"Write\"") && withheld.contains("\"Bash\""), withheld);
        assertEquals("permission:reject_once", shell);
    }

    @Test
    @DisplayName("28i 1.5 (d) D1a: a brain told Mode.TEAM is a lead as the brain told true was: a code-changing tool is refused, a reading one allowed, its own editors and shell withheld")
    void aBrainToldTeamIsALead() {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
            String changing = ask(brain, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            String reading = ask(brain, "CALL:mcp__jawata__inspect", new ArrayList<>());
            String withheld = ask(brain, "WITHHELD", new ArrayList<>());
            assertAll(
                () -> assertEquals("permission:reject_once", changing),
                () -> assertEquals("permission:allow_once", reading),
                () -> assertTrue(withheld.contains("\"Edit\"") && withheld.contains("Bash"), withheld));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28i 1.5 (d) D1a: a brain told Mode.SINGLE works itself as the brain told false did: a jawata refactoring is allowed, its editors are kept, only its own shell stays withheld")
    void aBrainToldSingleWorksItself() {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
            String asLead = ask(brain, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.SINGLE, "");
            String changing = ask(brain, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            String withheld = ask(brain, "WITHHELD", new ArrayList<>());
            assertAll(
                () -> assertEquals("permission:reject_once", asLead, "CONTROL: told TEAM first, the brain was not a lead"),
                () -> assertEquals("permission:allow_once", changing),
                () -> assertTrue(withheld.contains("Bash") && !withheld.contains("\"Edit\""), withheld));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28i 1.5 (d) D1a: the mode, not the history, decides: told TEAM then SINGLE a brain ends as one never granted, told SINGLE then TEAM it ends as a lead")
    void theModeAndNotTheHistoryDecides() {
        PrincipalBrain neverGranted = brain(Optional.of(fake));
        PrincipalBrain teamThenSingle = brain(Optional.of(fake));
        PrincipalBrain singleThenTeam = brain(Optional.of(fake));
        try {
            teamThenSingle.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
            String teamFirst = ask(teamThenSingle, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            teamThenSingle.autonomyChanged(org.jawata.mcp.execution.Mode.SINGLE, "");
            singleThenTeam.autonomyChanged(org.jawata.mcp.execution.Mode.SINGLE, "");
            singleThenTeam.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
            String neverRename = ask(neverGranted, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            String neverWithheld = ask(neverGranted, "WITHHELD", new ArrayList<>());
            String endedRename = ask(teamThenSingle, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            String endedWithheld = ask(teamThenSingle, "WITHHELD", new ArrayList<>());
            String leadRename = ask(singleThenTeam, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            String leadWithheld = ask(singleThenTeam, "WITHHELD", new ArrayList<>());
            assertAll(
                () -> assertEquals("permission:reject_once", teamFirst, "CONTROL: told TEAM, the brain was not a lead"),
                () -> assertEquals(neverRename, endedRename, "TEAM then SINGLE does not end as a brain never granted"),
                () -> assertEquals(neverWithheld, endedWithheld, "TEAM then SINGLE keeps what a brain never granted keeps"),
                () -> assertEquals("permission:reject_once", leadRename, "SINGLE then TEAM does not end as a lead"),
                () -> assertTrue(leadWithheld.contains("\"Edit\"") && leadWithheld.contains("Bash"), leadWithheld));
        } finally {
            neverGranted.close();
            teamThenSingle.close();
            singleThenTeam.close();
        }
    }

    @Test
    @DisplayName("28i 1.5 (d) D1a: the file the hook inside the brain reads holds on once the brain is told Mode.TEAM and off once it is told Mode.SINGLE, as it held for true and false")
    void theHookFileFollowsTheMode() throws Exception {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            String named = ask(brain, "ENVOF:JAWATA_AUTONOMY_FILE", new ArrayList<>());
            assertFalse("unset".equals(named), "CONTROL: the brain's process was not told the state file");
            Path file = Path.of(named);
            // 28i 1.5 (e) D2a-1, changed: the file is two lines now (line 1 the state, line 2 the engine's line, no newline after it), so it is read whole,
            // not stripped; the brain told no line yet keeps the one-line file it held before
            String start = Files.readString(file);
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "Team, no run");
            String team = Files.readString(file);
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.SINGLE, "Single, no run");
            String single = Files.readString(file);
            assertAll(
                () -> assertEquals("off\n", start, "a brain never told anything grants nothing"),
                () -> assertEquals("on\nTeam, no run", team),
                () -> assertEquals("off\nSingle, no run", single));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28i 1.5 (e) D2a-1: a brain told its mode and line before its process starts has the file made with both lines when it starts")
    void theFileMadeOnFirstUseHoldsTheLineLastTold() throws Exception {
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "Team, no run");
            String named = ask(brain, "ENVOF:JAWATA_AUTONOMY_FILE", new ArrayList<>());
            assertFalse("unset".equals(named), "CONTROL: the brain's process was not told the state file");
            assertEquals("on\nTeam, no run", Files.readString(Path.of(named)));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("the answer reaches the host while the turn is still running, not all at once at its end")
    void theAnswerArrivesBeforeTheTurnEnds() {
        PrincipalBrain brain = brain(Optional.of(fake));
        List<String> pieces = new ArrayList<>();
        long[] firstAt = {0};

        brain.answer("STREAM", piece -> {
            if (firstAt[0] == 0) {
                firstAt[0] = System.nanoTime();
            }
            pieces.add(piece);
        });
        long returnedAt = System.nanoTime();

        assertEquals("firstsecond", String.join("", pieces));
        assertTrue(firstAt[0] != 0 && Duration.ofNanos(returnedAt - firstAt[0]).toMillis() >= 1000,
            "the first piece arrived only when the turn ended: it was held back instead of streamed");
    }

    @Test
    @DisplayName("the tools a lead is refused are the ones the published tools say rewrite source, not a list kept beside them")
    void theCodeChangingSetComesFromWhatToolsSay() {
        org.jawata.mcp.change.OperationRegistry operations = org.jawata.mcp.change.OperationRegistry.theRegistry();
        org.jawata.mcp.change.OperationRegistry.Snapshot borrowed = operations.snapshot();
        List<Map<String, Object>> published;
        try {
            org.jawata.mcp.tools.ToolRegistry registry = new org.jawata.mcp.tools.ToolRegistry();
            org.jawata.mcp.fixtures.InertShippedTools.tools().forEach(registry::register);
            published = registry.getToolDefinitions();
        } finally {
            operations.restore(borrowed);
        }

        java.util.Set<String> derived = PrincipalBrain.codeChangingTools(published);

        assertTrue(derived.containsAll(List.of("rename_symbol", "extract", "move", "change_method_signature", "organize_imports")),
            derived.toString());
        assertTrue(derived.containsAll(List.of("format", "quick_fix", "refactoring", "dependency")),
            "a tool that changes code but carries no destructiveHint was left to the lead: " + derived);
        assertTrue(java.util.Collections.disjoint(derived, List.of("inspect", "find_references", "search_symbols", "compile_workspace", "experience")),
            "a reading or checking tool was counted as rewriting source: " + derived);
        assertEquals(java.util.Set.of("x"), PrincipalBrain.codeChangingTools(List.of(
            Map.of("name", "x", "_meta", Map.of("jawata/changesCode", true)),
            Map.of("name", "y", "_meta", Map.of("jawata/changesCode", false)),
            Map.of("name", "w", "annotations", Map.of("destructiveHint", true)),
            Map.of("name", "z"))), "CONTROL: the derivation reads the published changesCode flag and nothing else");
    }

    @Test
    @DisplayName("with no brain named the agent says so and leaves no hire record")
    void withNoBrainItSaysSo() {
        PrincipalBrain brain = brain(Optional.empty());

        assertEquals(AgentFace.NO_BRAIN, ask(brain, "hello", new ArrayList<>()));
        assertEquals(List.of(), brain.records());
    }

    @Test
    @DisplayName("28h z48: while the brain is still starting, the model lookups the menu build makes answer at once instead of waiting for the start")
    void theModelLookupsDoNotWaitForAStartingBrain() throws Exception {
        Map<String, String> environment = new java.util.LinkedHashMap<>(fakeWithModels().environment());
        environment.put("FAKE_ACP_SLOW_NEW", "6000");
        PrincipalBrain brain = brain(Optional.of(new AcpBrainSession.Program(fake.command(), environment)));
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        brain.warm(ready::countDown);
        try {
            assertFalse(ready.await(2, java.util.concurrent.TimeUnit.SECONDS), "CONTROL: the brain was up already, so the lookups had nothing to wait for");
            java.util.concurrent.CompletableFuture<List<Object>> lookups = java.util.concurrent.CompletableFuture.supplyAsync(
                () -> List.of(brain.models(), brain.currentModel(), brain.currentModelValue()));

            assertEquals(List.of(List.of(), Optional.empty(), Optional.empty()), lookups.get(2, java.util.concurrent.TimeUnit.SECONDS),
                "a starting brain has confirmed no model");
            assertTrue(ready.await(30, java.util.concurrent.TimeUnit.SECONDS), "the brain did not come up");
            assertEquals(Optional.of("a"), brain.currentModelValue(), "once it is up its model is named");
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("2e W18: the person's own agent (the conversation, the side panel, the consult) says a failed answer in one sentence that names the program and its model, once: when the program answers its prompt with an error, and when its answer is only its own error line")
    void aFailedAnswerOfThePersonsAgentIsSaidInPlainWords() {
        Map<String, String> environment = new java.util.LinkedHashMap<>(fake.environment());
        environment.put("FAKE_ACP_MODELS", "grok=grok-4.7,other=Other");
        AcpBrainSession.Program onGrok = new AcpBrainSession.Program(fake.command(), environment, "cursor");
        String sentence = org.jawata.mcp.execution.BrainFailure.ofError("RetriableError: [resource_exhausted] Error").orElseThrow()
            .sentence("cursor", Optional.of("grok-4.7"));
        // the program is named as the person reads it on the Seats page
        String who = org.jawata.mcp.execution.BrainRoster.labelOf("cursor") + " (model grok-4.7) did not answer: ";
        PrincipalBrain refusing = brain(Optional.of(onGrok));
        PrincipalBrain writing = brain(Optional.of(onGrok));
        try {
            String refused = ask(refusing, "FAILERROR", new ArrayList<>());
            String written = ask(writing, "FAILTEXT", new ArrayList<>());

            assertAll(
                () -> assertEquals(sentence, refused, "a prompt the program answered with an error is not said as the one sentence"),
                () -> assertTrue(sentence.startsWith(who), "the sentence does not open with the program and its model: " + sentence),
                () -> assertTrue(written.startsWith("Error: RetriableError: [resource_exhausted] Error\n\n" + who)
                    && written.endsWith("The program's own words: \"Error: RetriableError: [resource_exhausted] Error\"."),
                    "an answer that is only the program's error line is not followed by the sentence, once: " + written));
        } finally {
            refusing.close();
            writing.close();
        }
    }

    /** The stand-in agent, offering two models and on the first (D54 (a)). */
    private AcpBrainSession.Program fakeWithModels() {
        Map<String, String> environment = new java.util.LinkedHashMap<>(fake.environment());
        environment.put("FAKE_ACP_MODELS", "a=Alpha,b=Beta");
        return new AcpBrainSession.Program(fake.command(), environment);
    }

    @Test
    @DisplayName("D54 (a): the brain reports the models it offers and the one it is on, once its session is open, and none before")
    void theBrainReportsTheModelsAndTheOneItIsOn() {
        PrincipalBrain brain = brain(Optional.of(fakeWithModels()));
        assertEquals(Optional.empty(), brain.currentModel(), "a model the brain has not confirmed is not named");
        assertEquals(List.of(), brain.models());

        ask(brain, "hello", new ArrayList<>());

        assertEquals(Optional.of("Alpha"), brain.currentModel());
        assertEquals(Optional.of("a"), brain.currentModelValue());
        assertEquals(List.of(new AcpBrainSession.Model("a", "Alpha"), new AcpBrainSession.Model("b", "Beta")), brain.models());
        brain.close();
    }

    @Test
    @DisplayName("D54 (a): a model chosen before the session opens is applied once it is open")
    void aModelChosenBeforeTheSessionOpensIsAppliedWhenItOpens() {
        PrincipalBrain brain = brain(Optional.of(fakeWithModels()));

        assertEquals(true, brain.useModel("b"), "with no session open the choice is kept for the one that opens");
        String answer = ask(brain, "WHICHMODEL", new ArrayList<>());

        assertEquals("b", answer, "the brain answered from the model it was moved to");
        assertEquals(Optional.of("Beta"), brain.currentModel());
        brain.close();
    }

    @Test
    @DisplayName("D54 (a): a model chosen while the conversation runs moves the same session, and one the brain does not offer changes nothing")
    void aModelChosenWhileTheConversationRunsMovesItAndAnUnofferedOneDoesNot() {
        PrincipalBrain brain = brain(Optional.of(fakeWithModels()));
        ask(brain, "REMEMBER:kept", new ArrayList<>());

        assertEquals(true, brain.useModel("Beta"), "a name is matched as well as a value");
        assertEquals("b", ask(brain, "WHICHMODEL", new ArrayList<>()));
        assertEquals("kept", ask(brain, "RECALL", new ArrayList<>()), "the same session, so what it was told is still known");

        assertEquals(false, brain.useModel("no-such-model"));
        assertEquals("b", ask(brain, "WHICHMODEL", new ArrayList<>()), "refused, so it stays where it was");
        brain.close();
    }

    @Test
    @DisplayName("D54 (a): a preferred model the brain does not offer leaves the session on the brain's own default and ends no conversation")
    void aPreferredModelTheBrainDoesNotOfferLeavesTheDefault() {
        PrincipalBrain brain = brain(Optional.of(fakeWithModels()));

        brain.useModel("no-such-model");
        String answer = ask(brain, "WHICHMODEL", new ArrayList<>());

        assertEquals("a", answer);
        assertEquals(Optional.of("Alpha"), brain.currentModel());
        brain.close();
    }

    @Test
    @DisplayName("a brain picked while another's session is open is not given that session's models: none until its own session opens, then its own")
    void aPickedBrainIsNotGivenTheModelsOfTheSessionStillOpen() {
        PrincipalBrain brain = brain(Optional.of(fakeWithModels()));
        ask(brain, "hello", new ArrayList<>());
        assertEquals(Optional.of("Alpha"), brain.currentModel(), "CONTROL: the first brain's session is open and names its model");
        String other = "{\"command\":[\"" + inJson(fake.command().get(0)) + "\",\"" + inJson(fake.command().get(1)) + "\"],\"env\":{\"FAKE_ACP_STATE\":\""
            + inJson(dir.toString()) + "\",\"FAKE_ACP_MODELS\":\"x=Xray,y=Yankee\"}}";

        assertEquals(true, brain.useBrain("{\"other\":" + other + "}", "other"));

        assertEquals(List.of(), brain.models(), "the session still open is the previous brain's, and its models are not the picked brain's");
        assertEquals(Optional.empty(), brain.currentModel());
        assertEquals(Optional.empty(), brain.currentModelValue());
        assertEquals(true, brain.useModel("y"), "a model picked for the brain that takes over is kept for its session, not asked of the one that goes");

        assertEquals("y", ask(brain, "WHICHMODEL", new ArrayList<>()), "the picked brain answered, on the model picked for it");
        assertEquals(List.of(new AcpBrainSession.Model("x", "Xray"), new AcpBrainSession.Model("y", "Yankee")), brain.models());
        assertEquals(Optional.of("Yankee"), brain.currentModel());
        brain.close();
    }

    @Test
    @DisplayName("D54 (a): the model the principal's setting names beside its command line is the one the session is moved to")
    void theModelTheSettingNamesIsAppliedToTheSession() {
        String setting = "{\"command\":[\"" + inJson(fake.command().get(0)) + "\",\"" + inJson(fake.command().get(1)) + "\"],\"model\":\"Beta\",\"env\":{\"FAKE_ACP_STATE\":\""
            + inJson(dir.toString()) + "\",\"FAKE_ACP_MODELS\":\"a=Alpha,b=Beta\"}}";
        PrincipalBrain brain = PrincipalBrain.over(engineWith(Map.of(PrincipalBrain.SETTING, setting)), dir);

        assertEquals("b", ask(brain, "WHICHMODEL", new ArrayList<>()));
        assertEquals(Optional.of("Beta"), brain.currentModel());
        brain.close();
    }

    @Test
    @DisplayName("D56 (f): the model the main seat's file names beside its brain is the one a new conversation starts on")
    void theModelTheMainSeatNamesIsApplied() throws Exception {
        java.nio.file.Path seats = java.nio.file.Files.createDirectories(dir.resolve("seats"));
        java.nio.file.Files.writeString(seats.resolve("main.md"), "---\nname: main\nbrain: fake\nmodel: Beta\n---\nYou are main.\n");
        String program = "{\"command\":[\"" + inJson(fake.command().get(0)) + "\",\"" + inJson(fake.command().get(1)) + "\"],\"env\":{\"FAKE_ACP_STATE\":\""
            + inJson(dir.toString()) + "\",\"FAKE_ACP_MODELS\":\"a=Alpha,b=Beta\"}}";
        PrincipalBrain brain = PrincipalBrain.over(engineWith(Map.of(Hirer.BRAINS_SETTING, "{\"fake\":" + program + "}",
            org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING, seats.toString())), dir);

        assertEquals("b", ask(brain, "WHICHMODEL", new ArrayList<>()));
        assertEquals(Optional.of("Beta"), brain.currentModel());
        brain.close();
    }

    @Test
    @DisplayName("the setting names the brain: a command line is read, text that is not one names none")
    void theSettingNamesTheBrain() {
        Optional<AcpBrainSession.Program> read = AcpBrainSession.parseProgram("{\"command\":[\"agent\",\"acp\"],\"env\":{\"K\":\"v\"}}", "");

        assertEquals(List.of("agent", "acp"), read.orElseThrow().command());
        assertEquals(Map.of("K", "v"), read.orElseThrow().environment());
        assertEquals(Optional.empty(), AcpBrainSession.parseProgram("not json", ""));
        assertEquals(Optional.empty(), AcpBrainSession.parseProgram("{\"command\":[]}", ""));
    }

    @Test
    @DisplayName("built from the engine, the principal brain reads the host setting and the engine's tools and address")
    void builtFromTheEngine() {
        // paths go into JSON text: on Windows their backslashes must be doubled, or \Users is not JSON and the setting names no brain
        String setting = "{\"command\":[\"" + inJson(fake.command().get(0)) + "\",\"" + inJson(fake.command().get(1)) + "\"],\"env\":{\"FAKE_ACP_STATE\":\""
            + inJson(dir.toString()) + "\"}}";
        List<String> pieces = new ArrayList<>();
        List<String> none = new ArrayList<>();

        PrincipalBrain.over(engineWith(Map.of(PrincipalBrain.SETTING, setting)), dir).answer("REMEMBER:x", pieces::add);
        PrincipalBrain.over(engineWith(Map.of()), dir).answer("REMEMBER:x", none::add);

        assertEquals("noted", String.join("", pieces));
        assertEquals(List.of(AgentFace.NO_BRAIN), none);
    }

    @Test
    @DisplayName("28h-bugfixes H35: main's brain, and its side discussion, run without a wall clock, as every hire does; a turn of main's longer than "
        + "thirty minutes was reaped in the middle of its work (his report 2026-12-05)")
    void mainsBrainHasNoWallClock() {
        String setting = "{\"command\":[\"" + inJson(fake.command().get(0)) + "\",\"" + inJson(fake.command().get(1)) + "\"],\"env\":{\"FAKE_ACP_STATE\":\""
            + inJson(dir.toString()) + "\"}}";
        EngineApi engine = engineWith(Map.of(PrincipalBrain.SETTING, setting));

        assertAll(
            () -> assertEquals(HiredBrain.Ceilings.none(), PrincipalBrain.over(engine, dir).ceilings(), "main"),
            () -> assertEquals(HiredBrain.Ceilings.none(), PrincipalBrain.forSide(engine, dir).ceilings(), "the side discussion"));
    }

    /** A registry or setting entry for the fake brain, offering {@code models}. */
    private String fakeOffering(String models) {
        return "{\"command\":[\"" + inJson(fake.command().get(0)) + "\",\"" + inJson(fake.command().get(1)) + "\"],\"env\":{\"FAKE_ACP_STATE\":\""
            + inJson(dir.toString()) + "\",\"FAKE_ACP_MODELS\":\"" + models + "\"}}";
    }

    @Test
    @DisplayName("28h z78: a new conversation starts on the choice the Seats page shows, brain and model, over what the seat file and the host setting name")
    void aStoredChoiceOutranksTheSeatFileAndTheSetting() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        java.nio.file.Path seats = java.nio.file.Files.createDirectories(dir.resolve("seats"));
        java.nio.file.Files.writeString(seats.resolve("main.md"), "---\nname: main\nbrain: cursor\nmodel: Xray\n---\nYou are main.\n");
        PrincipalBrain brain = PrincipalBrain.over(engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"claude-code\":" + fakeOffering("a=Alpha,b=Beta") + ",\"cursor\":" + fakeOffering("x=Xray") + "}",
            PrincipalBrain.SETTING, fakeOffering("x=Xray"),
            org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING, seats.toString(),
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "main=claude-code/Beta")), dir);

        assertEquals("b", ask(brain, "WHICHMODEL", new ArrayList<>()));
        assertEquals(Optional.of("Beta"), brain.currentModel());
        brain.close();
    }

    /** A seats folder whose settings file chooses a compaction size for main and for btw (28h-bugfixes D3), each as the Seats page stores it. */
    private Path seatsWithSizes(String mainSize, String btwSize) throws IOException {
        Path seats = Files.createDirectories(dir.resolve("seats"));
        Files.writeString(seats.resolve("main.md"), "---\nname: main\n---\nYou are main.\n");
        Files.writeString(seats.resolve("btw.md"), "---\nname: btw\n---\nA side discussion.\n");
        StringBuilder chosen = new StringBuilder("{\"seats\": {");
        if (mainSize != null) {
            chosen.append("\"main\": {\"replace_at\": \"").append(mainSize).append("\"}");
        }
        if (btwSize != null) {
            chosen.append(mainSize != null ? ", " : "").append("\"btw\": {\"replace_at\": \"").append(btwSize).append("\"}");
        }
        Files.writeString(seats.resolve(".settings.json"), chosen.append("}}").toString());
        return seats;
    }

    private org.jawata.mcp.engine.EngineApi engineOn(Path seats, String stored) {
        return engineWith(Map.of(Hirer.BRAINS_SETTING, "{\"claude-code\":" + fakeOffering("a=Alpha") + ",\"cursor\":" + fakeOffering("x=Xray") + "}",
            org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING, seats.toString(), org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), stored));
    }

    private static final String COMPACT_AT = "CLAUDE_CODE_AUTO_COMPACT_WINDOW";

    @Test
    @DisplayName("28h-bugfixes D3: main and btw are started with the compaction size chosen for each, in their own agent's environment, on a program that takes one")
    void mainAndBtwAreStartedWithTheCompactionSizeChosenForEach() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        Path seats = seatsWithSizes("256k", "768k");
        PrincipalBrain main = PrincipalBrain.over(engineOn(seats, "main=claude-code/Alpha"), dir);
        PrincipalBrain side = PrincipalBrain.forSide(engineOn(seats, "btw=claude-code/Alpha"), dir);
        PrincipalBrain onCursor = PrincipalBrain.over(engineOn(seats, "main=cursor/Xray"), dir);
        try {
            String mainHas = ask(main, "ENVOF:" + COMPACT_AT, new ArrayList<>());
            String sideHas = ask(side, "ENVOF:" + COMPACT_AT, new ArrayList<>());
            String cursorHas = ask(onCursor, "ENVOF:" + COMPACT_AT, new ArrayList<>());

            assertAll(
                () -> assertEquals("256000", mainHas, "main was not started with its size"),
                () -> assertEquals("768000", sideHas, "btw was not started with its own size"),
                () -> assertEquals("unset", cursorHas, "a program that takes no compaction size was given Claude's variable"));
        } finally {
            main.close();
            side.close();
            onCursor.close();
        }
    }

    @Test
    @DisplayName("28hb-85 (K28): main's agent is started with the file that lists what running hires hold; a held folder is in it with its holder, and gone once the hire has ended")
    void mainsAgentIsToldWhatRunningHiresHold() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain main = PrincipalBrain.over(engineOn(seatsWithSizes(null, null), "main=claude-code/Alpha"), dir);
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread hire = new Thread(() -> {
            org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
            try (org.jawata.mcp.execution.HireRegistry.Registration running = hires.begin("developer", "k28 held for main", "", "k28-main-lead", Optional.empty())) {
                hires.planOpened("plan-k28-main-holder");
                running.claim(List.of(dir.resolve("src/held").toString()));
                registered.countDown();
                release.await(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        }, "k28-main-holder");
        try {
            String named = ask(main, "ENVOF:JAWATA_HELD_FILES", new ArrayList<>());
            hire.start();
            assertTrue(registered.await(10, java.util.concurrent.TimeUnit.SECONDS), "the stand-in hire did not register");
            String whileHeld = "unset".equals(named) ? "" : java.nio.file.Files.readString(Path.of(named));
            release.countDown();
            hire.join(10_000);
            String afterwards = "unset".equals(named) ? "" : java.nio.file.Files.readString(Path.of(named));

            assertAll(
                () -> assertFalse("unset".equals(named), "main's agent was not told the file that lists what running hires hold"),
                () -> assertTrue(whileHeld.contains("/src/held\t") && whileHeld.contains("plan-k28-main-holder"),
                    "the folder the running hire holds is not in the file with its holder: " + whileHeld),
                () -> assertFalse(afterwards.contains("plan-k28-main-holder"), "the hire has ended and is still listed as a holder: " + afterwards));
        } finally {
            release.countDown();
            hire.join(10_000);
            main.close();
        }
    }

    @Test
    @DisplayName("28h-bugfixes D3: with no size chosen, or 'none', main is started without one and compacts where its program does by itself")
    void mainWithNoSizeChosenIsStartedWithoutOne() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain unchosen = PrincipalBrain.over(engineOn(seatsWithSizes(null, null), "main=claude-code/Alpha"), dir);
        String unchosenHas;
        try {
            unchosenHas = ask(unchosen, "ENVOF:" + COMPACT_AT, new ArrayList<>());
        } finally {
            unchosen.close();
        }
        PrincipalBrain none = PrincipalBrain.over(engineOn(seatsWithSizes("none", null), "main=claude-code/Alpha"), dir);
        try {
            String noneHas = ask(none, "ENVOF:" + COMPACT_AT, new ArrayList<>());
            assertAll(
                () -> assertEquals("unset", unchosenHas, "a size nobody chose was given"),
                () -> assertEquals("unset", noneHas, "'none' was given as a size"));
        } finally {
            none.close();
        }
    }

    @Test
    @DisplayName("28h z78: a stored choice the registry does not offer is said, with where to set it, and no other agent is started in its place")
    void anUnavailableStoredChoiceIsSaidNotReplaced() {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain brain = PrincipalBrain.over(engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"cursor\":" + fakeOffering("x=Xray") + "}",
            PrincipalBrain.SETTING, fakeOffering("x=Xray"),
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "main=claude-code/Beta")), dir);
        List<String> said = new ArrayList<>();

        brain.answer("hello", said::add);

        String answer = String.join("", said);
        assertTrue(answer.contains("claude-code") && answer.contains(org.jawata.mcp.execution.SeatBrains.WHERE), answer);
        brain.close();
    }

    @Test
    @DisplayName("28h z78: a side discussion starts on the stored choice of its own seat")
    void theSideDiscussionTakesItsStoredChoice() {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain side = PrincipalBrain.forSide(engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"cursor\":" + fakeOffering("x=Xray,y=Yankee") + "}",
            PrincipalBrain.SETTING, fakeOffering("a=Alpha"),
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "btw=cursor/Yankee")), dir);

        assertEquals("y", ask(side, "WHICHMODEL", new ArrayList<>()));
        side.close();
    }

    @Test
    @DisplayName("28h z78: a stored choice that cannot be read is said, and neither the seat file's agent nor the setting's is started in its place")
    void anUnreadableStoredChoiceIsSaidNotReplaced() {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain brain = PrincipalBrain.over(engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"cursor\":" + fakeOffering("x=Xray") + "}",
            PrincipalBrain.SETTING, fakeOffering("x=Xray"),
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "this is not a seat map")), dir);
        List<String> said = new ArrayList<>();

        brain.answer("hello", said::add);

        String answer = String.join("", said);
        assertTrue(answer.contains("could not be read") && answer.contains(org.jawata.mcp.execution.SeatBrains.WHERE), answer);
        brain.close();
    }

    @Test
    @DisplayName("28h z78: a stored choice that names no model starts on the model the brain registry names for that brain, as a hire does")
    void aStoredChoiceWithNoModelTakesTheRegistrys() {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        String offering = fakeOffering("x=Xray,y=Yankee");
        PrincipalBrain brain = PrincipalBrain.over(engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"cursor\":" + offering.substring(0, offering.length() - 1) + ",\"model\":\"Yankee\"}}",
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "main=cursor")), dir);

        assertEquals("y", ask(brain, "WHICHMODEL", new ArrayList<>()));
        brain.close();
    }

    private static String inJson(String text) {
        return text.replace("\\", "\\\\");
    }

    private static EngineApi engineWith(Map<String, String> settings) {
        return new EngineApi() {
            @Override public ToolCalls tools() {
                return new ToolCalls() {
                    @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                        throw new UnsupportedOperationException();
                    }
                    @Override public List<Map<String, Object>> getToolDefinitions() {
                        return List.of(Map.of("name", "inspect"), Map.of("name", "rename_symbol"));
                    }
                };
            }
            @Override public EngineState state() {
                return null;
            }
            @Override public PersonChannel person() {
                return null;
            }
            @Override public EngineSettings settings() {
                return key -> Optional.ofNullable(settings.get(key));
            }
            @Override public HostCapabilities host() {
                return null;
            }
            @Override public Optional<McpEndpoint> mcp() {
                return Optional.empty();
            }
        };
    }

    @Test
    @DisplayName("28h-bugfixes 1a M2: with autocontinue off main edits code itself (Decision F): its write is kept, nothing is corrected, and its own shell stays withheld; switched on, the next turn withholds its editors too")
    void withAutocontinueOffMainEditsCode() throws Exception {
        Path foo = Files.createDirectories(dir.resolve("src")).resolve("Foo.java");
        Files.writeString(foo, "class Foo {}\n");
        git(dir, "init", "-q");
        git(dir, "config", "core.autocrlf", "false");
        git(dir, "add", "src/Foo.java");
        git(dir, "commit", "-q", "-m", "base");
        PrincipalBrain brain = brain(Optional.of(fake));
        try {
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.SINGLE, "");
            String code = ask(brain, "OWNWRITE:" + foo, new ArrayList<>());
            String withheldOff = ask(brain, "WITHHELD", new ArrayList<>());
            String renameOff = ask(brain, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            String ownShellOff = ask(brain, "SHELL:ls", new ArrayList<>());
            brain.autonomyChanged(org.jawata.mcp.execution.Mode.TEAM, "");
            String withheldOn = ask(brain, "WITHHELD", new ArrayList<>());
            assertAll(
                () -> assertEquals("changed by the brain\n", Files.readString(foo), "main's code write was put back with autocontinue off"),
                () -> assertFalse(code.contains("Put back") || code.contains("Do not edit code"), "main was corrected for editing with autocontinue off: " + code),
                () -> assertTrue(withheldOff.contains("Bash") && !withheldOff.contains("\"Edit\""), "off: the own shell must be withheld, the editors not: " + withheldOff),
                // 28h-bugfixes H34: main with autocontinue off started two background agents of its own on 2026-12-05; it must not hold them
                () -> assertTrue(withheldOff.contains("\"Agent\"") && withheldOff.contains("\"Task\""), "off: main was left its own agents: " + withheldOff),
                () -> assertEquals("permission:allow_once", renameOff, "off: main was refused a jawata refactoring"),
                () -> assertEquals("permission:reject_once", ownShellOff, "off: main's brain ran its own shell"),
                () -> assertTrue(withheldOn.contains("\"Edit\"") && withheldOn.contains("Bash"), "on: the editors and the shell must be withheld at the next turn: " + withheldOn));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1a M6: a brain that cannot be loaded says which one and why: a refused login, a missing program, a missing model")
    void aBrainThatCannotBeLoadedSaysWhichAndWhy() {
        PrincipalBrain login = brain(Optional.of(new AcpBrainSession.Program(fake.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_LOGIN", "never"))));
        PrincipalBrain missing = brain(Optional.of(new AcpBrainSession.Program(List.of(dir.resolve("no-such-program").toString()), Map.of())));
        PrincipalBrain noModel = brain(Optional.of(fakeWithModels()));
        PrincipalBrain fine = brain(Optional.of(fake));
        try {
            ask(login, "hello", new ArrayList<>());
            ask(missing, "hello", new ArrayList<>());
            noModel.useModel("Zulu-does-not-exist");
            ask(noModel, "hello", new ArrayList<>());
            ask(fine, "hello", new ArrayList<>());
            assertAll(
                () -> assertTrue(login.loadFailure().orElse("").contains("press Connect"), "login: " + login.loadFailure()),
                () -> assertTrue(missing.loadFailure().orElse("").contains("no-such-program"), "program: " + missing.loadFailure()),
                () -> assertTrue(noModel.loadFailure().orElse("").contains("Zulu-does-not-exist"), "model: " + noModel.loadFailure()),
                () -> assertEquals(Optional.empty(), fine.loadFailure(), "CONTROL: a brain that loaded reports a failure"));
        } finally {
            login.close();
            missing.close();
            noModel.close();
            fine.close();
        }
    }

    private EngineApi engineForAConsult(String mainVendor, String consultantVendor) throws IOException {
        Path seats = Files.createDirectories(dir.resolve("consult-seats"));
        Files.writeString(seats.resolve("main.md"), "---\nname: main\n---\nYou are main.\n");
        Files.writeString(seats.resolve("consultant.md"), "---\nname: consultant\ncommand: consult\n---\nTHE-MAIN-STANCE of the consultant.\n");
        String offered = fakeOffering("x=Xray,y=Yankee");
        String main = fakeOffering("a=Alpha");
        return engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"claude-code\":" + offered.substring(0, offered.length() - 1) + ",\"vendor\":\"" + consultantVendor + "\"}}",
            PrincipalBrain.SETTING, main.substring(0, main.length() - 1) + ",\"vendor\":\"" + mainVendor + "\"}",
            org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING, seats.toString(),
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "consultant=claude-code/Yankee"));
    }

    @Test
    @DisplayName("28h-bugfixes 1a M7: the consultant runs on its stored program and model, with its own instructions, and reads only: no editor, no write tool")
    void theConsultantRunsOnItsStoredChoiceAndReadsOnly() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain consultant = PrincipalBrain.forConsult(engineForAConsult("anthropic", "xai"), dir);
        try {
            String stance = ask(consultant, "ASKSTANCE", new ArrayList<>());
            String model = ask(consultant, "WHICHMODEL", new ArrayList<>());
            String withheld = ask(consultant, "WITHHELD", new ArrayList<>());
            String analysis = ask(consultant, "CALL:mcp__jawata__inspect", new ArrayList<>());
            String write = ask(consultant, "CALL:mcp__jawata__rename_symbol", new ArrayList<>());
            assertAll(
                () -> assertEquals("y", model, "not the stored model"),
                () -> assertEquals("with stance", stance, "the consultant was not sent its instructions"),
                () -> assertEquals(Optional.of("Yankee"), consultant.currentModel()),
                () -> assertTrue(withheld.contains("Edit") && withheld.contains("Bash"), "own editors or shell kept: " + withheld),
                () -> assertEquals("permission:allow_once", analysis, "an analysis tool was refused"),
                () -> assertEquals("permission:reject_once", write, "a tool that changes code was allowed"));
        } finally {
            consultant.close();
        }
    }

    @Test
    @DisplayName("28h-bugfixes H11: main's vendor is that of the agent the Seats page stores for main, not an older main setting: the consult starts when main is stored on another vendor")
    void mainsVendorIsTheOneItsStoredChoiceRunsOn() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        Path seats = Files.createDirectories(dir.resolve("h11-seats"));
        Files.writeString(seats.resolve("main.md"), "---\nname: main\n---\nYou are main.\n");
        Files.writeString(seats.resolve("consultant.md"), "---\nname: consultant\ncommand: consult\n---\nTHE-MAIN-STANCE of the consultant.\n");
        String offered = fakeOffering("x=Xray,y=Yankee");
        String main = fakeOffering("a=Alpha");
        EngineApi engine = engineWith(Map.of(
            Hirer.BRAINS_SETTING, "{\"cursor\":" + offered.substring(0, offered.length() - 1) + ",\"vendor\":\"xai\"},"
                + "\"claude-code\":" + main.substring(0, main.length() - 1) + ",\"vendor\":\"anthropic\"}}",
            PrincipalBrain.SETTING, main.substring(0, main.length() - 1) + ",\"vendor\":\"xai\"}",
            org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING, seats.toString(),
            org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name(), "consultant=cursor/Yankee;main=claude-code/Alpha"));
        PrincipalBrain consultant = PrincipalBrain.forConsult(engine, dir);
        try {
            String said = ask(consultant, "WHICHMODEL", new ArrayList<>());
            assertEquals("y", said, "the consult was refused although main is stored on another vendor: " + said);
        } finally {
            consultant.close();
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1a M7: the consultant on main's own company is not started, and the person is told why")
    void theConsultantOnMainsOwnVendorIsRefused() throws Exception {
        org.jawata.mcp.execution.SeatBrains.uninstall();
        PrincipalBrain consultant = PrincipalBrain.forConsult(engineForAConsult("xai", "xai"), dir);
        try {
            String said = ask(consultant, "WHICHMODEL", new ArrayList<>());
            assertTrue(said.contains("main's own vendor"), said);
        } finally {
            consultant.close();
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1a M7: a consult's calls reach only reading tools: no write, shell, hire, git or publish, files only to read and search")
    void aConsultsCallsReachOnlyReading() throws Exception {
        org.jawata.mcp.execution.ConsultAccess.mark("m7-consult-key");
        try {
            com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
            java.util.function.BiFunction<String, String, Boolean> refused = (tool, arguments) -> {
                try {
                    return org.jawata.mcp.execution.ConsultAccess.refuse("m7-consult-key", tool, json.readTree(arguments)).isPresent();
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            };
            assertAll(
                () -> assertTrue(refused.apply("shell", "{}"), "shell"),
                () -> assertTrue(refused.apply("hire", "{}"), "hire"),
                () -> assertTrue(refused.apply("git", "{}"), "git"),
                () -> assertTrue(refused.apply("publish", "{}"), "publish"),
                () -> assertTrue(org.jawata.mcp.execution.ConsultAccess.hidden("m7-consult-key", "publish"), "publish is listed"),
                () -> assertTrue(refused.apply("rename_symbol", "{}"), "a refactoring"),
                () -> assertTrue(refused.apply("files", "{\"action\":\"write\"}"), "files write"),
                () -> assertTrue(refused.apply("experience", "{\"kind\":\"record\"}"), "store write"),
                () -> assertFalse(refused.apply("files", "{\"action\":\"read\"}"), "files read"),
                () -> assertFalse(refused.apply("files", "{\"action\":\"search\"}"), "files search"),
                () -> assertFalse(refused.apply("find_references", "{}"), "analysis"),
                () -> assertFalse(refused.apply("experience", "{\"kind\":\"recall\"}"), "recall"),
                () -> assertTrue(org.jawata.mcp.execution.ConsultAccess.hidden("m7-consult-key", "shell"), "shell is listed"),
                () -> assertFalse(org.jawata.mcp.execution.ConsultAccess.hidden("m7-consult-key", "files"), "files is not listed"),
                () -> assertTrue(org.jawata.mcp.execution.ConsultAccess.refuse("another-key", "shell", json.readTree("{}")).isEmpty(),
                    "CONTROL: another caller is decided here"));
        } finally {
            org.jawata.mcp.execution.ConsultAccess.unmark("m7-consult-key");
        }
    }
}
