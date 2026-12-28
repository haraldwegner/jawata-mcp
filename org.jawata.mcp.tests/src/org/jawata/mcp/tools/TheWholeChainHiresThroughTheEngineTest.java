package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.McpProtocolHandler;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.transport.HttpTransport;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes Stage 2e, W1 (D13 item 2): the whole chain of hires runs with stand-in agents that hire each other through the real hire tool.
 * Main is this test, calling the engine's MCP endpoint over HTTP with a session of its own; the pm, the chief engineer and the developer are
 * the stand-in agent of the ACP tests ({@code FakeAcpAgent.java.txt}), started by the engine as it starts a brain. Each stand-in that leads
 * calls {@code hire} on the MCP server its session was given, with the token and the session id the engine gave it, so the call arrives at
 * {@link HireTool#execute} as that hire's own. What is read is what the engine holds afterwards: who led whom, each report as the lead above
 * read it, and the plan ledger.
 */
class TheWholeChainHiresThroughTheEngineTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String TOKEN = "chain-harness-token";

    /** What the stand-in says of a session that was started as a hire is started (2e W5): no skill listing, no CLAUDE.md file, no memory file. */
    private static final String STARTED_CUT = "no skills; no CLAUDE.md; no memory file";

    /** One seat text for every seat of the chain: the engine takes the role from the seat's name and the text only says what the brain is. */
    private static final String SEAT = """
        ---
        name: chain
        brain: claude-code
        model: claude-sonnet-5
        kind: code
        effort: medium
        tools: [hire, hire_wait, team, inspect, shell, files]
        gates: []
        ttl_secs: 900
        max_iterations: 1
        cost_budget_usd: 2.0
        max_tool_steps: 80
        ---
        You are a seat of the chain harness.
        """;

    /** The fixture project the chain's worker reads a type of (2e W8); loaded into its own temporary workspace and disposed after the test. */
    @org.junit.jupiter.api.extension.RegisterExtension
    org.jawata.mcp.fixtures.TestProjectHelper fixtures = new org.jawata.mcp.fixtures.TestProjectHelper();

    @Test
    @DisplayName("2e W1: main hires a pm, the pm a chief engineer, the chief engineer a developer, each through the hire tool over the engine's "
        + "own endpoint; every report arrives at the lead that hired, and the ledger holds the three plans")
    void theChainHiresDownAndReportsUp() throws Exception {
        Path dir = Files.createTempDirectory("jawata-chain-harness-");
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        HttpTransport transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", TOKEN), new TransportFixtures.RecordingLifecycle());
        List<HireRegistry.Event> events = new CopyOnWriteArrayList<>();
        Runnable unsubscribe = HireRegistry.shared().subscribe(events::add);
        List<String> endpointEnded = new CopyOnWriteArrayList<>();
        HttpClient client = HttpClient.newHttpClient();
        Thread serving = null;
        try {
            try (InputStream in = TheWholeChainHiresThroughTheEngineTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
                assertNotNull(in, "the stand-in agent is not among the test resources");
                Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
            }
            Path seat = Files.writeString(dir.resolve("chain-seat.md"), SEAT);
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            String brains = JSON.writeValueAsString(Map.of("claude-code", Map.of(
                "command", List.of(java, dir.resolve("FakeAcpAgent.java").toString()),
                // 2e W8: the last of the chain asks the engine for the whole source of this type of the loaded fixture project
                // 2e W10: the lead that reads a developer's report corrects that developer's work once, through team instruct
                // 2e W11: that lead's second developer is given one check, the compile of the project "second", which fails until it has mended
                // 2e W12: the first developer starts a command in the background through the engine's shell tool and ends its turn
                // 2e W14: before it hires the developer, the chief engineer tries three hires whose brief names what is not there: a file,
                // a member of this type of the loaded fixture project, and a test command that is no row of the folder's command table
                // 2e W16: the second developer is hired in a folder of its own that is a git repository, and writes one document there
                "env", Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_CHAIN_READ", "com.example.SearchPatterns",
                    "FAKE_ACP_CHAIN_CORRECTS", "developer", "FAKE_ACP_CHAIN_SECOND_CHECK", "second", "FAKE_ACP_CHAIN_JOB", "yes",
                    "FAKE_ACP_CHAIN_BAD_BRIEFS", "com.example.SearchPatterns", "FAKE_ACP_CHAIN_SECOND_REPO", "second-repo",
                    // 2e W18: before it hires the developer, the chief engineer hires a senior developer whose program answers its prompt
                    // with an error, in the words Cursor's agent gave for a request its provider refused
                    "FAKE_ACP_CHAIN_FAILS", "senior-developer",
                    // 2e W19: each developer that is the last of the chain reads this document whole and a section of it, this code file
                    // whole and a line range of it, and asks a compiler tool one more question
                    "FAKE_ACP_CHAIN_READS", dir.resolve("chain-plan.md") + "|" + dir.resolve("build.gradle")))));
            Files.writeString(dir.resolve("build.gradle"), "// the build file of the chain's folder\n// two lines, so one line of it is a range\n");
            // 2e W16: that folder, a repository with one committed file, so the engine can see what changes in it while the hire runs
            Path secondRepo = Files.createDirectory(dir.resolve("second-repo"));
            Files.writeString(secondRepo.resolve("README.md"), "the second developer's folder\n");
            for (List<String> git : List.of(List.of("git", "init", "-q"), List.of("git", "add", "README.md"),
                    List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base"))) {
                HostProcesses.system().run(org.jawata.core.host.HostCommand.of(git).in(secondRepo));
            }
            // 2e W14: the folder the chain works in has a table of its build and test commands, as a repository has (W13)
            Files.writeString(dir.resolve("jawata-commands.md"), "# The commands of the chain's folder\n\n"
                + "| name | where | command | who | what it is for |\n|---|---|---|---|---|\n"
                + "| one-test | . | `cargo test --lib <test name>` | worker | One test. |\n");
            java.util.concurrent.atomic.AtomicInteger askedOfTheSecond = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger askedOfTheFirst = new java.util.concurrent.atomic.AtomicInteger();
            String choices = "pm=claude-code/claude-sonnet-5;chief-engineer=claude-code/claude-sonnet-5;developer=claude-code/claude-sonnet-5"
                + ";senior-developer=claude-code/claude-sonnet-5";
            EngineSettings settings = key -> HireTool.BRAINS_SETTING.equals(key) ? Optional.of(brains)
                : SettingKeys.SEATS_BRAINS.name().equals(key) ? Optional.of(choices) : Optional.empty();

            PlanLedger plans = new PlanLedger();
            LearnerEventStore journal = new LearnerEventStore(store);
            ToolRegistry registry = new ToolRegistry();
            registry.register(new Tool() {
                @Override
                public String getName() {
                    return "compile_workspace";
                }

                @Override
                public String getDescription() {
                    return "the one check each hire of the chain declares; it answers clean, but for the project \"second\" only once the hire has mended";
                }

                @Override
                public Map<String, Object> getInputSchema() {
                    return Map.of("type", "object", "properties", Map.of());
                }

                @Override
                public ToolResponse execute(JsonNode arguments) {
                    // 2e W11: the second developer's check is red until that developer, sent back for it, has dropped its marker
                    if (arguments != null && "second".equals(arguments.path("projectKey").asText())) {
                        // 2e W16: while that developer's hire runs, a file changes in its folder that no call of any hire wrote, as another
                        // track's work does; the first asking of its check is the moment
                        if (askedOfTheSecond.incrementAndGet() == 1) {
                            try {
                                Files.writeString(dir.resolve("second-repo").resolve("someone-elses.txt"), "changed by nobody the engine recorded\n");
                            } catch (IOException failed) {
                                throw new UncheckedIOException(failed);
                            }
                        }
                        return ToolResponse.success(Map.of("errorCount", Files.exists(dir.resolve("mended.marker")) ? 0 : 1));
                    }
                    // 2e W20: the first developer changes its own file, developer-own.md, on the first asking of the check for a project other than "second"
                    if (askedOfTheFirst.incrementAndGet() == 1) {
                        try {
                            Files.writeString(dir.resolve("developer-own.md"), "the developer's own change, made in its folder\n");
                        } catch (IOException failed) {
                            throw new UncheckedIOException(failed);
                        }
                    }
                    return ToolResponse.success(Map.of("errorCount", 0));
                }
            });
            registry.register(new HireWaitTool(HireRegistry.shared()));
            // 2e W19: the real files tool, so a worker's read of a document and of a code file is answered, and kept, as the engine does it
            registry.register(new FilesTool());
            // 2e W12: the real shell tool, so the worker's background command is started, owned and ended as the engine does it
            registry.register(new ShellTool());
            // 2e W10: the real team tool, which asks the hire tool of this registry to continue a worker whose run has ended
            registry.register(new TeamTool(() -> registry));
            // 2e W8: the real inspect tool over a loaded fixture project, so the worker's read of a whole type is answered as the engine answers it
            org.jawata.resident.workspace.JdtServiceImpl loaded = fixtures.loadProject("simple-maven");
            registry.register(new InspectTool(() -> loaded));
            McpProtocolHandler protocol = new McpProtocolHandler(registry);
            serving = new Thread(() -> {
                try {
                    transport.run(protocol::processMessage);
                } catch (Exception closed) {
                    // the run ends when the test closes the transport; an end before that is said with what the test saw
                    endpointEnded.add(closed.toString());
                }
            }, "chain-harness-endpoint");
            serving.setDaemon(true);
            serving.start();
            String url = "http://127.0.0.1:" + transport.getActualPort() + "/mcp";
            registry.register(new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), plans, () -> journal,
                () -> registry, () -> new SelfEndpoint(url, TOKEN), () -> null, () -> settings, null, () -> null, null));

            // main: a client with a session of its own that is no hire's. The engine completes the hirer only for a caller it knows (a running
            // hire, or the chat's principal), so this one names itself, and a session that is no hire's may hire as main.
            String main = "chain-main-" + Long.toHexString(System.nanoTime());
            // a pm runs one sprint plan and is refused without one, so the chain has a plan file of its own
            Path sprintPlan = Files.writeString(dir.resolve("chain-plan.md"), "# The chain harness's plan\n\nOne stage: the chain hires down and reports up.\n");
            // 2e W20: the folder the first developer works in is a repository whose files are committed as the base, so the engine sees the file it changes
            for (List<String> git : List.of(List.of("git", "init", "-q"),
                    List.of("git", "add", "FakeAcpAgent.java", "chain-seat.md", "build.gradle", "jawata-commands.md", "chain-plan.md"),
                    List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base"))) {
                HostProcesses.system().run(org.jawata.core.host.HostCommand.of(git).in(dir));
            }
            ObjectNode hire = JSON.createObjectNode().put("hirer", "main").put("seat", "pm").put("seatFile", seat.toString()).put("task", "leading the chain")
                .put("brief", "CHAINHIRE[chief-engineer,developer|" + seat + "|" + dir + "]").put("workingDirectory", dir.toString())
                .put("boardFile", sprintPlan.toString());
            hire.putArray("steps").addObject().put("tool", "compile_workspace").putObject("arguments");
            // main's calls: a tools/call on the engine's endpoint under main's own session id; what comes back is the tool's own answer
            BiFunction<String, ObjectNode, JsonNode> asMain = (tool, arguments) -> {
                ObjectNode call = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
                call.putObject("params").put("name", tool).set("arguments", arguments);
                try {
                    HttpResponse<String> answered = client.send(HttpRequest.newBuilder(URI.create(url))
                        .header("Authorization", "Bearer " + TOKEN).header(SelfEndpoint.SESSION_HEADER, main).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(call))).build(), HttpResponse.BodyHandlers.ofString());
                    return JSON.readTree(JSON.readTree(answered.body()).path("result").path("content").path(0).path("text").asText(answered.body()));
                } catch (IOException failed) {
                    throw new UncheckedIOException("main's call of " + tool + " did not come back", failed);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("main's call of " + tool + " was interrupted", interrupted);
                }
            };
            JsonNode started = asMain.apply("hire", hire);
            assertTrue(started.path("success").asBoolean(false), "main's hire of the pm was not started: " + started);
            String pmPlan = started.path("data").path("hireId").asText();

            // the cards while the chain runs: the engine's list of the hires under main's session, as the panel reads it, with the hire above each
            Map<String, String> parentOnCard = new LinkedHashMap<>();
            long until = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < until
                && events.stream().noneMatch(event -> "finished".equals(event.kind()) && pmPlan.equals(event.planId()))) {
                for (Map<String, Object> card : HireRegistry.shared().teamOf(main)) {
                    parentOnCard.put(String.valueOf(card.get("planId")), String.valueOf(card.get("parentPlanId")));
                }
                Thread.sleep(50);
            }
            // every hire of the chain has ended before anything is read, so a hire its lead did not wait for is seen as that and not as missing
            long settled = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < settled && events.stream().map(HireRegistry.Event::planId).anyMatch(HireRegistry.shared()::isRunningPlan)) {
                Thread.sleep(100);
            }
            // main takes the pm's report as a client without the chat does
            JsonNode taken = asMain.apply("hire_wait", JSON.createObjectNode().put("hireId", pmPlan).put("waitSeconds", 5));

            // 2e W14: a hire the engine refused is told as ended too, with no plan and the refusal as its error; the chain's own hires are
            // the ones that have a plan
            List<HireRegistry.Event> refusedHires = events.stream().filter(event -> "finished".equals(event.kind()) && event.planId().isEmpty()).toList();
            List<HireRegistry.Event> finished = events.stream().filter(event -> "finished".equals(event.kind()) && !event.planId().isEmpty()).toList();
            HireRegistry.Event pm = finished.stream().filter(event -> "pm".equals(event.seat())).findFirst().orElse(null);
            HireRegistry.Event chief = finished.stream().filter(event -> "chief-engineer".equals(event.seat())).findFirst().orElse(null);
            HireRegistry.Event developer = finished.stream().filter(event -> "developer".equals(event.seat())).findFirst().orElse(null);
            // 2e W10: the chief engineer hires a second developer with a clean session after the first one's report, and at the second one's
            // report corrects the FIRST one's work; so the third developer run is the correction, and the seat's last session is not the first's
            HireRegistry.Event second = finished.stream().filter(event -> "developer".equals(event.seat())).skip(1).findFirst().orElse(null);
            HireRegistry.Event correction = finished.stream().filter(event -> "developer".equals(event.seat())).skip(2).findFirst().orElse(null);
            String seen = "finished, in the order they ended: " + finished.stream().map(event -> event.seat() + " " + event.planId() + " led by "
                + event.leadId() + ": " + event.answer()).toList() + "; the endpoint: " + endpointEnded;
            assertAll(
                () -> assertNotNull(pm, "the pm's hire did not finish; " + seen),
                () -> assertNotNull(chief, "no chief engineer's hire finished; " + seen),
                () -> assertNotNull(developer, "no developer's hire finished; " + seen),
                () -> assertNotNull(second, "the chief engineer's second developer did not finish; " + seen),
                () -> assertNotNull(correction, "THE CLAIM (2e W10): the chief engineer's correction started no run that continues the developer; " + seen));
            // 2e W18: the chief engineer's senior developer, whose program answered its prompt with an error; what its lead reads of it, and the
            // reasons its card in the Agent Control panel is made of (the card's "Ended because" joins them)
            HireRegistry.Event failedWorker = finished.stream().filter(event -> "senior-developer".equals(event.seat())).findFirst().orElse(null);
            assertNotNull(failedWorker, "the chief engineer's senior developer, whose program fails, did not finish; " + seen);
            String reportOfTheFailed = org.jawata.mcp.execution.HireReport.of(failedWorker, List.of());
            String cardOfTheFailed = String.join("; ", org.jawata.mcp.execution.HireOutcome.reasons(failedWorker.answer()));
            String whoFailed = org.jawata.mcp.execution.BrainRoster.labelOf("claude-code") + " did not answer: its provider turned the request away";
            // 2e W19: the rows of the chief engineer's record that name what more than one agent under it read
            List<JsonNode> readByBoth = new CopyOnWriteArrayList<>();
            chief.answer().path("read").path("readByMoreThanOne").forEach(readByBoth::add);
            // 2e W16: the report of the second developer as its lead reads it
            String reportOfTheSecond = second == null ? "the second developer did not finish" : org.jawata.mcp.execution.HireReport.of(second, List.of());
            // 2e W11: what the stand-ins were told when the engine sent one of them back, a line each, opened by the session it was told in
            List<String> sentBack = Files.exists(dir.resolve("sent-back.txt")) ? Files.readAllLines(dir.resolve("sent-back.txt")) : List.of();
            List<String> ledger = plans.view().stream().map(plan -> plan.id().value()).toList();
            List<String> chain = List.of("developer", "developer", "developer", "chief-engineer", "pm");
            List<String> endedInOrder = finished.stream().map(HireRegistry.Event::seat).filter(chain::contains).toList();
            List<Map<String, Object>> endedCards = HireRegistry.shared().endedOf(main);
            List<String> endedPlans = endedCards.stream().map(card -> String.valueOf(card.get("planId"))).toList();
            System.out.println("CHAIN-HARNESS ended in order " + endedInOrder + "; cards while running (plan=parent) " + parentOnCard
                + "; cards after the end " + endedCards + "; main took " + taken.path("data").path("state").asText() + " newToYou="
                + taken.path("data").path("newToYou").asText());
            assertAll(
                () -> assertEquals(pmPlan, pm.planId(), "the pm that finished is not the hire main started"),
                () -> assertEquals(chain, endedInOrder, "a lead ended before its hire did, so it did not wait for that hire's report; " + seen),
                () -> assertEquals(main, pm.leadId(), "the pm is not led by main's session; " + seen),
                () -> assertEquals(pm.planId(), chief.leadId(), "the chief engineer is not led by the pm; " + seen),
                () -> assertEquals(chief.planId(), developer.leadId(), "the developer is not led by the chief engineer; " + seen),
                () -> assertTrue(developer.answer().path("answer").asText().contains("CHAIN-LEAF done"), "the developer did not answer; " + seen),
                // 2e W5: each hire of the chain, the two that lead and the worker, was started without the skill listing and the instruction files
                () -> assertEquals(List.of(STARTED_CUT, STARTED_CUT, STARTED_CUT),
                    List.of(pm, chief, developer).stream().map(event -> event.answer().path("answer").asText().replaceAll("(?s).*CHAIN-CUT\\[([^\\]]*)\\].*", "$1")).toList(),
                    "a hire of the chain (pm, chief engineer, developer in this order) was not started without the skill listing, the CLAUDE.md "
                        + "files and the memory file; " + seen),
                // 2e W8: the worker asked the engine for a whole type's source and was given the type's members first, and no source
                () -> assertTrue(developer.answer().path("answer").asText().contains("CHAIN-READ[members, no source]"),
                    "the worker's read of a whole type was not answered with the type's members first; " + seen),
                // 2e W6: each hire's own process carries the mark of a hire with that hire's plan id; the studio's prompt hook tells a hire's
                // session by it and puts no mode line of the person's chat into it
                () -> assertEquals(List.of(pm.planId(), chief.planId(), developer.planId()),
                    List.of(pm, chief, developer).stream().map(event -> event.answer().path("answer").asText().replaceAll("(?s).*CHAIN-MARK\\[([^\\]]*)\\].*", "$1")).toList(),
                    "the process of a hire of the chain (pm, chief engineer, developer in this order) does not carry the mark of a hire "
                        + "(JAWATA_HIRE_PLAN) with its own plan id; " + seen),
                // 2e W10: a correction continues the worker who did the work. The run the correction started is led by the chief engineer, is
                // the same agent by name, runs in the developer's own brain session (it gives back the word the first run kept there, and names
                // the same session), and says which hire it continues
                () -> assertEquals(chief.planId(), correction.leadId(), "the run that continues the developer is not led by the chief engineer; " + seen),
                () -> assertEquals(developer.name(), correction.name(), "the run that continues the developer is not the same agent by name; " + seen),
                () -> assertEquals("the-word-of-" + developer.planId(), correction.answer().path("answer").asText(),
                    "the correction did not run in the first developer's own session: it does not give back the word that developer's run kept "
                        + "there (the second developer's word would be the-word-of-" + second.planId() + "); " + seen),
                () -> assertEquals(developer.answer().path("brainSessionId").asText("none of the first"), correction.answer().path("brainSessionId").asText("none"),
                    "the correction ran in another brain session than the first developer's; " + seen),
                () -> assertTrue(!developer.answer().path("brainSessionId").asText("first").equals(second.answer().path("brainSessionId").asText("second")),
                    "CONTROL: the second developer ran in the first one's session, so the seat's last session and the corrected one are the same "
                        + "and this test cannot tell them apart; " + seen),
                () -> assertEquals(developer.planId(), correction.answer().path("continues").asText(), "the correction's answer does not name the hire it continues; " + seen),
                // 2e W16: a hire's report lists only its own changes. In the second developer's folder two files changed while it ran: the
                // document it wrote with its own editor, and a file nobody's call wrote. Both are in the hire's record (a commit reads it);
                // the report its lead reads names its own document and counts the other
                () -> assertTrue(second.answer().path("changedFiles").toString().contains("leaf-own.md")
                    && second.answer().path("changedFiles").toString().contains("someone-elses.txt"),
                    "CONTROL: the second developer's record does not hold both files that changed in its folder: " + second.answer().path("changedFiles")
                        + " (" + second.answer().path("changedFilesBasis").asText() + ")"),
                () -> assertEquals("[\"someone-elses.txt\"]", second.answer().path("changedUnrecorded").toString(),
                    "the file no call wrote is not told apart from the hire's own: " + second.answer().path("changedUnrecorded")),
                () -> assertTrue(reportOfTheSecond.contains("Files changed: 1 (leaf-own.md)\n"),
                    "THE CLAIM (2e W16): the second developer's report does not name its own file, and only that: " + reportOfTheSecond),
                () -> assertTrue(!reportOfTheSecond.contains("someone-elses.txt")
                    && reportOfTheSecond.contains("Also changed in its folder while it ran: 1 with no write of this hire recorded"),
                    "the file nobody's call wrote is named in the second developer's report, or not counted: " + reportOfTheSecond),
                // 2e W14: a brief is checked before the hire starts. The chief engineer's three hires whose brief named a file that does not
                // exist, a member the type does not have, and a test command that is no row of the folder's table were each refused, with
                // the missing thing named, and none of them was started
                () -> assertTrue(chief.answer().path("answer").asText().contains("CHAIN-BRIEFS[file=BRIEF_NAMES_WHAT_IS_NOT_THERE:named "
                    + "member=BRIEF_NAMES_WHAT_IS_NOT_THERE:named command=BRIEF_NAMES_WHAT_IS_NOT_THERE:named]"),
                    "THE CLAIM (2e W14): a hire whose brief names a missing file, a missing member or an unknown test command was not refused "
                        + "naming it; the chief engineer's answer says: "
                        + chief.answer().path("answer").asText().replaceAll("(?s).*(CHAIN-BRIEFS\\[[^\\]]*\\]).*", "$1") + "; " + seen),
                () -> assertEquals(List.of("developer", "developer", "developer"), refusedHires.stream().map(HireRegistry.Event::seat).toList(),
                    "the three refused hires, and no other, are told as ended without a plan: " + refusedHires.stream().map(event -> event.seat()
                        + ": " + event.answer().path("error").asText()).toList()),
                () -> assertTrue(refusedHires.stream().allMatch(event -> event.answer().path("error").asText().contains("the brief names what is not there")),
                    "a hire told as ended without a plan is not one of the three refused for its brief: "
                        + refusedHires.stream().map(event -> event.answer().path("error").asText()).toList()),
                // 2e W18: an agent's failure reaches the person in plain words. The senior developer's program answered its prompt with
                // "RetriableError: [resource_exhausted] Error". Its hire ended failed, and why is one sentence that names the program, says
                // what the failure means and the ways out, and quotes the program: in the hire's answer, in the report its lead reads, and
                // in the reasons its card shows
                () -> assertTrue(failedWorker.answer().path("answer").asText().startsWith(whoFailed)
                    && failedWorker.answer().path("answer").asText().contains("\"RetriableError: [resource_exhausted] Error\""),
                    "THE CLAIM (2e W18): the answer of a hire whose program failed does not say who did not answer and why, with the program's own "
                        + "words: " + failedWorker.answer().path("answer").asText() + "; " + seen),
                () -> assertEquals("failed", org.jawata.mcp.execution.HireOutcome.stateOf(org.jawata.mcp.execution.HireOutcome.reasons(failedWorker.answer())),
                    "a hire whose program failed did not end failed: " + failedWorker.answer()),
                () -> assertTrue(reportOfTheFailed.contains(whoFailed) && reportOfTheFailed.contains("choose another agent for this role on the Seats page"),
                    "the report a lead reads of a hire whose program failed does not carry the sentence with the ways out: " + reportOfTheFailed),
                () -> assertTrue(cardOfTheFailed.contains(whoFailed) && cardOfTheFailed.contains("choose another agent for this role on the Seats page"),
                    "the reasons the card of a hire whose program failed shows do not carry the sentence with the ways out: " + cardOfTheFailed),
                // 2e W19: what was read is recorded. The first developer read a document whole and a section of it, a code file whole and
                // a line range of it, and asked the compiler two questions (the whole type of W8, answered with its members, and the type's
                // members). Its record holds one read of each of the four kinds and two compiler answers, each with a size; its start is a
                // first arrival, and the run that corrects it is a correction
                () -> assertEquals("documentWhole=1 documentSection=1 wholeFile=1 lineRange=1 compilerAnswer=2",
                    String.join(" ", List.of("documentWhole", "documentSection", "wholeFile", "lineRange", "compilerAnswer").stream()
                        .map(kind -> kind + "=" + developer.answer().path("read").path("byKind").path(kind).path("reads").asInt(0)).toList()),
                    "THE CLAIM (2e W19): the first developer's record does not hold what it read by kind: " + developer.answer().path("read")),
                () -> assertTrue(developer.answer().path("read").path("byKind").path("documentWhole").path("chars").asInt(0) > "# The chain harness's plan".length(),
                    "the document read whole is recorded with no size: " + developer.answer().path("read")),
                () -> assertEquals("first", developer.answer().path("read").path("arrivals").path(0).path("kind").asText(),
                    "the first developer's start is not recorded as a first arrival: " + developer.answer().path("read")),
                () -> assertEquals("correction", correction.answer().path("read").path("arrivals").path(0).path("kind").asText(),
                    "the run that corrects the first developer's work is not recorded as a correction: " + correction.answer().path("read")),
                // and the second developer read the same things: the chief engineer's record names the document as read by more than one
                // agent, with both of them
                () -> assertTrue(readByBoth.stream()
                        .anyMatch(row -> row.path("item").asText().endsWith("chain-plan.md") && row.path("readBy").size() == 2
                            && row.path("readBy").toString().contains(developer.name() + " · developer")
                            && row.path("readBy").toString().contains(second.name() + " · developer") && row.path("reads").asInt() == 4),
                    "THE CLAIM (2e W19): the chief engineer's record does not name the document its two developers both read, with who read it "
                        + "and how often: " + chief.answer().path("read")),
                // 2e W12: a worker does not stop after one step. The first developer started a command in the background through the engine's
                // shell tool and ended its turn; the engine gave it the command's end as its next turn, and that turn told it to go on
                () -> assertTrue(developer.answer().path("answer").asText().contains("CHAIN-JOB[started]"),
                    "CONTROL: the first developer's background command was not started through the engine's shell tool; " + seen),
                () -> assertTrue(developer.answer().path("answer").asText().contains("CHAIN-JOB-ENDED[told to go on]"),
                    "THE CLAIM (2e W12): the first developer was not given the end of its background command as a turn that tells it to go on; " + seen),
                // 2e W11: a failed check sends the same hire back before it ends. The second developer's one check failed when its first turn
                // ended; the engine told that same session which check, it mended, and its hire ended passed with the answer it then gave
                () -> assertEquals(1, sentBack.size(), "THE CLAIM (2e W11): the second developer, whose check failed at the end of its turn, was not "
                    + "sent back once: " + sentBack + "; " + seen),
                () -> assertTrue(String.join("\n", sentBack).startsWith(second.answer().path("brainSessionId").asText("no session") + "|"),
                    "the hire sent back is not the second developer in its own session: " + sentBack + "; " + seen),
                () -> assertTrue(String.join("\n", sentBack).contains("check 1 of 1 (compile_workspace)"),
                    "the second developer was not told which check did not pass: " + sentBack),
                () -> assertTrue(second.answer().path("complete").asBoolean(false), "the second developer's hire did not end passed after it mended; " + seen),
                () -> assertTrue(second.answer().path("answer").asText().contains("CHAIN-LEAF done")
                    && second.answer().path("answer").asText().contains("CHAIN-MENDED"),
                    "the second developer's report is not the whole answer it gave after it was sent back; " + seen),
                () -> assertEquals(2, askedOfTheSecond.get(), "the second developer's check is asked when its first turn ends and once after it mended"),
                // the chief engineer's last turn reads the report of the correction, which it got only by reading the first report and correcting it
                () -> assertTrue(chief.answer().path("answer").asText().contains("report read: Hire: " + correction.name() + " · developer ("
                    + correction.planId() + ")"), "the report of the corrected developer did not arrive at the chief engineer; " + seen),
                () -> assertTrue(pm.answer().path("answer").asText().contains("report read: Hire: " + chief.name() + " · chief-engineer ("
                    + chief.planId() + ")"), "the chief engineer's report did not arrive at the pm; " + seen),
                () -> assertEquals("finished", taken.path("data").path("state").asText(), "main was not given the pm's report by hire_wait: " + taken),
                () -> assertEquals(pmPlan, taken.path("data").path("report").path("plan").asText(), "the report main took is not the pm's: " + taken),
                () -> assertTrue(taken.path("data").path("newToYou").asBoolean(false), "the pm's report was not new to main when it took it: " + taken),
                () -> assertEquals("", parentOnCard.get(pm.planId()), "the pm's card while it ran names a hire above it, and main is none: " + parentOnCard),
                () -> assertEquals(pm.planId(), parentOnCard.get(chief.planId()), "the chief engineer's card while it ran is not under the pm's: " + parentOnCard),
                () -> assertEquals(chief.planId(), parentOnCard.get(developer.planId()),
                    "the developer's card while it ran is not under the chief engineer's: " + parentOnCard),
                // The engine's list of ended hires holds every hire that ended, each under its own plan id: the first developer's run and the
                // run that continued it are two entries. (Corrected with 2e W12: until then this test held that the first developer's entry
                // was gone after its correction. It was gone because the second developer had the same seat and the same brief, word for
                // word, and the list keeps one entry per seat and brief; with a brief of its own the first developer's entry stays.)
                () -> assertTrue(endedPlans.containsAll(List.of(pm.planId(), chief.planId(), developer.planId(), second.planId(), correction.planId())),
                    "the engine's list of ended hires under main's session does not hold the pm, the chief engineer, the first developer, the "
                        + "second developer and the run that continued the first: " + endedCards + "; " + seen),
                () -> assertTrue(endedCards.stream().noneMatch(card -> String.valueOf(card.get("state")).isBlank()),
                    "an ended card says no state: " + endedCards),
                () -> assertTrue(ledger.containsAll(List.of(pm.planId(), chief.planId(), developer.planId(), second.planId(), correction.planId())),
                    "the plan ledger does not hold the five plans: " + ledger + "; " + seen));
        } finally {
            unsubscribe.run();
            long until = System.currentTimeMillis() + 20_000;
            while (System.currentTimeMillis() < until && events.stream().map(HireRegistry.Event::planId).anyMatch(HireRegistry.shared()::isRunningPlan)) {
                Thread.sleep(100);
            }
            client.close();
            transport.close();
            if (serving != null) {
                serving.join(5_000);
            }
            store.close();
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
        // whoever creates it removes it: no hire of this test may stay registered as running for the class that runs next in this JVM
        assertEquals(List.of(), events.stream().map(HireRegistry.Event::planId).distinct().filter(HireRegistry.shared()::isRunningPlan).toList(),
            "a hire of the chain is still registered as running after the test ended");
    }
}
