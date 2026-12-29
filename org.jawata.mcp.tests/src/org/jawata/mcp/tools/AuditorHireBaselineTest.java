package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.AuditOrder;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 P107b: a hire of the spec-auditor given an {@code audit} asks the project record of the hirer's chat for the order the auditor is handed
 * ({@link ProjectRecord#auditOrder}) after the malformed-audit refusal and before any brain starts; the record's refusal refuses the hire with its own
 * sentence, and a composed order is held with the hire, put at the head of the brief the brain is given, and written into the audit the hire leaves.
 * Each hire goes through {@link HireTool#runAndKeep} with a stand-in host that counts the brains it was asked to start and keeps the command line it
 * was asked to start them with.
 */
class AuditorHireBaselineTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String BRIEF = "Audit the spec of sprint 28k against its raw document.";

    private static final String CHOICES = "spec-auditor=claude-code/claude-sonnet-5;cataloguer=claude-code/claude-sonnet-5";
    private static final String REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}";

    private static final String SIGN_OFF = "Every raw item is disposed.\nVERDICT: SIGN-OFF";

    private Path dir;
    private Path plansFolder;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;
    private final List<String> briefsUsed = new ArrayList<>();

    /** What one hire came to: the tool's answer and the commands the stand-in host was asked to start. */
    private record Hired1(ToolResponse answer, List<HostCommand> started) {
        int brainsStarted() {
            return started.size();
        }
    }

    /** A project record holding sprint 28k with its documents on disk. */
    private record Held(ProjectRecord record, Sprint sprint) {
    }

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-auditor-hire-baseline-");
        plansFolder = Files.createDirectory(dir.resolve("plans"));
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
    }

    @AfterEach
    void tearDown() throws Exception {
        for (String brief : briefsUsed) {
            for (String seat : List.of("spec-auditor", "cataloguer")) {
                waitUntilTheHireHasLeft(seat, brief);
                if (HireRegistry.shared().nameOf(seat, brief).isPresent()) {
                    HireRegistry.shared().stopNaming(seat, brief);
                }
            }
        }
        if (store != null) {
            store.close();
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort; the temp dir is the OS's problem after this
                    }
                });
            }
        }
    }

    private void waitUntilTheHireHasLeft(String seat, String brief) throws InterruptedException {
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf(seat, brief).isPresent()) {
            Thread.sleep(20);
        }
    }

    /** A record holding sprint 28k with real brainstorm, spec and plan files. */
    private Held sprintRecord() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28k", plansFolder, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k");
        return new Held(record, sprint);
    }

    /** Signs the spec of 28k through the lock: a hired SIGN-OFF audit of the raw-to-spec gate on its version, then his sign-off from the host. */
    private static void signTheSpec(Held held) {
        held.record().auditHireEnded("fixture", "spec-auditor", new AuditOrder("28k", Gate.RAW_SPEC, ""), SIGN_OFF);
        assertTrue(held.record().signOff(Channel.HOST, "28k", DocumentStep.SPEC).applied(), "the fixture signs the spec");
    }

    private static ObjectNode auditOf(String sprint, String gate, String checkpoint) {
        ObjectNode audit = JSON.createObjectNode().put("sprint", sprint).put("gate", gate);
        if (checkpoint != null) {
            audit.put("checkpoint", checkpoint);
        }
        return audit;
    }

    private Path seatFileOf(String seat) throws IOException {
        Path seats = Files.createDirectories(dir.resolve("seats"));
        Path file = seats.resolve(seat + ".md");
        Files.writeString(file, "---\nname: " + seat + "\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\n"
            + "tools: [inspect, search_symbols, analyze, experience]\ngates: []\nttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the "
            + seat + " seat.\n");
        return file;
    }

    private ObjectNode hireOfSeat(String seat, String brief, JsonNode audit) throws IOException {
        Path note = Files.createDirectories(dir.resolve("search")).resolve("note.md");
        Files.writeString(note, "alpha\n");
        ObjectNode gate = JSON.createObjectNode().put("tool", "files");
        gate.set("arguments", JSON.createObjectNode().put("action", "search").put("folder", note.getParent().toString()).put("glob", "note.md").put("pattern", "alpha"));
        ObjectNode arguments = JSON.createObjectNode()
            .put("hirer", "spec-auditor".equals(seat) ? "main" : "chief-engineer")
            .put("seat", seat)
            .put("seatFile", seatFileOf(seat).toString())
            .put("brief", brief)
            .put("task", "auditing the spec of 28k")
            .put("workingDirectory", dir.toString());
        arguments.set("steps", JSON.createArrayNode().add(gate));
        if (audit != null) {
            arguments.set("audit", audit);
        }
        return arguments;
    }

    private HireTool toolOf(List<HostCommand> started, String answer, String whileRunning, Function<String, ProjectRecord> records) {
        HostProcesses processes = new StandsIn(started, answer, whileRunning);
        ToolRegistry gates = new ToolRegistry();
        gates.register(new FilesTool());
        EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of(CHOICES)
            : HireTool.BRAINS_SETTING.equals(name) ? Optional.of(REGISTRY) : Optional.empty();
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token");
        return new HireTool(processes, artifacts, plans, () -> events, () -> gates, () -> endpoint, () -> null, () -> held, null, () -> null, records);
    }

    /**
     * One hire of the seat with the brief, given the audit (none when null), by a call that no session made, with the brain saying {@code answer}
     * after it ran the shell lines {@code whileRunning}.
     */
    private Hired1 hired(String seat, String brief, String answer, String whileRunning, JsonNode audit, Function<String, ProjectRecord> records) throws Exception {
        briefsUsed.add(brief);
        List<HostCommand> started = new ArrayList<>();
        HireTool tool = toolOf(started, answer, whileRunning, records);
        JsonNode arguments = hireOfSeat(seat, brief, audit);
        ToolResponse response = tool.runAndKeep(arguments, new HireTool.HireCall(arguments, Optional.empty()));
        waitUntilTheHireHasLeft(seat, brief);
        return new Hired1(response, started);
    }

    /** The common hire of 28k's spec-auditor: the standard brief, a brain that says SIGN-OFF and does nothing else. */
    private Hired1 auditorHired(JsonNode audit, Function<String, ProjectRecord> records) throws Exception {
        return hired("spec-auditor", BRIEF, SIGN_OFF, "", audit, records);
    }

    private static String saidBy(Hired1 hired) {
        return hired.answer().isSuccess() ? "(success)" : hired.answer().getError().getCode() + ": " + hired.answer().getError().getMessage();
    }

    /** The hire was refused as a precondition not met, its message holds the record's sentence, and no brain was started. */
    private static void assertRefusedWith(Hired1 hired, String sentence) {
        String said = saidBy(hired);
        assertAll(said,
            () -> assertFalse(hired.answer().isSuccess(), "the hire was not refused"),
            () -> assertEquals("PRECONDITION_NOT_MET", hired.answer().isSuccess() ? "" : hired.answer().getError().getCode()),
            () -> assertTrue(said.contains(sentence), "the refusal does not hold \"" + sentence + "\": " + said),
            () -> assertEquals(0, hired.brainsStarted(), "a brain was started for a refused hire"));
    }

    @Test
    @DisplayName("I1a: a spec-auditor hire given audit SPEC_PLAN of a sprint whose spec is not signed is refused with the record's sentence, no brain starts, and no audit is written")
    void anUnsignedSpecRefusesThePlanAudit() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = auditorHired(auditOf("28k", "SPEC_PLAN", null), chat -> held.record());

        assertRefusedWith(hired, "the plan is audited against the signed spec; 28k's spec is not signed");
        assertTrue(held.sprint().audits().isEmpty(), "audits written: " + held.sprint().audits());
    }

    @Test
    @DisplayName("I1b: a spec-auditor hire given audit RAW_SPEC of a sprint with no spec document is refused with the record's sentence, no brain starts")
    void aMissingSpecDocumentRefusesTheRawSpecAudit() throws Exception {
        Held held = sprintRecord();
        Files.delete(Path.of(held.sprint().documents().spec()));

        Hired1 hired = auditorHired(auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        assertRefusedWith(hired, "the spec of 28k has no document to audit");
        assertTrue(held.sprint().audits().isEmpty(), "audits written: " + held.sprint().audits());
    }

    @Test
    @DisplayName("I1c: a spec-auditor hire given audit CHECKPOINT naming a checkpoint no stage of the sprint has is refused with the record's sentence, no brain starts")
    void anUnknownCheckpointRefusesTheCheckpointAudit() throws Exception {
        Held held = sprintRecord();
        signTheSpec(held);
        int auditsBefore = held.sprint().audits().size();

        Hired1 hired = auditorHired(auditOf("28k", "CHECKPOINT", "C9"), chat -> held.record());

        assertRefusedWith(hired, "28k has no stage with checkpoint C9");
        assertEquals(auditsBefore, held.sprint().audits().size(), "audits written: " + held.sprint().audits());
    }

    @Test
    @DisplayName("I1d: a spec-auditor hire for a sprint the record does not hold is refused with the record's sentence, no brain starts")
    void anUnknownSprintRefusesTheHire() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = auditorHired(auditOf("28z", "RAW_SPEC", null), chat -> held.record());

        assertRefusedWith(hired, "audit order refused: the project record holds no sprint 28z");
    }

    @Test
    @DisplayName("I1e, the control: a spec-auditor hire given a valid audit of a sprint whose documents the record holds is not refused and its brain starts")
    void aValidAuditOfHeldDocumentsIsNotRefused() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = auditorHired(auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals(1, hired.brainsStarted()));
    }

    @Test
    @DisplayName("I1f, the control: a spec-auditor hire given a valid audit in a chat with no record is not refused and its brain starts")
    void aChatWithNoRecordIsNotRefused() throws Exception {
        Hired1 hired = auditorHired(auditOf("28k", "RAW_SPEC", null), chat -> null);

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals(1, hired.brainsStarted()));
    }

    /** The SHA-256 (lowercase hex) of the file's bytes, computed here and not through the production helper. */
    private static String shaOf(String path) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(path))));
    }

    private static String sha12(String sha) {
        return sha.substring(0, 12);
    }

    /** Runs git in the folder (author and committer set, no signing) and answers its trimmed output; throws when git ends with a code other than 0. */
    private static String git(Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", folder.toString(), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
        if (process.waitFor() != 0) {
            throw new IOException("git " + String.join(" ", arguments) + ": " + output);
        }
        return output;
    }

    /** A new git repository with one empty commit, in a folder of the scratch directory. */
    private Path repositoryWithOneCommit() throws Exception {
        Path repository = Files.createDirectory(dir.resolve("repository"));
        git(repository, "init");
        git(repository, "commit", "--allow-empty", "-m", "x");
        return repository;
    }

    /** The brief the brain was given: what follows the heading of the brief in the prompt the first command was started with. */
    private static String briefGiven(Hired1 hired) {
        List<String> argv = hired.started().get(0).argv();
        String prompt = argv.get(argv.indexOf("-p") + 1);
        String heading = "## Your brief\n\n";
        assertTrue(prompt.contains(heading), "the prompt holds no brief: " + prompt);
        return prompt.substring(prompt.indexOf(heading) + heading.length());
    }

    @Test
    @DisplayName("I2a: audit RAW_SPEC whose main wrote a brief that begins \"Baseline: other.md at 000000000000\" is given a brief whose first line is the engine's line for the record's documents and whose rest, after one blank line, is main's text unchanged")
    void theEnginesLineIsTheFirstLineAndMainsTextFollowsUnchanged() throws Exception {
        Held held = sprintRecord();
        String mains = "Baseline: other.md at 000000000000\n" + BRIEF;
        String engines = "Baseline: " + held.sprint().documents().brainstorm() + " at " + sha12(shaOf(held.sprint().documents().brainstorm()))
            + ". Audit: " + held.sprint().documents().spec() + " at " + sha12(shaOf(held.sprint().documents().spec())) + ".";

        Hired1 hired = hired("spec-auditor", mains, SIGN_OFF, "", auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals(1, hired.brainsStarted()),
            () -> assertEquals(engines, briefGiven(hired).lines().findFirst().orElse("")),
            () -> assertTrue(briefGiven(hired).startsWith(engines + "\n\n" + mains), "the brief is not the engine's line, one blank line, main's text: " + briefGiven(hired)));
    }

    @Test
    @DisplayName("I2b: audit SPEC_PLAN of a sprint whose spec was signed and then edited: the first line names the spec at the SIGNED sha with the signing instant, and the plan at the plan file's sha")
    void theLineNamesTheSignedSpecAndThePlan() throws Exception {
        Held held = sprintRecord();
        signTheSpec(held);
        String signedSha = shaOf(held.sprint().documents().spec());
        Files.writeString(Path.of(held.sprint().documents().spec()), "the spec of 28k, edited after the signature");
        var signed = held.sprint().documentStep(DocumentStep.SPEC).signed();
        String engines = "Baseline: " + held.sprint().documents().spec() + " at " + sha12(signedSha) + ", signed " + signed.at()
            + ". Audit: " + held.sprint().documents().plan() + " at " + sha12(shaOf(held.sprint().documents().plan())) + ".";

        Hired1 hired = auditorHired(auditOf("28k", "SPEC_PLAN", null), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals(signedSha, signed.sha256(), "the fixture signed the version it hashed"),
            () -> assertFalse(sha12(signedSha).equals(sha12(shaOf(held.sprint().documents().spec()))), "the spec file was edited after the signature"),
            () -> assertEquals(engines + " the spec changed after its sign-off of " + signed.at().atZone(java.time.ZoneOffset.UTC).toLocalDate()
                + " (" + held.sprint().documentStep(DocumentStep.SPEC).entries().get(held.sprint().documentStep(DocumentStep.SPEC).entries().size() - 1).way()
                + "); the change is part of what is audited.", briefGiven(hired).lines().findFirst().orElse("")));
    }

    @Test
    @DisplayName("I2c: audit CHECKPOINT of a stage with one git repository: the first line's audit part names the repository folder and the first 12 characters of its head")
    void theLineNamesTheRepositoryAndItsHead() throws Exception {
        Held held = sprintRecord();
        signTheSpec(held);
        Path repository = repositoryWithOneCommit();
        assertTrue(held.sprint().addStage("S1", "", "first", "from the plan", "C1", false, "", List.of(repository.toString())), "the fixture cuts stage S1");
        String head = git(repository, "rev-parse", "HEAD");

        Hired1 hired = auditorHired(auditOf("28k", "CHECKPOINT", "C1"), chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertEquals(40, head.length(), "the fixture's head is a git object name"),
            () -> assertTrue(briefGiven(hired).startsWith("Baseline: " + held.sprint().documents().spec() + " at "), "the brief does not start with the engine's line: " + briefGiven(hired)),
            () -> assertTrue(briefGiven(hired).lines().findFirst().orElse("").endsWith(". Audit: " + repository + " at " + sha12(head) + "."),
                "the first line: " + briefGiven(hired).lines().findFirst().orElse("")));
    }

    @Test
    @DisplayName("I2d, the controls: a spec-auditor hire with no audit, a hire of another seat given a valid audit, and a spec-auditor hire in a chat with no record are each given exactly main's brief")
    void aHireWithNoHeldOrderIsGivenMainsBriefAlone() throws Exception {
        Held held = sprintRecord();

        Hired1 noAudit = auditorHired(null, chat -> held.record());
        Hired1 otherSeat = hired("cataloguer", BRIEF, SIGN_OFF, "", auditOf("28k", "RAW_SPEC", null), chat -> held.record());
        Hired1 noRecord = auditorHired(auditOf("28k", "RAW_SPEC", null), chat -> null);

        assertAll(
            () -> assertEquals(1, noAudit.brainsStarted(), saidBy(noAudit)),
            () -> assertEquals(1, otherSeat.brainsStarted(), saidBy(otherSeat)),
            () -> assertEquals(1, noRecord.brainsStarted(), saidBy(noRecord)),
            () -> assertTrue(briefGiven(noAudit).startsWith(BRIEF), "no audit: " + briefGiven(noAudit)),
            () -> assertTrue(briefGiven(otherSeat).startsWith(BRIEF), "another seat: " + briefGiven(otherSeat)),
            () -> assertTrue(briefGiven(noRecord).startsWith(BRIEF), "no record: " + briefGiven(noRecord)),
            () -> assertFalse(briefGiven(noAudit).contains("Baseline: "), "no audit: " + briefGiven(noAudit)),
            () -> assertFalse(briefGiven(otherSeat).contains("Baseline: "), "another seat: " + briefGiven(otherSeat)),
            () -> assertFalse(briefGiven(noRecord).contains("Baseline: "), "no record: " + briefGiven(noRecord)));
    }

    /** The plan id the hire's answer names. */
    @SuppressWarnings("unchecked")
    private static String planOf(Hired1 hired) {
        assertTrue(hired.answer().isSuccess(), "the hire was refused: " + saidBy(hired));
        return String.valueOf(((Map<String, Object>) hired.answer().getData()).get("plan"));
    }

    @Test
    @DisplayName("I3a: audit RAW_SPEC whose brain edits the spec while it runs and answers SIGN-OFF leaves one Hired audit with the spec's sha as it was when the hire STARTED, the baseline's sha at the start and the hire's plan id")
    void theAuditCarriesTheShasOfTheStartOfTheHire() throws Exception {
        Held held = sprintRecord();
        String specAtTheStart = shaOf(held.sprint().documents().spec());
        String baselineAtTheStart = shaOf(held.sprint().documents().brainstorm());

        Hired1 hired = hired("spec-auditor", BRIEF, SIGN_OFF, "echo ' edited while the hire ran' >> '" + held.sprint().documents().spec() + "'",
            auditOf("28k", "RAW_SPEC", null), chat -> held.record());

        String planId = planOf(hired);
        List<org.jawata.mcp.learn.Audit> written = held.sprint().audits();
        assertEquals(1, written.size(), "audits written: " + written);
        org.jawata.mcp.learn.Audit audit = written.get(0);
        assertAll(
            () -> assertFalse(specAtTheStart.equals(shaOf(held.sprint().documents().spec())), "the brain did not edit the spec: the premise of the test"),
            () -> assertEquals(specAtTheStart, audit.auditedSha(), "the spec as it was when the hire started"),
            () -> assertEquals(baselineAtTheStart, audit.baselineSha()),
            () -> assertEquals(new org.jawata.mcp.learn.Audit.Hired(planId), audit.source()),
            () -> assertFalse(planId.isBlank() || "null".equals(planId), "the hire's answer names no plan"),
            () -> assertEquals(org.jawata.mcp.learn.Audit.Verdict.SIGN_OFF, audit.verdict()));
    }

    @Test
    @DisplayName("I3b: audit SPEC_PLAN of a signed spec leaves an audit whose baseline sha is the SIGNED version of the spec, also after the spec file was edited following the signature")
    void theBaselineOfThePlanAuditIsTheSignedSpec() throws Exception {
        Held held = sprintRecord();
        signTheSpec(held);
        String signedSha = shaOf(held.sprint().documents().spec());
        Files.writeString(Path.of(held.sprint().documents().spec()), "the spec of 28k, edited after the signature");

        Hired1 hired = auditorHired(auditOf("28k", "SPEC_PLAN", null), chat -> held.record());

        String planId = planOf(hired);
        List<org.jawata.mcp.learn.Audit> written = held.sprint().audits().stream().filter(audit -> audit.gate() == Gate.SPEC_PLAN).toList();
        assertEquals(1, written.size(), "audits written: " + held.sprint().audits());
        org.jawata.mcp.learn.Audit audit = written.get(0);
        assertAll(
            () -> assertFalse(signedSha.equals(shaOf(held.sprint().documents().spec())), "the spec file was edited after the signature: the premise of the test"),
            () -> assertEquals(signedSha, audit.baselineSha(), "the signed version, not the file now"),
            () -> assertEquals(shaOf(held.sprint().documents().plan()), audit.auditedSha()),
            () -> assertEquals(new org.jawata.mcp.learn.Audit.Hired(planId), audit.source()));
    }

    @Test
    @DisplayName("I3c: audit CHECKPOINT of a stage with a git repository leaves an audit whose audited sha is the stage's heads version at the start, also when a commit is made while the hire runs")
    void theCheckpointAuditCarriesTheHeadsOfTheStartOfTheHire() throws Exception {
        Held held = sprintRecord();
        signTheSpec(held);
        Path repository = repositoryWithOneCommit();
        assertTrue(held.sprint().addStage("S1", "", "first", "from the plan", "C1", false, "", List.of(repository.toString())), "the fixture cuts stage S1");
        String headAtTheStart = org.jawata.mcp.learn.StageHeads.versionOf(List.of(repository.toString()));
        String signedSha = shaOf(held.sprint().documents().spec());

        Hired1 hired = hired("spec-auditor", BRIEF, SIGN_OFF,
            "git -C '" + repository + "' -c user.name=t -c user.email=t@t -c commit.gpgsign=false commit --allow-empty -m 'made while the hire ran' >/dev/null",
            auditOf("28k", "CHECKPOINT", "C1"), chat -> held.record());

        planOf(hired);
        List<org.jawata.mcp.learn.Audit> written = held.sprint().audits().stream().filter(audit -> audit.gate() == Gate.CHECKPOINT).toList();
        assertEquals(1, written.size(), "audits written: " + held.sprint().audits());
        assertAll(
            () -> assertEquals(40, headAtTheStart.length(), "the fixture's head is a git object name"),
            () -> assertFalse(headAtTheStart.equals(org.jawata.mcp.learn.StageHeads.versionOf(List.of(repository.toString()))), "the brain made no commit: the premise of the test"),
            () -> assertEquals(headAtTheStart, written.get(0).auditedSha(), "the head as it was when the hire started"),
            () -> assertEquals(signedSha, written.get(0).baselineSha()));
    }

    @Test
    @DisplayName("I3d, the control: a spec-auditor hire with no audit argument leaves the sprint's audits empty")
    void aHireWithNoAuditWritesNothing() throws Exception {
        Held held = sprintRecord();

        Hired1 hired = auditorHired(null, chat -> held.record());

        assertAll(saidBy(hired),
            () -> assertTrue(hired.answer().isSuccess(), saidBy(hired)),
            () -> assertTrue(held.sprint().audits().isEmpty(), "audits written: " + held.sprint().audits()));
    }

    /**
     * Starts nothing but a harmless stand-in for the brain, which runs the shell lines it was given while it runs, then says the given text, and keeps
     * the command it was asked to start.
     */
    private final class StandsIn implements HostProcesses {

        private final List<HostCommand> started;
        private final String answer;
        private final String whileRunning;

        StandsIn(List<HostCommand> started, String answer, String whileRunning) {
            this.started = started;
            this.answer = answer;
            this.whileRunning = whileRunning;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            started.add(command);
            Path file = Files.createTempFile(dir, "brain-", ".sh");
            String event = JSON.writeValueAsString(Map.of("type", "assistant", "message",
                Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", answer)))));
            Files.writeString(file, "#!/bin/sh\n" + whileRunning + "\ncat <<'JAWATA_EVENT'\n" + event + "\nJAWATA_EVENT\n"
                + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
            return HostProcesses.system().start(HostCommand.of(file.toString()));
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return HostProcesses.system().run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return HostProcesses.system().executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return HostProcesses.system().wrapperNames(base);
        }
    }
}
