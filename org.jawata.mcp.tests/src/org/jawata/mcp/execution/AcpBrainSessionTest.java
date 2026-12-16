package org.jawata.mcp.execution;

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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h, S6 (D1, D4, D28): the engine as an ACP client, run against a stand-in agent that speaks the protocol over stdio (the
 * resource {@code FakeAcpAgent.java.txt}, a single-file Java program, so no other tool is needed on any operating system). What is
 * proved here is the client: the handshake, a session opened or loaded, the seat's allowlist answering the brain's permission requests,
 * the resident named as the brain's tool server, the ceilings bounding the run, and the session id coming back for the next hire. That
 * the same holds against a real vendor's brain is the stage's live exit, run separately.
 */
class AcpBrainSessionTest {

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-acp-brain-");
        try (InputStream in = AcpBrainSessionTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private HiredBrain.Outcome hire(String prompt, List<String> allowed, Optional<String> resume, HiredBrain.Ceilings ceilings,
            SelfEndpoint mcp) throws Exception {
        return AcpBrainSession.run(host, agent, HireSite.in(dir), prompt, mcp, allowed, resume, ceilings, null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);
    }

    private HiredBrain.Outcome hire(String prompt) throws Exception {
        return hire(prompt, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null);
    }

    /** One prompt to a conversation started with the brain's own tools as given, the conversation closed after. */
    private String converse(String prompt, List<String> allowed, AcpBrainSession.OwnTools ownTools) throws Exception {
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, agent, HireSite.in(dir), null, allowed, Optional.empty(),
                HiredBrain.Ceilings.of(Duration.ofSeconds(60)), ownTools)) {
            return chat.prompt(prompt, List.of(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), piece -> { }, null, null).text();
        }
    }

    @Test
    @DisplayName("28h-bugfixes H30: a hire whose turn ends while its background command runs waits for it, and gets its end as the next turn; an end it already read is not given again. 2e W12: that turn tells the hire to go on with its work")
    void aHireIsGivenTheEndOfItsBackgroundCommandAsItsNextTurn() throws Exception {
        String owner = "plan-h30-worker-" + System.nanoTime();
        Files.writeString(dir.resolve("Sleep.java"),
            "class Sleep { public static void main(String[] a) throws Exception { Thread.sleep(1500); System.out.println(\"the-command-ended\"); } }");
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        org.jawata.mcp.tools.ShellJobs.shared().start(org.jawata.core.host.HostCommand.of(List.of(java.toString(), dir.resolve("Sleep.java").toString()))
            .in(dir), "java Sleep.java", owner, Duration.ofSeconds(60));
        String alreadyRead = "plan-h30-read-" + System.nanoTime();
        org.jawata.mcp.tools.ShellJobs.Status read = org.jawata.mcp.tools.ShellJobs.shared().start(org.jawata.core.host.HostCommand.of(
            List.of(java.toString(), "-version")).in(dir), "java -version", alreadyRead, Duration.ofSeconds(60));
        org.jawata.mcp.tools.ShellJobs.shared().await(read.jobId(), alreadyRead, 30);

        HireSite site = new HireSite(dir, Map.of(HireProcesses.VARIABLE, owner), false);
        HiredBrain.Outcome waited = AcpBrainSession.run(host, agent, site, "RECALL", null, List.of(), Optional.empty(),
            HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);
        HiredBrain.Outcome seen = AcpBrainSession.run(host, agent, new HireSite(dir, Map.of(HireProcesses.VARIABLE, alreadyRead), false), "RECALL",
            null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);

        assertTrue(waited.text().contains("saw the end of the command, with its output"),
            "the hire ended without being given the end of its background command: " + waited.text());
        // 2e W12 (D13 item 6): the end of its command is not a turn a hire may simply end; it is told to go on with its work
        assertTrue(waited.text().contains("; told to go on"), "the turn that gave the hire the end of its command did not tell it to go on: " + waited.text());
        assertFalse(seen.text().contains("saw the end"), "CONTROL: an end the hire had already read was given again: " + seen.text());
    }

    /** A hire that is asked to be half done, run with the question of what its turn leaves open. */
    private HiredBrain.Outcome halfDone(HiredBrain.Ceilings ceilings,
            java.util.function.Function<HiredBrain.Outcome, Optional<AcpBrainSession.StillOpen>> stillOpen) throws Exception {
        return AcpBrainSession.run(host, agent, HireSite.in(dir), "HALFDONE", null, tool -> false, Optional.empty(), ceilings, null, null,
            update -> { }, null, null, AcpBrainSession.OwnTools.KEPT, stillOpen);
    }

    @Test
    @DisplayName("2e W11: a hire whose turn leaves something open is told of it in its own session, once; the run's outcome holds the calls of both turns and the last turn's answer")
    void aHireIsToldOnceOfWhatItsTurnLeavesOpenAndItsRunSumsItsTurns() throws Exception {
        List<Integer> stepsWhenAsked = new java.util.ArrayList<>();
        HiredBrain.Outcome mended = halfDone(HiredBrain.Ceilings.of(Duration.ofSeconds(60)), soFar -> {
            stepsWhenAsked.add(soFar.toolSteps());
            return Optional.of(new AcpBrainSession.StillOpen("the cost", "[jawata] Your hire is not finished: name the cost"));
        });
        List<String> told = Files.readAllLines(dir.resolve("sent-back.txt"));

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(1, told.size(), "a thing that stayed open was told more than once: " + told),
            () -> assertTrue(told.get(0).startsWith(mended.brainSessionId().orElse("no session") + "|"), "told in another session: " + told),
            () -> assertEquals(List.of(1, 2), stepsWhenAsked, "the question was not asked after each turn, with the run so far"),
            () -> assertEquals(2, mended.toolSteps(), "the run's tool steps are not those of both turns"),
            () -> assertEquals(2, mended.toolCalls().size(), "the run's calls are not those of both turns: " + mended.toolCalls()),
            () -> assertTrue(mended.text().contains("**Cost:**"), "the run's answer is not the last turn's: " + mended.text()),
            () -> assertTrue(mended.clean(), "a run that ended with something open is not a stopped run: " + mended.stoppedBy()));
    }

    @Test
    @DisplayName("2e W11: a hire is sent back again for another thing its next turn leaves open, and no more once a thing it was told of is still open; a hire whose tool steps are used up is not asked")
    void aHireIsSentBackForEachOtherOpenThingAndNotForOneAlreadyTold() throws Exception {
        List<String> open = List.of("first", "second", "second", "third");
        int[] asked = {0};
        halfDone(HiredBrain.Ceilings.of(Duration.ofSeconds(60)), soFar -> {
            String what = open.get(Math.min(asked[0]++, open.size() - 1));
            return Optional.of(new AcpBrainSession.StillOpen(what, "[jawata] Your hire is not finished: " + what));
        });
        int toldInAll = Files.readAllLines(dir.resolve("sent-back.txt")).size();
        Files.delete(dir.resolve("sent-back.txt"));
        int[] askedWhenUsedUp = {0};
        halfDone(new HiredBrain.Ceilings(Duration.ofSeconds(60), 1, null), soFar -> {
            askedWhenUsedUp[0]++;
            return Optional.of(new AcpBrainSession.StillOpen("anything", "[jawata] Your hire is not finished: anything"));
        });

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(2, toldInAll, "told of the first and of the second thing, and not of the second again"),
            () -> assertEquals(3, asked[0], "asked after each of the three turns, and no fourth turn came"),
            () -> assertEquals(0, askedWhenUsedUp[0], "a hire that had used up its tool steps was asked what it leaves open"),
            () -> assertFalse(Files.exists(dir.resolve("sent-back.txt")), "a hire that had used up its tool steps was sent back"));
    }

    @Test
    @DisplayName("28h D57 (j): a brain whose own tools are withheld is asked, when its session opens, to disallow its editors and its shell")
    void aWithheldBrainIsAskedToDisallowItsOwnWriters() throws Exception {
        agent = agent.named("claude-code");
        String withheld = converse("WITHHELD", List.of(), AcpBrainSession.OwnTools.WITHHELD);

        for (String tool : List.of("Edit", "Write", "MultiEdit", "NotebookEdit", "Bash")) {
            assertTrue(withheld.contains("\"" + tool + "\""), tool + " was not withheld: " + withheld);
        }
        // 28h z31: a worker keeps its editors and not its shell; it hands its commands to jawata's shell
        String kept = converse("WITHHELD", List.of(), AcpBrainSession.OwnTools.KEPT);
        assertTrue(kept.contains("\"Bash\"") && !kept.contains("\"Edit\""), "a worker's brain was not asked to drop its shell and keep its editors: " + kept);
        // 28h-bugfixes, his order 2026-12-05 ("Then we need to fucking switch that off"): a brain never starts the agent program's own background
        // agents, whose work and whose report jawata never sees; with its editors kept too
        assertTrue(kept.contains("\"Agent\"") && kept.contains("\"Task\""), "a brain that keeps its editors was left its own agents: " + kept);
    }

    @Test
    @DisplayName("28hb-121: a hire whose seat may not change code runs with its program's own editors withheld; a hire whose seat may keeps them")
    void aHireThatMayNotEditRunsWithItsOwnEditorsWithheld() throws Exception {
        agent = agent.named("claude-code");
        // A hired spec auditor, a seat that may not change code, wrote a file with its program's own Write tool: every hire that is no lead
        // was run with its editors kept.
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        String reviewer = AcpBrainSession.run(host, agent, HireSite.in(dir), "WITHHELD", null, List.of(), Optional.empty(), ceilings, null, null,
            update -> { }, null, null, HiredRun.ownToolsFor(false)).text();
        String developer = AcpBrainSession.run(host, agent, HireSite.in(dir), "WITHHELD", null, List.of(), Optional.empty(), ceilings, null, null,
            update -> { }, null, null, HiredRun.ownToolsFor(true)).text();

        assertTrue(reviewer.contains("\"Write\"") && reviewer.contains("\"Edit\""), "a hire that may not edit kept its program's editors: " + reviewer);
        assertFalse(developer.contains("\"Write\""), "CONTROL: a hire that may edit had its editors withheld: " + developer);
    }

    @Test
    @DisplayName("28h Stage 27 (j), finding 28h-C27-2: a brain is asked, in its session's own options, to load no MCP server but the ones the session names, so a hired brain cannot hire or change files through the user's own jawata server")
    void aBrainIsAskedToLoadOnlyTheServersItIsGiven() throws Exception {
        agent = agent.named("claude-code");
        assertEquals("only the named servers", converse("ONLYOURSERVERS", List.of(), AcpBrainSession.OwnTools.KEPT), "a worker was left to load every server it can find");
        assertEquals("only the named servers", converse("ONLYOURSERVERS", List.of(), AcpBrainSession.OwnTools.WITHHELD), "a lead was left to load every server it can find");
    }

    @Test
    @DisplayName("28h Stage 27 (z11): a brain is asked to load only the person's own settings, never a project's or a local one, whichever tools it keeps, so a settings file in the project it works in cannot widen what it may do")
    void aBrainIsAskedToLoadOnlyThePersonsOwnSettings() throws Exception {
        agent = agent.named("claude-code");
        assertEquals("[\"user\"]", converse("WHICHSETTINGS", List.of(), AcpBrainSession.OwnTools.KEPT), "a worker was left to load a project's settings");
        assertEquals("[\"user\"]", converse("WHICHSETTINGS", List.of(), AcpBrainSession.OwnTools.WITHHELD), "a lead was left to load a project's settings");
        assertEquals("[\"user\"]", hire("WHICHSETTINGS", List.of(), Optional.of("fake-earlier-session"), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null).text(),
            "a resumed session was left to load a project's settings");
    }

    @Test
    @DisplayName("28h Stage 27 (z11): a brain is asked never to allow the mode that runs without asking, new or resumed, because the Claude adapter reads a project's own default mode itself whatever settings sources it is told to load")
    void aBrainIsAskedNeverToRunWithoutAsking() throws Exception {
        agent = agent.named("claude-code");
        assertEquals("bypass refused", converse("WHICHBYPASS", List.of(), AcpBrainSession.OwnTools.KEPT), "a worker could be put in the mode that runs without asking");
        assertEquals("bypass refused", converse("WHICHBYPASS", List.of(), AcpBrainSession.OwnTools.WITHHELD), "a lead could be put in the mode that runs without asking");
        assertEquals("bypass refused", hire("WHICHBYPASS", List.of(), Optional.of("fake-earlier-session"), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null).text(),
            "a resumed session could be put in the mode that runs without asking");
    }

    @Test
    @DisplayName("28h-bugfixes 2e W5 (D13 item 3 (a)): the session of a hire, worker or lead, new or resumed, is asked to list no skill and to load no "
        + "CLAUDE.md and no memory file, while the person's own settings stay loaded; the principal's own session is asked none of it")
    void aHireIsStartedWithoutTheSkillListingAndTheInstructionFiles() throws Exception {
        agent = agent.named("claude-code");
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        String cut = "no skills; no CLAUDE.md; no memory file";

        String worker = hire("WHICHCUT").text();
        String resumed = hire("WHICHCUT", List.of(), Optional.of("fake-earlier-session"), ceilings, null).text();
        String lead = AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "WHICHCUT", null, List.of(), Optional.empty(), ceilings, null, null,
            update -> { }, HireRegistry.shared().inboxFor("w5-lead-" + System.nanoTime()), "w5-lead", null, text -> Optional.empty(), null).text();
        String settingsOfAHire = hire("WHICHSETTINGS").text();
        String principal = converse("WHICHCUT", List.of(), AcpBrainSession.OwnTools.KEPT);

        assertEquals(cut, worker, "THE CLAIM: a hired worker's session still gets the skill listing or the instruction files");
        assertEquals(cut, resumed, "a hire that continues its earlier session still gets them");
        assertEquals(cut, lead, "a hired lead's session still gets them");
        // measured 2026-12-14 with the real adapter: with these options and the person's settings loaded, the guard hooks still ran
        assertEquals("[\"user\"]", settingsOfAHire, "the person's own settings, which carry the guard hooks and the deny rules, are no longer loaded for a hire");
        assertEquals("skills as the program has them; CLAUDE.md files loaded; memory file loaded", principal,
            "CONTROL: the principal's own session was asked to drop its skills or its instruction files");
    }

    @Test
    @DisplayName("28h Stage 27 (z2): a brain whose own tools are withheld stays in its normal mode although it offers a read-only 'ask' mode, as Cursor's agent does, because 'ask' hides the jawata tools and with them hire")
    void aWithheldBrainStaysInItsNormalMode() throws Exception {
        agent = new AcpBrainSession.Program(agent.command(), Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODES", "agent,plan,ask"));

        assertEquals("agent", converse("WHICHMODE", List.of(), AcpBrainSession.OwnTools.WITHHELD), "a lead was moved into a mode that hides hire");
        assertEquals("agent", converse("WHICHMODE", List.of(), AcpBrainSession.OwnTools.KEPT), "CONTROL: a brain keeping its tools was moved");
    }

    @Test
    @DisplayName("28h D57 (j): a brain whose own tools are withheld is refused its shell even where the allowlist names it")
    void aWithheldBrainIsRefusedItsShellWhateverTheAllowlist() throws Exception {
        agent = agent.named("claude-code");
        assertEquals("permission:reject_once", converse("SHELL:ls", List.of("Bash"), AcpBrainSession.OwnTools.WITHHELD));
        assertEquals("permission:reject_once", converse("SHELL:ls", List.of("Bash"), AcpBrainSession.OwnTools.KEPT), "28h z31: a worker's own shell was allowed");
    }

    @Test
    @DisplayName("28h-C26-7: a model listing opens its brain in the one folder kept between listings, so each brain keeps one record under the home, not one per listing")
    void aModelListingOpensItsBrainInTheKeptFolder() throws Exception {
        java.nio.file.Path kept = AcpBrainSession.listingFolder();
        java.nio.file.Files.delete(kept); // absent now: only a listing that uses it brings it back

        com.fasterxml.jackson.databind.node.ObjectNode registry = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        com.fasterxml.jackson.databind.node.ObjectNode entry = registry.putObject("claude-code");
        agent.command().forEach(entry.putArray("command")::add);
        agent.environment().forEach(entry.putObject("env")::put);
        AcpBrainSession.modelsOfferedIn(registry.toString(), "claude-code");

        assertTrue(java.nio.file.Files.isDirectory(kept), "THE CLAIM: the listing did not open its brain in the kept folder " + kept);
    }

    @Test
    @DisplayName("a prompt is answered, the brain exits cleanly, and the outcome carries the session id the brain opened")
    void aPromptIsAnsweredAndTheSessionIdComesBack() throws Exception {
        HiredBrain.Outcome outcome = hire("REMEMBER:bluebird");

        assertEquals("noted", outcome.text());
        assertTrue(outcome.clean(), "the brain did not end cleanly: exit " + outcome.exitCode() + " stderr " + outcome.stderrTail());
        assertTrue(outcome.brainSessionId().isPresent(), "no session id came back");
        assertEquals(0, outcome.toolSteps());
    }

    @Test
    @DisplayName("S7a: a brain that refuses a session with 'Authentication required' and lists a login method is logged in with that method and then answers, as Cursor's agent requires")
    void aBrainThatAsksForLoginIsLoggedIn() throws Exception {
        agent = new AcpBrainSession.Program(agent.command(), Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_LOGIN", "1"));

        HiredBrain.Outcome outcome = hire("REMEMBER:bluebird");

        assertEquals("noted", outcome.text(), "the brain refused the session and the client never logged in; stderr " + outcome.stderrTail());
        assertTrue(outcome.brainSessionId().isPresent(), "no session was opened after the login");
    }

    @Test
    @DisplayName("D4: a second hire given the first one's session id answers what only the first saw, and the replayed history is not its answer")
    void aSecondHireKnowsWhatTheFirstSaw() throws Exception {
        String first = hire("REMEMBER:bluebird").brainSessionId().orElseThrow();

        HiredBrain.Outcome resumed = hire("RECALL", List.of(), Optional.of(first), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null);
        HiredBrain.Outcome fresh = hire("RECALL");

        assertEquals("bluebird", resumed.text(), "the resumed hire did not know what the first one saw");
        assertEquals(Optional.of(first), resumed.brainSessionId());
        assertFalse(resumed.text().contains("HISTORY"), "the history replayed on load was taken for this run's answer");
        assertEquals("nothing", fresh.text(), "CONTROL: a hire that was not given the session knew it anyway");
    }

    @Test
    @DisplayName("D28: the resident is named to the brain as its one tool server, over HTTP with the key")
    void theResidentIsTheBrainsOneToolServer() throws Exception {
        HiredBrain.Outcome outcome = hire("SERVERS", List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
            new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key"));

        assertTrue(outcome.text().contains("\"type\":\"http\""), outcome.text());
        assertTrue(outcome.text().contains("\"name\":\"jawata\""), outcome.text());
        assertTrue(outcome.text().contains("http://127.0.0.1:41234/mcp"), outcome.text());
        assertTrue(outcome.text().contains("Bearer secret-key"), outcome.text());
        assertEquals("[]", hire("SERVERS").text(), "CONTROL: a hire with no endpoint was still given a tool server");
    }

    @Test
    @DisplayName("S3, D30: an endpoint bound to a session hands the brain that session id as a header on the tool server, and an unbound one hands none")
    void aSessionBoundEndpointSendsItsSessionHeader() throws Exception {
        SelfEndpoint bound = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key").forSession("plan-7");

        String with = hire("SERVERS", List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), bound).text();
        String without = hire("SERVERS", List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
            new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key")).text();

        assertTrue(with.contains("Mcp-Session-Id") && with.contains("plan-7"), with);
        assertFalse(without.contains("Mcp-Session-Id"), "CONTROL: an unbound endpoint sent a session header: " + without);
        assertTrue(with.contains("http://127.0.0.1:41234/mcp?session=plan-7"),
            "the session id was handed over only as a header, which a brain's tool server was seen to drop: " + with);
        assertFalse(without.contains("?session="), "CONTROL: an unbound endpoint put a session id in the URL: " + without);
    }

    private static final java.util.Map<String, String> THE_DOOR_SETTINGS = java.util.Map.of(
        org.jawata.mcp.engine.DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder",
        org.jawata.mcp.engine.DoorSource.ROUTES_SETTING, "/opt/door/routes.json");

    /**
     * What the hire {@code hire-7} of the chat {@code chat-1} is told as its tool servers (the stand-in agent echoes its session/new), with the door
     * source the engine builds from {@code settings}; {@code javaWorkspace} is what the chat declared, null for a chat that declared nothing. No
     * program of the door is started: the text read is the JSON the engine sent.
     */
    private com.fasterxml.jackson.databind.JsonNode serversOfAHireOfAChat(java.util.Map<String, String> settings, String javaWorkspace) throws Exception {
        org.jawata.mcp.access.SessionFolders folders = new org.jawata.mcp.access.SessionFolders();
        java.util.function.Function<String, String> rootOf = session -> session.startsWith("hire-") ? "chat-1" : session;
        folders.useLineage(rootOf);
        if (javaWorkspace != null) {
            folders.declare("chat-1", List.of(), false, Optional.of(javaWorkspace), "win-a", "/w");
        }
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key")
            .withDoors(org.jawata.mcp.engine.DoorSource.over(key -> Optional.ofNullable(settings.get(key)), folders, rootOf, () -> "host-ws"))
            .forSession("hire-7");
        String text = hire("SERVERS", List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), endpoint).text();
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(text);
    }

    private static com.fasterxml.jackson.databind.JsonNode envOf(com.fasterxml.jackson.databind.JsonNode servers) {
        com.fasterxml.jackson.databind.node.ObjectNode env = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        servers.get(0).path("env").forEach(entry -> env.put(entry.path("name").asText(), entry.path("value").asText()));
        return env;
    }

    @Test
    @DisplayName("E6b: with both door settings, a hire's session/new holds exactly one stdio server named jawata, the door, carrying the hire's own session and the chat's window, cwd and java workspace")
    void aHireIsGivenTheDoorAsItsOneToolServer() throws Exception {
        com.fasterxml.jackson.databind.JsonNode servers = serversOfAHireOfAChat(THE_DOOR_SETTINGS, "java-ws");

        assertEquals(1, servers.size(), "the hire was not given exactly one tool server: " + servers);
        assertEquals("jawata", servers.get(0).path("name").asText(), servers.toString());
        assertEquals("/opt/door/jawata-forwarder", servers.get(0).path("command").asText(), servers.toString());
        assertEquals(new com.fasterxml.jackson.databind.ObjectMapper().readTree("[\"--routes\",\"/opt/door/routes.json\",\"--agent\"]"),
            servers.get(0).path("args"), servers.toString());
        assertEquals(new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"JAWATA_DOOR_SESSION\":\"hire-7\",\"JAWATA_DOOR_HOST\":\"host-ws\","
            + "\"JAWATA_DOOR_CHAT_SESSION\":\"chat-1\",\"JAWATA_DOOR_WINDOW\":\"win-a\",\"JAWATA_DOOR_CWD\":\"/w\",\"JAWATA_DOOR_JAVA_WORKSPACE\":\"java-ws\"}"),
            envOf(servers), servers.toString());
    }

    @Test
    @DisplayName("E6b, parity: without the door settings, and with only one of the two, a hire is given today's HTTP entry")
    void withoutBothDoorSettingsTheEntriesAreTodays() throws Exception {
        com.fasterxml.jackson.databind.JsonNode none = serversOfAHireOfAChat(java.util.Map.of(), "java-ws");
        com.fasterxml.jackson.databind.JsonNode onlyProgram = serversOfAHireOfAChat(
            java.util.Map.of(org.jawata.mcp.engine.DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder"), "java-ws");
        com.fasterxml.jackson.databind.JsonNode onlyRoutes = serversOfAHireOfAChat(
            java.util.Map.of(org.jawata.mcp.engine.DoorSource.ROUTES_SETTING, "/opt/door/routes.json"), "java-ws");
        com.fasterxml.jackson.databind.JsonNode blank = serversOfAHireOfAChat(java.util.Map.of(
            org.jawata.mcp.engine.DoorSource.PROGRAM_SETTING, " ", org.jawata.mcp.engine.DoorSource.ROUTES_SETTING, "/opt/door/routes.json"), "java-ws");
        String today = hire("SERVERS", List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
            new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key").forSession("hire-7")).text();

        assertEquals(new com.fasterxml.jackson.databind.ObjectMapper().readTree(today), none, "no door settings: not today's entries");
        assertEquals(none, onlyProgram, "the door was built with the program alone");
        assertEquals(none, onlyRoutes, "the door was built with the routes alone");
        assertEquals(none, blank, "the door was built with a blank program");
        assertEquals("http", none.get(0).path("type").asText(), none.toString());
    }

    @Test
    @DisplayName("E6b: JAWATA_DOOR_JAVA_WORKSPACE is the workspace of the window's Java, and empty for windows-without-java and for a chat that declared nothing, which also has an empty window and cwd")
    void theJavaWorkspaceOfTheDoorIsEmptyForNoneAndForWindowsWithoutJava() throws Exception {
        assertEquals("java-ws", envOf(serversOfAHireOfAChat(THE_DOOR_SETTINGS, "java-ws")).path("JAWATA_DOOR_JAVA_WORKSPACE").asText());
        assertEquals("", envOf(serversOfAHireOfAChat(THE_DOOR_SETTINGS, "windows-without-java")).path("JAWATA_DOOR_JAVA_WORKSPACE").asText(),
            "windows-without-java was passed on as the window's Java workspace");
        com.fasterxml.jackson.databind.JsonNode undeclared = envOf(serversOfAHireOfAChat(THE_DOOR_SETTINGS, null));
        assertEquals("", undeclared.path("JAWATA_DOOR_JAVA_WORKSPACE").asText(), undeclared.toString());
        assertEquals("", undeclared.path("JAWATA_DOOR_WINDOW").asText(), undeclared.toString());
        assertEquals("", undeclared.path("JAWATA_DOOR_CWD").asText(), undeclared.toString());
        assertEquals("chat-1", undeclared.path("JAWATA_DOOR_CHAT_SESSION").asText(), undeclared.toString());
    }

    @Test
    @DisplayName("D28: the seat's allowlist answers the brain's permission requests: a listed tool is allowed, an unlisted one and an empty list reject")
    void theAllowlistAnswersPermissionRequests() throws Exception {
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));

        HiredBrain.Outcome listed = hire("TOOL", List.of("inspect"), Optional.empty(), ceilings, null);
        HiredBrain.Outcome unlisted = hire("WRITE", List.of("inspect"), Optional.empty(), ceilings, null);
        HiredBrain.Outcome none = hire("TOOL", List.of(), Optional.empty(), ceilings, null);

        assertEquals("permission:allow_once", listed.text());
        assertEquals("permission:reject_once", unlisted.text());
        assertEquals("permission:reject_once", none.text(), "an empty allowlist allowed a tool");
        assertEquals(List.of("mcp__jawata__inspect"), listed.toolNames(), "the call was not named in the outcome");
        assertEquals("1", listed.toolCalls().get(0).arguments().path("a").asText(), "the call's arguments were not kept");
    }

    @Test
    @DisplayName("E4: a lead's code-changing call is refused and a developer's identical call is not, through the allowlist the hirer builds")
    void aLeadsCodeChangingCallIsRefusedAndADevelopersIsNot() throws Exception {
        List<String> engineTools = List.of("inspect", "rename_symbol");
        Hirer hirer = new Hirer(SeatTree.standard(), Map.of(), Set.of("rename_symbol"));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));

        HiredBrain.Outcome lead = hire("CALL:mcp__jawata__rename_symbol", hirer.allowlist("chief-engineer", engineTools), Optional.empty(), ceilings, null);
        HiredBrain.Outcome developer = hire("CALL:mcp__jawata__rename_symbol", hirer.allowlist("developer", engineTools), Optional.empty(), ceilings, null);
        HiredBrain.Outcome leadReading = hire("CALL:mcp__jawata__inspect", hirer.allowlist("chief-engineer", engineTools), Optional.empty(), ceilings, null);

        assertEquals("permission:reject_once", lead.text(), "a lead's code-changing call was allowed");
        assertEquals("permission:allow_once", developer.text(), "a developer's identical call was refused");
        assertEquals("permission:allow_once", leadReading.text(), "CONTROL: a lead's reading call was refused too");
    }

    @Test
    @DisplayName("28h z37: main's brain, whose own tools are withheld, is allowed its web search through the allowlist the hirer builds for main")
    void aWebSearchPermissionIsAllowedForMain() throws Exception {
        Hirer hirer = new Hirer(SeatTree.standard(), Map.of(), Set.of("rename_symbol"));

        assertEquals("permission:allow_once", converse("CALL:WebSearch", hirer.allowlist("main", List.of("inspect", "rename_symbol")), AcpBrainSession.OwnTools.WITHHELD),
            "main's web search was refused");
    }

    @Test
    @DisplayName("28h z37: main's brain, whose own tools are withheld, is allowed its page fetch through the allowlist the hirer builds for main")
    void aWebFetchPermissionIsAllowedForMain() throws Exception {
        Hirer hirer = new Hirer(SeatTree.standard(), Map.of(), Set.of("rename_symbol"));

        assertEquals("permission:allow_once", converse("CALL:WebFetch", hirer.allowlist("main", List.of("inspect", "rename_symbol")), AcpBrainSession.OwnTools.WITHHELD),
            "main's page fetch was refused");
    }

    @Test
    @DisplayName("28h z37: main is still refused its shell with the list the hirer builds for it, and no other seat's list names the web tools")
    void mainIsStillRefusedItsShellAndOnlyMainHasTheWebTools() throws Exception {
        List<String> engineTools = List.of("inspect", "rename_symbol");
        Hirer hirer = new Hirer(SeatTree.standard(), Map.of(), Set.of("rename_symbol"));

        assertEquals("permission:reject_once", converse("SHELL:ls", hirer.allowlist("main", engineTools), AcpBrainSession.OwnTools.WITHHELD),
            "main's shell was allowed");
        for (String seat : List.of("developer", "chief-engineer", "pm", "test-manager")) {
            List<String> list = hirer.allowlist(seat, engineTools);
            assertFalse(list.contains("WebSearch") || list.contains("WebFetch"), seat + " was given a web tool: " + list);
        }
    }

    @Test
    @DisplayName("28h z37: a web search is rejected for the developer through the allowlist the hirer builds for the developer, so the web tools are main's alone")
    void aWebSearchPermissionIsRejectedForTheDeveloper() throws Exception {
        Hirer hirer = new Hirer(SeatTree.standard(), Map.of(), Set.of("rename_symbol"));

        assertEquals("permission:reject_once", converse("CALL:WebSearch", hirer.allowlist("developer", List.of("inspect", "rename_symbol")), AcpBrainSession.OwnTools.WITHHELD),
            "the developer's web search was allowed");
    }

    @Test
    @DisplayName("S7a: a tool the brain titles in Cursor's form 'jawata-<tool>: <tool>' is judged by the allowlist as that tool, and the same tool of another server is not")
    void theAllowlistReadsCursorsTitleForTheResidentsToolsOnly() throws Exception {
        agent = agent.named("cursor");
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));

        HiredBrain.Outcome listed = hire("CALL:jawata-inspect: inspect", List.of("inspect"), Optional.empty(), ceilings, null);
        HiredBrain.Outcome unlisted = hire("CALL:jawata-rename_symbol: rename_symbol", List.of("inspect"), Optional.empty(), ceilings, null);
        HiredBrain.Outcome foreign = hire("CALL:other-inspect: inspect", List.of("inspect"), Optional.empty(), ceilings, null);

        assertEquals("permission:allow_once", listed.text(), "a listed tool of the resident was refused in Cursor's form");
        assertEquals("permission:reject_once", unlisted.text(), "an unlisted tool of the resident was allowed");
        assertEquals("permission:reject_once", foreign.text(), "a tool of another server was allowed because its name matched");
    }

    @Test
    @DisplayName("28h z31: a hired worker's own shell is refused whatever it would run, a Java search, a build or a declared one; the Java-search rule holds in jawata's shell")
    void aShellSearchOverJavaSourceIsRefusedAtThePermissionRequest() throws Exception {
        agent = agent.named("claude-code");
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        List<String> shellSeat = List.of("Bash");

        HiredBrain.Outcome search = hire("SHELL:grep -rn 'Foo' src/Foo.java", shellSeat, Optional.empty(), ceilings, null);
        HiredBrain.Outcome build = hire("SHELL:mvn -q -Dtest=FooTest test", shellSeat, Optional.empty(), ceilings, null);
        HiredBrain.Outcome declared = hire("SHELL:grep -rn 'Foo' src/Foo.java # jawata-fallback: inside a comment", shellSeat, Optional.empty(), ceilings, null);

        assertEquals("permission:reject_once", search.text(), "a shell search over Java source was allowed");
        assertEquals("permission:reject_once", build.text(), "a worker's own shell was allowed a build");
        assertEquals("permission:reject_once", declared.text(), "a worker's own shell was allowed a declared search");
    }

    @Test
    @DisplayName("a tool-step ceiling stops the run while it is going, not after: the brain is reaped well before its wall clock")
    void aStepCeilingBoundsTheRun() throws Exception {
        long started = System.nanoTime();
        HiredBrain.Outcome outcome = hire("SPEND", List.of(), Optional.empty(),
            new HiredBrain.Ceilings(Duration.ofSeconds(60), 2, null), null);

        assertTrue(outcome.stoppedBy().isPresent(), "the ceiling did not stop the run: " + outcome);
        assertTrue(outcome.stoppedBy().get().startsWith("tool steps"), outcome.stoppedBy().get());
        assertFalse(outcome.timedOut(), "the wall clock fired, so the ceiling bounded nothing");
        assertTrue(Duration.ofNanos(System.nanoTime() - started).toSeconds() < 30, "the run took as long as a wall clock would");
        assertFalse(outcome.text().contains("spent"), "the brain was allowed to finish its answer");
    }

    @Test
    @DisplayName("28h z142: a hire over ACP keeps the tokens its prompt answer reports, cached input counted as input; a brain that reports none has none")
    void aHiresTokensAreReadFromItsPromptAnswer() throws Exception {
        HiredBrain.Outcome silent = hire("RECALL");
        Files.writeString(dir.resolve("usage"),
            "{\"inputTokens\":2,\"outputTokens\":4,\"cachedReadTokens\":10,\"cachedWriteTokens\":30,\"totalTokens\":46}");
        HiredBrain.Outcome reported = hire("RECALL");

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(silent.tokens().isEmpty(), "CONTROL: a brain that reported no tokens has some: " + silent.tokens()),
            () -> assertEquals(Optional.of(42L), reported.tokens().map(TokenUsage::input), "the input: " + reported.tokens()),
            () -> assertEquals(Optional.of(10L), reported.tokens().map(TokenUsage::cached), "the cached part: " + reported.tokens()),
            () -> assertEquals(Optional.of(4L), reported.tokens().map(TokenUsage::output), "the output: " + reported.tokens()),
            () -> assertEquals(Optional.of(36L), reported.tokens().map(TokenUsage::spent), "the spent: " + reported.tokens()));
    }

    @Test
    @DisplayName("an ACP usage with no cachedReadTokens key does not claim re-reads were reported apart, and spent is input plus writes plus output")
    void anAcpUsageWithNoRereadKeyDoesNotClaimTheyWereApart() throws Exception {
        Files.writeString(dir.resolve("usage"),
            "{\"inputTokens\":2,\"outputTokens\":4,\"cachedWriteTokens\":30}");
        TokenUsage tokens = hire("RECALL").tokens().orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(Boolean.FALSE, tokens.asMap().get("reReadsApart"), "no re-read key was present"),
            () -> assertEquals(2L + 30L + 4L, tokens.spent(), "inputTokens + cachedWriteTokens + outputTokens"));
    }

    @Test
    @DisplayName("28h z96: a hire over ACP sets the session's effort option to the seat's effort; without one it sets none")
    void aSeatsEffortReachesTheAcpSession() throws Exception {
        AcpBrainSession.run(host, agent, HireSite.in(dir), "RECALL", null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
            null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);
        boolean setWithout = Files.exists(dir.resolve("effort-set"));
        AcpBrainSession.run(host, agent, HireSite.in(dir), "RECALL", null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
            null, null, update -> { }, null, "low", AcpBrainSession.OwnTools.KEPT);

        assertFalse(setWithout, "CONTROL: a seat with no effort set one");
        assertTrue(Files.exists(dir.resolve("effort-set")), "the effort did not reach the session");
        assertEquals("low", Files.readString(dir.resolve("effort-set")));
    }

    @Test
    @DisplayName("a cost ceiling stops the run on the cost the brain reported")
    void aCostCeilingBoundsTheRun() throws Exception {
        HiredBrain.Outcome outcome = hire("SPEND", List.of(), Optional.empty(),
            new HiredBrain.Ceilings(Duration.ofSeconds(60), 0, 0.6), null);

        assertTrue(outcome.stoppedBy().orElse("").startsWith("cost"), String.valueOf(outcome.stoppedBy()));
        assertFalse(outcome.timedOut());
    }

    @Test
    @DisplayName("S9: while a hire's brain works, the registry of running hires holds the tool calls it has made and the context size and cost its last usage report carried, and drops them when the hire ends")
    void aRunningHiresProgressFollowsItsBrainsStream() throws Exception {
        List<String> seen = new java.util.ArrayList<>();
        try (HireRegistry.Registration running = HireRegistry.shared().begin("developer", "SPEND", "", "", Optional.empty())) {
            AcpBrainSession.run(host, agent, HireSite.in(dir), "SPEND", null, List.of(), Optional.empty(),
                HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, update -> {
                    HireRegistry.Progress now = HireRegistry.shared().progress("developer", "SPEND").orElseThrow();
                    seen.add(now.toolSteps() + " calls, context " + now.contextTokens() + ", cost " + now.costUsd());
                }, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);

            assertEquals(List.of(
                "1 calls, context OptionalLong.empty, cost OptionalDouble.empty",
                "2 calls, context OptionalLong[100], cost OptionalDouble[0.25]",
                "3 calls, context OptionalLong[200], cost OptionalDouble[0.5]",
                "4 calls, context OptionalLong[300], cost OptionalDouble[0.75]",
                "5 calls, context OptionalLong[400], cost OptionalDouble[1.0]"), seen,
                "the figures a reader sees while the brain works did not follow its stream");
            assertEquals(new HireRegistry.Progress(5, java.util.OptionalLong.of(500), java.util.OptionalDouble.of(1.25),
                    java.util.Collections.nCopies(5, "mcp__jawata__inspect")),
                HireRegistry.shared().progress("developer", "SPEND").orElseThrow(), "the last usage report, or the calls' titles, were not kept");
            assertTrue(HireRegistry.shared().progress("developer", "another brief").isEmpty(),
                "CONTROL: a hire of the same seat for another brief was given this hire's figures");
        }
        assertTrue(HireRegistry.shared().progress("developer", "SPEND").isEmpty(), "the figures outlived the hire");
    }

    @Test
    @DisplayName("the wall clock reaps a brain that never answers, and says so")
    void theWallClockReapsAHungBrain() throws Exception {
        HiredBrain.Outcome outcome = hire("HANG", List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(3)), null);

        assertTrue(outcome.timedOut(), "the hung brain was not reaped by the clock: " + outcome);
        assertFalse(outcome.clean());
    }

    @Test
    @DisplayName("the brain's thinking and its plan update reach their sink in the order they were streamed, and the thinking is not taken for the answer (contract R9, R10)")
    void thinkingAndAPlanReachTheirSinkInOrder() throws Exception {
        List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();

        HiredBrain.Outcome outcome = AcpBrainSession.run(host, agent, HireSite.in(dir), "THINK", null, List.of(), Optional.empty(),
            HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, null,
            update -> seen.add(update.path("sessionUpdate").asText() + ":"
                + update.path("content").path("text").asText(update.path("entries").size() + " entries")), null, null, AcpBrainSession.OwnTools.KEPT);

        assertEquals(List.of("agent_thought_chunk:Checking divisibility ", "plan:2 entries", "agent_thought_chunk:by 7 and 13."), seen);
        assertEquals("thought", outcome.text(), "the thinking was taken for the answer");
    }

    @Test
    @DisplayName("a tool call that Cursor's agent opens as a placeholder and names in a later update is known by the server and tool named there")
    void aToolCallNamedByALaterUpdateIsKnownByItsName() throws Exception {
        agent = agent.named("cursor");
        HiredBrain.Outcome outcome = hire("CURSORCALL");

        assertEquals(List.of("mcp__jawata__health_check"), outcome.toolNames(), "the placeholder title stayed: " + outcome.toolNames());
        assertEquals(1, outcome.toolSteps());
        assertEquals(0, outcome.unnamedToolSteps());
    }

    @Test
    @DisplayName("28h-C26-25 slice A: while a hire runs, a completed tool_call_update of its brain with a diff block and an output text keeps the call's status, diff and output in the registry")
    void aRunningHiresCallDetailsAreKeptFromItsBrainsStream() throws Exception {
        try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", "call details from stream", "", "", Optional.empty())) {
            hire("CURSORDIFFOUT");

            HireRegistry.CallDetail detail = HireRegistry.shared().callDetails("developer", "call details from stream").get(0);

            org.junit.jupiter.api.Assertions.assertAll(
                () -> assertEquals(Optional.of("completed"), detail.status(), "the status: " + detail),
                () -> assertEquals(Optional.of(new HireRegistry.CallDetail.Diff("/p/notes.md", "colour: red\n", "colour: blue\n")), detail.diff(),
                    "the diff: " + detail),
                () -> assertEquals(Optional.of("edited notes.md"), detail.output(), "the output: " + detail));
        }
    }

    @Test
    @DisplayName("28h z61: Antigravity's calls of the engine, titled in either of its two forms, are kept under the server and tool, so a hire's card counts them as jawata calls")
    void antigravitysCallsAreKnownByServerAndTool() throws Exception {
        agent = agent.named("antigravity");
        HiredBrain.Outcome outcome = hire("AGYCALL");

        assertEquals(List.of("mcp__jawata-engine__lookup", "mcp__jawata-javata-dev__experience", "mcp__someone-else__experience"), outcome.toolNames());
        assertEquals("{\"kind\":\"stats\"}", outcome.toolCalls().get(1).arguments().toString(), "the call kept the wrapper instead of its arguments");
        assertEquals("{\"kind\":\"processes\"}", outcome.toolCalls().get(0).arguments().toString());
        assertEquals(2, ToolUse.of(outcome.toolCalls(), 3, java.util.Set.of("lookup", "experience")::contains).jawata(),
            "CONTROL: a server that is not ours was counted as jawata, or ours was not");
    }

    @Test
    @DisplayName("28h D57 (d): a call Claude's ACP adapter opens with an empty input and streams its input in later updates is kept with the whole input, so it can be compared with an instruction")
    void aCallsStreamedInputIsKeptWhole() throws Exception {
        HiredBrain.Outcome outcome = hire("CLAUDECALL");

        assertEquals(List.of("Edit"), outcome.toolNames());
        assertEquals("{\"file_path\":\"/p/notes.md\",\"old_string\":\"colour: red\",\"new_string\":\"colour: blue\"}",
            outcome.toolCalls().get(0).arguments().toString(), "the call kept the empty input it was opened with, or lost it to a later update");
    }

    @Test
    @DisplayName("28hb-228: a conversation keeps the name Claude's adapter gives its own session in a session_info_update, a later name replaces it, and a program with no such update has none")
    void aConversationKeepsTheLatestNameOfItsSession() throws Exception {
        agent = agent.named("claude-code");
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, agent, HireSite.in(dir), null, List.of(), Optional.empty(),
                ceilings, AcpBrainSession.OwnTools.KEPT)) {
            assertEquals(Optional.empty(), chat.sessionName(), "a conversation that has heard no name has none");
            chat.prompt("SESSIONNAME:Analyze latency", List.of(), ceilings, piece -> { }, null, null);
            assertEquals(Optional.of("Analyze latency"), chat.sessionName(), "the name the adapter sent was not kept");
            chat.prompt("SESSIONNAME:Plan the release", List.of(), ceilings, piece -> { }, null, null);
            assertEquals(Optional.of("Plan the release"), chat.sessionName(), "a later name did not replace the earlier one");
        }
        agent = agent.named("cursor");
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, agent, HireSite.in(dir), null, List.of(), Optional.empty(),
                ceilings, AcpBrainSession.OwnTools.KEPT)) {
            chat.prompt("SESSIONNAME:Analyze latency", List.of(), ceilings, piece -> { }, null, null);
            assertEquals(Optional.empty(), chat.sessionName(), "CONTROL: a program whose adapter reads no name was given one");
        }
    }

    @Test
    @DisplayName("28h Stage 27 (z5), live: the write of a new file Claude's ACP adapter opens as 'Preparing file…' is kept as a Write of that file, so the test-first rule and the own-write rule can see it")
    void aNewFileClaudeWritesIsKeptAsAWriteOfThatFile() throws Exception {
        agent = agent.named("claude-code");
        HiredBrain.Outcome outcome = hire("CLAUDEWRITE:/p/src/main/java/demo/Extra.java");

        assertEquals(List.of("Write"), outcome.toolNames(), "the write kept the title the adapter opened it with");
        assertEquals("/p/src/main/java/demo/Extra.java", outcome.toolCalls().get(0).arguments().path("file_path").asText(),
            "the write was kept without the file it wrote");
        assertTrue(TestFirst.violations(outcome.toolCalls(), List.of(), null, path -> java.util.Optional.empty(), command -> false).stream().anyMatch(v -> v.contains("production code was written before")),
            "a production file written with no test seen failing was not read as such");
    }

    @Test
    @DisplayName("28h z120: a file a hired brain writes with its own editor is kept as written by that hire's plan, while it still runs")
    void aHiredBrainsOwnWriteIsKeptForItsPlan() throws Exception {
        try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", "own write", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("plan-own-writes-1");
            hire("CLAUDEWRITE:/p/src/OwnWrite.java");

            assertEquals(java.util.Set.of("plan-own-writes-1"), WrittenFiles.shared().writersOf(java.nio.file.Path.of("/p"), "src/OwnWrite.java"),
                "THE CLAIM: the brain's own write was not kept, so a commit for another hire takes this file");
        }
    }

    @Test
    @DisplayName("28h Stage 19, the hire-time split: the time between a tool call opening and completing on the wire is kept as the time in tools, and a run with no call keeps none")
    void aToolsTimeIsReadFromWhenItsCallOpensAndCloses() throws Exception {
        HiredBrain.Outcome timed = hire("TIMEDCALL");

        assertTrue(timed.toolMillis() >= 250 && timed.toolMillis() < 1_000,
            "the 300 ms the call took was not read as time in a tool: " + timed.toolMillis());
        assertEquals(0L, hire("SERVERS").toolMillis(), "a run that called no tool spent no time in tools, and measured it");
    }

    @Test
    @DisplayName("28h D57 (d): an edit Cursor's agent reports only as the diff of its completed call is kept as an Edit of that file with the text before and after")
    void aCursorEditIsReadFromItsDiff() throws Exception {
        HiredBrain.Outcome outcome = hire("CURSOREDIT");

        assertEquals(List.of("Edit"), outcome.toolNames());
        assertEquals("{\"file_path\":\"/p/notes.md\",\"oldText\":\"colour: red\\n\",\"newText\":\"colour: blue\\n\"}",
            outcome.toolCalls().get(0).arguments().toString(), "the edit was kept with the path alone, so no instruction can be compared with it");
    }

    @Test
    @DisplayName("C27 architect watch: a file Cursor's agent creates, whose diff has no old text, is kept as an Edit of that file like one it changed, so the rules that read editor writes see it")
    void aCursorNewFileIsReadFromItsDiff() throws Exception {
        HiredBrain.Outcome outcome = hire("CURSORNEWFILE");

        assertEquals(List.of("Edit"), outcome.toolNames());
        assertEquals("/p/src/New.java", outcome.toolCalls().get(0).arguments().path("file_path").asText(),
            "the created file was kept without its path, so no rule that reads editor writes can see it");
    }

    @Test
    @DisplayName("a brain that answered its prompt and then does not exit when its input closes is ended by the client, and that kill is not counted as a crash")
    void aBrainThatLingersAfterItsAnswerIsStillClean() throws Exception {
        agent = new AcpBrainSession.Program(agent.command(), Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_LINGER", "1"));

        HiredBrain.Outcome outcome = hire("REMEMBER:bluebird");

        assertEquals("noted", outcome.text());
        assertEquals(0, outcome.exitCode().orElse(-1), "the client's own kill was reported as the brain's exit status");
        assertTrue(outcome.clean(), "a finished answer was reported as an unclean run: " + outcome);
        assertFalse(outcome.timedOut());
    }

    @Test
    @DisplayName("a brain that dies mid-prompt is a failure, not an empty answer")
    void aBrainThatDiesIsNotSilence() throws Exception {
        HiredBrain.Outcome outcome = hire("DIE");

        assertFalse(outcome.clean());
        assertFalse(outcome.saidNothing(), "a crash was reported as the model saying nothing");
        assertEquals(3, outcome.exitCode().orElse(-1));
        assertTrue(outcome.text().contains("ended before it answered"), outcome.text());
    }

    /** One hire of the stand-in agent running as Cursor's agent on the model grok-4.7, with what it streamed added to {@code streamed}. */
    private HiredBrain.Outcome hireOnGrok(String prompt, List<String> streamed) throws Exception {
        AcpBrainSession.Program cursor = new AcpBrainSession.Program(agent.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "default=Default,grok=grok-4.7"), "cursor");
        return AcpBrainSession.run(host, cursor, HireSite.in(dir), prompt, null, List.of(), Optional.empty(),
            HiredBrain.Ceilings.of(Duration.ofSeconds(60)), streamed::add, null, update -> { }, "grok-4.7", null, AcpBrainSession.OwnTools.KEPT);
    }

    @Test
    @DisplayName("2e W18: a prompt the program answers with an error is told in one sentence that names the program and the model, says what the failure means and the ways out, and quotes the program's own words; the run is stopped by it")
    void aPromptAnsweredWithAnErrorIsSaidInPlainWords() throws Exception {
        List<String> streamed = new java.util.ArrayList<>();
        HiredBrain.Outcome outcome = hireOnGrok("FAILERROR", streamed);
        String who = BrainRoster.labelOf("cursor") + " (model grok-4.7) did not answer";

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(outcome.text().startsWith(who), "the answer does not open with who did not answer: " + outcome.text()),
            () -> assertTrue(outcome.text().contains("high load") && outcome.text().contains("usage limit"), "what the failure means is not said: " + outcome.text()),
            () -> assertTrue(outcome.text().contains("Try again in a moment, choose another model, or choose another agent for this role on the Seats page."),
                "the ways out are not given: " + outcome.text()),
            () -> assertTrue(outcome.text().contains("\"RetriableError: [resource_exhausted] Error\""), "the program's own words are lost: " + outcome.text()),
            () -> assertFalse(outcome.text().contains("ended before it answered"), "a program that said why it failed is told as one that only ended: " + outcome.text()),
            () -> assertEquals(outcome.text(), outcome.stoppedBy().orElse("not stopped"), "the run does not say that this failure stopped it"),
            () -> assertFalse(outcome.clean(), "a failed prompt is a clean run"),
            () -> assertEquals(outcome.text(), String.join("", streamed).strip(), "a display that reads the stream is not told the sentence"));
    }

    @Test
    @DisplayName("2e W18: an answer that is nothing but the program's own error line gets the same sentence after it, in the stream too, and stops the run; an answer that speaks about such a line is an answer")
    void anAnswerThatIsOnlyTheProgramsErrorLineIsExplained() throws Exception {
        List<String> streamed = new java.util.ArrayList<>();
        HiredBrain.Outcome failed = hireOnGrok("FAILTEXT", streamed);
        HiredBrain.Outcome quoting = hireOnGrok("QUOTEERROR", new java.util.ArrayList<>());
        String sentence = BrainFailure.ofAnswer("Error: RetriableError: [resource_exhausted] Error").orElseThrow().sentence("cursor", Optional.of("grok-4.7"));

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals("Error: RetriableError: [resource_exhausted] Error\n\n" + sentence, failed.text(), "the error line is not followed by the sentence"),
            () -> assertEquals(failed.text(), String.join("", streamed), "a display that reads the stream is not told the sentence"),
            () -> assertEquals(sentence, failed.stoppedBy().orElse("not stopped"), "the run does not say that this failure stopped it"),
            () -> assertTrue(quoting.stoppedBy().isEmpty() && quoting.clean(), "CONTROL: an answer that quotes an error line was read as a failure: " + quoting.stoppedBy()),
            () -> assertFalse(quoting.text().contains("did not answer"), "CONTROL: an answer that quotes an error line got the sentence: " + quoting.text()));
    }

    @Test
    @DisplayName("28h D57 (c): a hire runs on the model its seat names, by the name its session offers; a model it does not offer is refused")
    void aHireRunsOnTheModelItsSeatNames() throws Exception {
        AcpBrainSession.Program withModels = new AcpBrainSession.Program(agent.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "default=Default,haiku=Haiku 5.5,opus=Opus 5.5"));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));

        HiredBrain.Outcome onHaiku = AcpBrainSession.run(host, withModels, HireSite.in(dir), "WHICHMODEL", null, List.of(), Optional.empty(), ceilings,
            null, null, update -> { }, "Haiku 5.5", null, AcpBrainSession.OwnTools.KEPT);
        assertEquals("haiku", onHaiku.text().strip(), "the session was moved to the value the brain offers Haiku 5.5 under");

        IOException refused = org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> AcpBrainSession.run(host, withModels,
            HireSite.in(dir), "WHICHMODEL", null, List.of(), Optional.empty(), ceilings, null, null, update -> { }, "Sonnet 9", null, AcpBrainSession.OwnTools.KEPT));
        assertTrue(refused.getMessage().contains("Sonnet 9") && refused.getMessage().contains("Haiku 5.5"),
            "the refusal names the model asked for and the ones offered: " + refused.getMessage());
    }

    /** What asking a session for a model answered, and the value the session answered when asked which model it is on. */
    private record Asked(AcpBrainSession.ModelChoice choice, String which) {
    }

    /** One conversation with a brain offering {@code models} ("value=Name,..." with the first as its default), asked for {@code wanted}. */
    private Asked asked(String models, String wanted) throws Exception {
        AcpBrainSession.Program withModels = new AcpBrainSession.Program(agent.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", models));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, withModels, HireSite.in(dir), null, List.of(),
                Optional.empty(), ceilings, AcpBrainSession.OwnTools.KEPT)) {
            AcpBrainSession.ModelChoice choice = chat.chooseModel(wanted);
            return new Asked(choice, chat.prompt("WHICHMODEL", List.of(), ceilings, piece -> { }, null, null).text().strip());
        }
    }

    @Test
    @DisplayName("28h z82: a session resumed by session/load reads the brain's models and the one it is on, as a new one does")
    void aResumedSessionReadsTheModels() throws Exception {
        AcpBrainSession.Program withModels = new AcpBrainSession.Program(agent.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "default=Default,opus=Opus 5.5", "FAKE_ACP_LOAD_NAMES_MODELS", "1"));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, withModels, HireSite.in(dir), null, List.of(),
                Optional.of("earlier-session"), ceilings, AcpBrainSession.OwnTools.KEPT)) {
            List<AcpBrainSession.Model> offered = chat.models();
            Optional<AcpBrainSession.Model> on = chat.currentModel();
            assertEquals(Optional.of("earlier-session"), chat.prompt("WHICHMODEL", List.of(), ceilings, piece -> { }, null, null).brainSessionId(),
                "CONTROL: the session was not the resumed one, so a new one's models would be read instead");
            assertEquals(List.of(new AcpBrainSession.Model("default", "Default"), new AcpBrainSession.Model("opus", "Opus 5.5")), offered,
                "the resumed session names no models");
            assertEquals(Optional.of(new AcpBrainSession.Model("default", "Default")), on, "the resumed session says no model it is on");
        }
    }

    @Test
    @DisplayName("28h-bugfixes finding 2026-12-05 (main's model switched to the default, the menu listed no models): a session resumed by session/load whose answer names no models takes the ones the same program offered before, so the chosen model is found and applied")
    void aResumedSessionThatNamesNoModelsTakesTheOnesOfferedBefore() throws Exception {
        AcpBrainSession.Program withModels = new AcpBrainSession.Program(agent.command(),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "default=Default,opus=Opus 5.5"));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        String earlier;
        try (AcpBrainSession.Conversation fresh = AcpBrainSession.Conversation.start(host, withModels, HireSite.in(dir), null, List.of(),
                Optional.empty(), ceilings, AcpBrainSession.OwnTools.KEPT)) {
            earlier = fresh.prompt("WHICHMODEL", List.of(), ceilings, piece -> { }, null, null).brainSessionId().orElseThrow();
        }
        try (AcpBrainSession.Conversation resumed = AcpBrainSession.Conversation.start(host, withModels, HireSite.in(dir), null, List.of(),
                Optional.of(earlier), ceilings, AcpBrainSession.OwnTools.KEPT)) {
            List<AcpBrainSession.Model> offered = resumed.models();
            AcpBrainSession.ModelChoice choice = resumed.chooseModel("Opus 5.5");
            HiredBrain.Outcome on = resumed.prompt("WHICHMODEL", List.of(), ceilings, piece -> { }, null, null);

            org.junit.jupiter.api.Assertions.assertAll(
                () -> assertEquals(Optional.of(earlier), on.brainSessionId(), "CONTROL: the session was not the resumed one"),
                () -> assertEquals(List.of(new AcpBrainSession.Model("default", "Default"), new AcpBrainSession.Model("opus", "Opus 5.5")), offered,
                    "the resumed session lists no models, so the chat's menu shows none"),
                () -> assertTrue(choice.moved(), "the chosen model was not applied after the resume: " + choice.said()),
                () -> assertEquals("opus", on.text().strip(), "the resumed session stayed on the brain's default model"));
        }
    }

    /** The models Cursor's agent offers over ACP, as measured from {@code cursor-agent acp} session/new (28hb-237b): one entry per family, the name without effort, the options in the value. */
    private static List<AcpBrainSession.Model> cursorGrokOffer() {
        return List.of(
            new AcpBrainSession.Model("default[]", "Auto"),
            new AcpBrainSession.Model("grok-4.7[context=256k,reasoning_effort=high,fast=true]", "grok-4.7"),
            new AcpBrainSession.Model("grok-4.6[effort=high,fast=true]", "grok-4.6"),
            new AcpBrainSession.Model("gpt-5.3-codex[reasoning=medium,fast=false]", "gpt-5.3-codex"));
    }

    /**
     * A conversation with the stand-in agent offering Cursor's models as the program reports them, then {@code chooseModel(wanted)}. The stand-in
     * splits its model list on commas and equals signs, which a value such as {@code grok-4.7[effort=medium,fast=false]} holds, so the copy of it
     * in this test's folder (the resource itself is not touched) splits on {@code |} between models and {@code ~} between value and name.
     */
    private Asked askedCursorGrok(String wanted) throws Exception {
        String source = Files.readString(dir.resolve("FakeAcpAgent.java"));
        String patched = source.replace("System.getenv(\"FAKE_ACP_MODELS\").split(\",\")", "System.getenv(\"FAKE_ACP_MODELS\").split(\"\\\\|\")")
            .replace("offeredModels[0].split(\"=\")[0]", "offeredModels[0].split(\"~\")[0]")
            .replace("offered.split(\"=\", 2)", "offered.split(\"~\", 2)")
            .replace("m.split(\"=\")[0].equals(wanted)", "m.split(\"~\")[0].equals(wanted)");
        assertFalse(source.equals(patched), "CONTROL: the stand-in's model list handling was not found, so it was not patched");
        Files.writeString(dir.resolve("FakeAcpAgent.java"), patched);
        String models = cursorGrokOffer().stream().map(model -> model.value() + "~" + model.name()).collect(java.util.stream.Collectors.joining("|"));
        AcpBrainSession.Program withModels = new AcpBrainSession.Program(agent.command(), Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", models));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, withModels, HireSite.in(dir), null, List.of(),
                Optional.empty(), ceilings, AcpBrainSession.OwnTools.KEPT)) {
            AcpBrainSession.ModelChoice choice = chat.chooseModel(wanted);
            return new Asked(choice, chat.prompt("WHICHMODEL", List.of(), ceilings, piece -> { }, null, null).text().strip());
        }
    }

    @Test
    @DisplayName("28hb-237b: with the program offering one entry per family, the pick grok-4.7 (its name) is accepted and moves the session to the entry grok-4.7[context=256k,reasoning_effort=high,fast=true]")
    void theNameOfAFamilyEntryMovesTheSession() throws Exception {
        Asked byName = askedCursorGrok("grok-4.7");
        assertTrue(byName.choice().moved(), "grok-4.7 was refused: " + byName.choice().said());
        assertEquals("grok-4.7[context=256k,reasoning_effort=high,fast=true]", byName.which(), "the brain itself is not on the grok-4.7 entry");
    }

    @Test
    @DisplayName("28hb-237b: the pick by the full value grok-4.7[context=256k,reasoning_effort=high,fast=true] is accepted and moves the session")
    void theFullValueOfAnEntryMovesTheSession() throws Exception {
        Asked byValue = askedCursorGrok("grok-4.7[context=256k,reasoning_effort=high,fast=true]");
        assertTrue(byValue.choice().moved(), "the full value was refused: " + byValue.choice().said());
        assertEquals("grok-4.7[context=256k,reasoning_effort=high,fast=true]", byValue.which(), "the brain itself is not on the grok-4.7 entry");
    }

    @Test
    @DisplayName("28hb-237b: grok-4.7-medium, an id of the print-mode list that the ACP list does not offer, is refused and the session stays where it was")
    void aPrintModeIdOfGrokIsRefused() throws Exception {
        Asked made = askedCursorGrok("grok-4.7-medium");
        assertFalse(made.choice().moved(), "grok-4.7-medium was accepted: " + made.choice().said());
        assertEquals("default[]", made.which(), "the brain left the model it started on");
    }

    @Test
    @DisplayName("28hb-237b: gpt-5.3-codex-low, an id of the print-mode list that the ACP list does not offer, is refused and the session stays where it was")
    void aPrintModeIdOfCodexIsRefused() throws Exception {
        Asked made = askedCursorGrok("gpt-5.3-codex-low");
        assertFalse(made.choice().moved(), "gpt-5.3-codex-low was accepted: " + made.choice().said());
        assertEquals("default[]", made.which(), "the brain left the model it started on");
    }

    @Test
    @DisplayName("28hb-237b N4: grok-4.7-fast, the id the removed 8dafed20 rule built as <name>-fast and the program does not offer over ACP, is refused and the session stays where it was")
    void aGrokFastIdTheProgramDoesNotOfferIsRefused() throws Exception {
        Asked made = askedCursorGrok("grok-4.7-fast");
        assertFalse(made.choice().moved(), "grok-4.7-fast was accepted: " + made.choice().said());
        assertEquals("default[]", made.which(), "the brain left the model it started on");
    }

    @Test
    @DisplayName("28hb-237b: a made-up id grok-9 is refused and the session stays where it was")
    void aMadeUpIdIsRefusedWithCursorsList() throws Exception {
        Asked made = askedCursorGrok("grok-9");
        assertFalse(made.choice().moved(), "grok-9 was accepted: " + made.choice().said());
        assertEquals("default[]", made.which(), "the brain left the model it started on");
    }

    @Test
    @DisplayName("z38: a brain asked for \"latest:grok\" is moved to the offered model of that family with the highest version, whatever order the brain lists them in")
    void theLatestOfAFamilyIsTheOneWithTheHighestVersion() throws Exception {
        AcpBrainSession.Model newest = new AcpBrainSession.Model("grok-9.2", "Grok 9.2");
        for (String order : List.of("default=Default,grok-4.5=Grok 4.5,grok-9.2=Grok 9.2", "grok-9.2=Grok 9.2,default=Default,grok-4.5=Grok 4.5",
                "grok-4.5=Grok 4.5,grok-9.2=Grok 9.2,default=Default")) {
            Asked asked = asked(order, "latest:grok");
            assertTrue(asked.choice().moved(), "the session was not moved with the models listed as " + order + ": " + asked.choice());
            assertEquals(Optional.of(newest), asked.choice().now(), "the session is not on the newest Grok with the models listed as " + order);
            assertEquals("grok-9.2", asked.which(), "the brain itself is not on the newest Grok with the models listed as " + order);
        }

        Asked tens = asked("default=Default,grok-9.2=Grok 9.2,grok-10.1=Grok 10.1", "LATEST: Grok");
        assertEquals("grok-10.1", tens.which(), "versions were compared as text, not group by group as numbers: " + tens.choice());
    }

    @Test
    @DisplayName("z38: a brain that offers no model of the family asked for stays on its default, and says which family and which models it offers")
    void aFamilyTheBrainDoesNotOfferLeavesTheSessionOnItsDefault() throws Exception {
        Asked asked = asked("default=Default,haiku=Haiku 5.5,opus=Opus 5.5", "latest:grok");

        assertFalse(asked.choice().moved(), "a session was moved to a model of a family it does not offer: " + asked.choice());
        assertEquals("default", asked.which(), "the session did not stay on its default");
        assertTrue(asked.choice().said().toLowerCase().contains("grok"), "the answer does not name the family: " + asked.choice().said());
        assertTrue(asked.choice().said().contains("Haiku 5.5") && asked.choice().said().contains("Opus 5.5"),
            "the answer does not mention the models offered: " + asked.choice().said());
        assertEquals(List.of(new AcpBrainSession.Model("default", "Default"), new AcpBrainSession.Model("haiku", "Haiku 5.5"),
            new AcpBrainSession.Model("opus", "Opus 5.5")), asked.choice().offered(), "the list of models offered was not kept with the answer");
    }

    @Test
    @DisplayName("z38: a brain offering one Grok, of a version written nowhere in the engine, is moved to exactly it, and the named way of asking for a model still moves the session as before")
    void theOneModelOfAFamilyIsChosenWhateverItsVersionAndTheNamedWayIsUnchanged() throws Exception {
        String offers = "default=Default,grok-7.3=Grok 7.3,haiku=Haiku 5.5";

        Asked latest = asked(offers, "latest:grok");
        assertTrue(latest.choice().moved(), "the only Grok was not chosen: " + latest.choice());
        assertEquals(Optional.of(new AcpBrainSession.Model("grok-7.3", "Grok 7.3")), latest.choice().now());
        assertEquals("grok-7.3", latest.which());

        AcpBrainSession.Program withModels = new AcpBrainSession.Program(agent.command(), Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", offers));
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, withModels, HireSite.in(dir), null, List.of(), Optional.empty(),
                ceilings, AcpBrainSession.OwnTools.KEPT)) {
            assertTrue(chat.selectModel("grok 7.3"), "the named way of asking did not move the session");
            assertEquals("grok-7.3", chat.prompt("WHICHMODEL", List.of(), ceilings, piece -> { }, null, null).text().strip());
            assertFalse(chat.selectModel("grok 8"), "a model the brain does not offer moved the session");
        }
    }

    @Test
    @DisplayName("28h z21: the PATH a brain is started with is the one its program's own environment sets (an adapter's folder first) and otherwise the engine's, so a tool the brain could not find can be read against the PATH it really had")
    void theBrainsPathIsTheOneItIsStartedWith() {
        AcpBrainSession.Program withItsOwn = new AcpBrainSession.Program(List.of("brain"), Map.of("PATH", "/adapter/bin:/usr/bin"));
        AcpBrainSession.Program withNone = new AcpBrainSession.Program(List.of("brain"), Map.of());

        assertEquals("/adapter/bin:/usr/bin", AcpBrainSession.Conversation.pathOf(HireSite.in(dir), withItsOwn),
            "the PATH of the program's own environment is the brain's, not the engine's");
        assertEquals(java.util.Optional.ofNullable(System.getenv("PATH")).orElse("NOT SET"), AcpBrainSession.Conversation.pathOf(HireSite.in(dir), withNone),
            "CONTROL: a program that sets none leaves the brain the engine's own PATH");
    }

    @Test
    @DisplayName("a brain the engine starts is marked machine-made, whatever the program's own environment says, so History leaves its session out")
    void aBrainTheEngineStartsIsMarkedMachineMade() {
        AcpBrainSession.Program program = new AcpBrainSession.Program(List.of("brain"), Map.of("KEPT", "yes", "JAWATA_MACHINE_SESSION", "0"));
        Map<String, String> environment = AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), program);
        assertEquals("1", environment.get("JAWATA_MACHINE_SESSION"), "the mark is the engine's and nothing overrides it");
        assertEquals("yes", environment.get("KEPT"), "the program's own variables are kept");
    }

    @Test
    @DisplayName("28h-bugfixes: a brain the engine starts waits for a tool's answer longer than hire_wait may wait, so a lead's wait does not die at Claude Code's 60 s")
    void aBrainTheEngineStartsWaitsForLongToolAnswers() {
        AcpBrainSession.Program program = new AcpBrainSession.Program(List.of("brain"), Map.of());
        Map<String, String> environment = AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), program);
        assertTrue(Long.parseLong(environment.getOrDefault("MCP_TOOL_TIMEOUT", "0")) > 600_000L,
            "without it Claude Code gives up on a tool answer after 60 s, though hire_wait may wait 600 s: " + environment.get("MCP_TOOL_TIMEOUT"));

        Map<String, String> stated = AcpBrainSession.Conversation.environmentOf(
            new HireSite(dir, Map.of("MCP_TOOL_TIMEOUT", "1234"), false), program);
        assertEquals("1234", stated.get("MCP_TOOL_TIMEOUT"), "a value the person's site states is theirs");
    }

    @Test
    @DisplayName("28h-C27-31 and second audit 2026-11-20 (finding 1): a brain the engine starts is told where its guard reads what the engine allows, a file of the projects' folders rewritten when they change and the windows' own lists, never a picture of its start; a host with no lists folder tells the projects' folders alone, and one with no access published tells nothing")
    void aBrainTheEngineStartsIsToldWhereToReadTheFoldersItMayWorkIn() throws IOException {
        AcpBrainSession.Program program = new AcpBrainSession.Program(List.of("brain"), Map.of());
        java.nio.file.Path trading = dir.resolve("Projects");
        java.nio.file.Path notes = dir.resolve("notes");
        java.util.concurrent.atomic.AtomicReference<List<java.nio.file.Path>> projects = new java.util.concurrent.atomic.AtomicReference<>(List.of(trading));
        try {
            java.nio.file.Path lists = dir.resolve("editor-folders");
            org.jawata.mcp.access.BrainAccess.publish(projects::get, lists);
            Map<String, String> told = AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), program);
            java.nio.file.Path file = java.nio.file.Path.of(told.get("JAWATA_ACCESS_FOLDERS_FILE"));
            String atStart = Files.readString(file);
            org.jawata.mcp.access.BrainAccess.refresh(List.of(trading, notes));
            String afterALoad = Files.readString(file);
            org.jawata.mcp.access.BrainAccess.publish(projects::get, null);
            Map<String, String> noLists = AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), program);
            org.jawata.mcp.access.BrainAccess.publish(null, null);
            Map<String, String> untold = AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), program);

            assertEquals(trading.toString(), atStart, "the file does not hold the projects' folders at the brain's start");
            assertEquals(trading + "\n" + notes, afterALoad, "a project loaded while the brain runs did not reach its file");
            assertFalse(told.containsKey("JAWATA_ACCESS_FOLDERS"), "the brain was told a list fixed at its start beside the file: " + told);
            assertEquals(lists.toString(), told.get("JAWATA_EDITOR_FOLDERS_DIR"), "the brain was not told where the windows' lists are kept");
            assertEquals(trading.toString(), noLists.get("JAWATA_ACCESS_FOLDERS"), "with no place for the file the brain was not told the projects' folders");
            assertTrue(!untold.containsKey("JAWATA_ACCESS_FOLDERS") && !untold.containsKey("JAWATA_ACCESS_FOLDERS_FILE") && !untold.containsKey("JAWATA_EDITOR_FOLDERS_DIR"),
                "CONTROL: with no access published the brain was told folders: " + untold);
            // sign-off audit note 5: an engine with no lists folder and no project still marks its brain, so the guard takes no person's fallback
            org.jawata.mcp.access.BrainAccess.publish(List::of, null);
            Map<String, String> allowedNothing = AcpBrainSession.Conversation.environmentOf(HireSite.in(dir), program);
            assertEquals("1", allowedNothing.get("JAWATA_ACCESS_FROM_ENGINE"), "a brain the engine allows nothing was not marked as the engine's: " + allowedNothing);
            assertEquals("1", told.get("JAWATA_ACCESS_FROM_ENGINE"), "a brain told its access was not marked as the engine's");
            assertFalse(untold.containsKey("JAWATA_ACCESS_FROM_ENGINE"), "CONTROL: with no access published the brain was marked as the engine's");
        } finally {
            org.jawata.mcp.access.BrainAccess.publish(null, null);
        }
    }

    /**
     * Declares {@code chat} with {@code window} as its folders on a SessionFolders, and registers with BrainAccess what the engine answers for
     * it: that chat's workspace, which is {@code SessionFolders#workspaceOf}, and none for a chat nobody declared. The engine publishes
     * {@code trading} and {@code otherWindow} is another window's folder, neither of which the chat's workspace may hold.
     */
    private org.jawata.mcp.access.SessionFolders declareChat(String chat, Path window, Path trading, Path otherWindow) throws IOException {
        org.jawata.mcp.access.SessionFolders folders = new org.jawata.mcp.access.SessionFolders();
        folders.declare(chat, List.of(Files.createDirectories(window)), false, Optional.empty(), "", "");
        org.jawata.mcp.access.BrainAccess.publish(() -> List.of(trading), dir.resolve("editor-folders"));
        org.jawata.mcp.access.BrainAccess.registerSessionWorkspaces(root -> folders.isDeclared(root)
            ? Optional.of(folders.workspaceOf(root, List.of(trading), List.of(), List.of(otherWindow))) : Optional.empty());
        return folders;
    }

    private static void withdrawTheChats() {
        org.jawata.mcp.access.BrainAccess.publish(null, null);
        org.jawata.mcp.access.BrainAccess.registerSessionWorkspaces(null);
    }

    private SelfEndpoint endpointOf(String key) {
        return new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key").forSession(key);
    }

    private String told(String variable, SelfEndpoint mcp) throws Exception {
        return hire("ENVOF:" + variable, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), mcp).text();
    }

    @Test
    @DisplayName("28hb-292 (E3b): the brain of a hire of a hire under a declared chat is told a file holding exactly that chat's workspace, and no list of the windows' folders")
    void aHireOfAHireUnderADeclaredChatIsToldTheChatsWorkspaceAlone() throws Exception {
        String chat = "e3b-chat-1";
        String lead = "e3b-lead-1";
        String worker = "e3b-worker-1";
        // the engine's own environment can name the windows' lists, and a child process inherits it: the stand-in program starts with one
        Map<String, String> inherited = new java.util.LinkedHashMap<>(agent.environment());
        inherited.put("JAWATA_EDITOR_FOLDERS_DIR", "/inherited/windows-lists");
        agent = new AcpBrainSession.Program(agent.command(), inherited);
        try {
            org.jawata.mcp.access.SessionFolders folders = declareChat(chat, dir.resolve("window"), dir.resolve("Projects"), dir.resolve("other-window"));
            HireRegistry.shared().speaksFor(lead, chat);
            HireRegistry.shared().speaksFor(worker, lead);

            String file = told("JAWATA_ACCESS_FOLDERS_FILE", endpointOf(worker));
            String lists = told("JAWATA_EDITOR_FOLDERS_DIR", endpointOf(worker));

            String workspace = String.join("\n", folders.workspaceOf(chat, List.of(), List.of(), List.of()).stream().map(Path::toString).toList());
            assertAll(
                () -> assertEquals(dir.resolve("sessions").resolve(chat + ".txt").toString(), file, "THE CLAIM: the brain is not told its chat's own file"),
                () -> assertEquals(workspace, Files.readString(Path.of(file)), "the file does not hold exactly the chat's workspace"),
                () -> assertTrue(lists.isEmpty() || lists.equals("unset"), "the brain of a declared chat still has the folder of every window's lists: " + lists));
        } finally {
            withdrawTheChats();
        }
    }

    @Test
    @DisplayName("28hb-292 (E3b), the timing case: a lead's own brain is started before the engine links the key it presents to the lead, and is told its chat's file all the same")
    void aLeadsBrainIsToldItsChatsFileBeforeItsKeyIsLinked() throws Exception {
        String chat = "e3b-chat-2";
        String leadId = "e3b-lead-2";
        String unlinkedKey = "e3b-key-2";
        try {
            declareChat(chat, dir.resolve("window"), dir.resolve("Projects"), dir.resolve("other-window"));
            HireRegistry.shared().speaksFor(leadId, chat);
            HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));

            String file = AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "ENVOF:JAWATA_ACCESS_FOLDERS_FILE", endpointOf(unlinkedKey), List.of(),
                Optional.empty(), ceilings, null, null, update -> { }, HireRegistry.shared().inboxFor(leadId), leadId, null, text -> Optional.empty(), null).text();

            assertEquals(dir.resolve("sessions").resolve(chat + ".txt").toString(), file,
                "THE CLAIM: the lead's brain was started before its key was linked, and was told the engine's file and not its chat's");
        } finally {
            withdrawTheChats();
        }
    }

    @Test
    @DisplayName("28hb-292 (E3b), the control: a hire under no declared chat, and one with no endpoint at all, are told what every brain was told before")
    void aHireUnderNoDeclaredChatIsToldTheEnginesFileAndTheWindowsLists() throws Exception {
        try {
            declareChat("e3b-chat-3", dir.resolve("window"), dir.resolve("Projects"), dir.resolve("other-window"));
            HireRegistry.shared().speaksFor("e3b-worker-3", "e3b-some-other-chat");

            String unlinked = told("JAWATA_ACCESS_FOLDERS_FILE", endpointOf("e3b-worker-3"));
            String none = told("JAWATA_ACCESS_FOLDERS_FILE", null);
            String lists = told("JAWATA_EDITOR_FOLDERS_DIR", endpointOf("e3b-worker-3"));

            assertAll(
                () -> assertEquals(dir.resolve("engine-access.txt").toString(), unlinked, "CONTROL: a hire under no declared chat is not told the engine's file"),
                () -> assertEquals(dir.resolve("engine-access.txt").toString(), none, "CONTROL: a hire with no endpoint is not told the engine's file"),
                () -> assertEquals(dir.resolve("editor-folders").toString(), lists, "CONTROL: a hire under no declared chat is not told the windows' lists"));
        } finally {
            withdrawTheChats();
        }
    }

    @Test
    @DisplayName("28h Stage 27 (z24): a shell call Claude's ACP adapter opens under its own description is kept as a Bash call with its command, so an instruction for Bash can be compared with it")
    void aShellCallClaudeRunsIsKeptAsABashCall() throws Exception {
        agent = agent.named("claude-code");
        HiredBrain.Outcome outcome = hire("CLAUDEBASH:xvfb-run -a mvn -B verify");

        assertEquals(List.of("Bash"), outcome.toolNames(), "the call kept the description the adapter opened it with: " + outcome.toolNames());
        assertEquals("xvfb-run -a mvn -B verify", outcome.toolCalls().get(0).arguments().path("command").asText(),
            "the call was kept without the command it ran");
    }

    @Test
    @DisplayName("28h z129: a read Claude's ACP adapter titles by what it shows is kept as a Read call with its file, so the card can see a read of Java")
    void aReadClaudeMakesIsKeptAsAReadCall() throws Exception {
        agent = agent.named("claude-code");
        HiredBrain.Outcome outcome = hire("CLAUDEREAD:/w/src/A.java");

        assertEquals(List.of("Read"), outcome.toolNames(), "the call kept the title the adapter opened it with: " + outcome.toolNames());
        assertEquals("/w/src/A.java", outcome.toolCalls().get(0).arguments().path("file_path").asText(), "the call was kept without the file it read");
    }

    @Test
    @DisplayName("28h z129 (c): a running hire's call line names the file, which Claude's adapter sends only after it has opened the call")
    void aRunningCallLineNamesTheFileSentLater() throws Exception {
        try (HireRegistry.Registration running = HireRegistry.shared().begin("developer", "CLAUDEREAD:/w/src/A.java", "", "", Optional.empty())) {
            hire("CLAUDEREAD:/w/src/A.java");

            assertEquals(List.of("Read File /w/src/A.java"),
                HireRegistry.shared().progress("developer", "CLAUDEREAD:/w/src/A.java").orElseThrow().calls(), "the card cannot say which file was read");
        }
    }

    @Test
    @DisplayName("a shown model the catalogue holds is the value the command line is given")
    void aShownModelBecomesTheProgramsValue() throws Exception {
        // The stand-in's command names this test's own folder, so what its session records is no other test's.
        String registry = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of("claude-code",
            Map.of("command", agent.command(), "env", Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "haiku=Haiku 5.5"),
                "vendor", "anthropic", "model", "sonnet")));

        AcpBrainSession.modelsOfferedIn(registry, "claude-code");

        assertEquals("haiku", AcpBrainSession.commandLineModelIn(registry, "claude-code", "Haiku 5.5"));
        assertEquals("not-in-the-catalogue", AcpBrainSession.commandLineModelIn(registry, "claude-code", "not-in-the-catalogue"));
    }

    @Test
    @DisplayName("28h-bugfixes 1a M6: a hired agent refused for a login, or whose program is missing, says it could not be loaded and why")
    void aHiredAgentThatCannotBeLoadedSaysWhy() throws Exception {
        AcpBrainSession.Program fine = agent;
        agent = new AcpBrainSession.Program(fine.command(), Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_LOGIN", "never"));
        HiredBrain.Outcome refused = hire("RECALL");
        agent = new AcpBrainSession.Program(List.of(dir.resolve("no-such-program").toString()), Map.of());
        IOException missing = org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> hire("RECALL"));
        agent = fine;
        HiredBrain.Outcome loaded = hire("RECALL");

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(refused.stoppedBy().orElse("").contains(AcpBrainSession.NOT_LOADED), "login: " + refused.stoppedBy()),
            () -> assertTrue(AcpBrainSession.asksForLogin(refused.stoppedBy().orElse("")), "login words: " + refused.stoppedBy()),
            () -> assertTrue(missing.getMessage().contains(AcpBrainSession.NOT_LOADED) && missing.getMessage().contains("no-such-program"),
                "program: " + missing.getMessage()),
            () -> assertEquals(Optional.empty(), loaded.stoppedBy(), "CONTROL: a brain that loaded was reported as not loaded"));
    }
}
