package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.Choice;
import org.jawata.mcp.learn.ProjectRecord.ChoiceAsked;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Showstopper;
import org.jawata.mcp.learn.ProjectRecord.ShowstopperRequest;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 C2c H2: a showstopper is a fact the record keeps and an agent raises on a step whose audits went round: refused in its own sentence and
 * with nothing written, or held on the sprint with the rounds counted from the audits, the engine's Analyse choice first when no error was found,
 * and one history entry.
 */
class ShowstopperTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final Audit.Source HIRED = new Audit.Hired("hire-1");
    private static final String NEWER = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true,\"stages\":[]}]}";

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Path watch;

    private Path controlFile() {
        return folder.resolve("project-control.json");
    }

    @BeforeEach
    void aRecordKeptInAFileWithAFixedClock() throws IOException {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, controlFile());
        watch = Files.writeString(folder.resolve("watch.txt"), "the lines the rounds changed");
    }

    /** Sprint {@code name} with a brainstorm, a spec and a plan document, and stages S1 and S2 of checkpoint C1 and C2 and S3 of none. */
    private Sprint sprintNamed(String name) throws IOException {
        Path home = Files.createDirectories(folder.resolve(name));
        Sprint sprint = record.addSprint(name);
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of " + name);
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        sprint.addStage("S3", "S2", "third", "from the plan", "", false, "");
        return sprint;
    }

    private static void refuse(Sprint sprint, AuditStep step, int times) {
        for (int round = 0; round < times; round++) {
            AuditFixtures.record(sprint, step.gate(), step.checkpoint(), Verdict.REFUSE, "", HIRED);
        }
    }

    private static List<ChoiceAsked> twoChoices() {
        return List.of(new ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"), new ChoiceAsked("Go on", "override the step", "OVERRIDE"));
    }

    private ShowstopperRequest asks(String sprint, String gate, String checkpoint, String phase, String requirement, String watched, boolean noErrorFound,
        List<ChoiceAsked> choices) {
        return new ShowstopperRequest(sprint, gate, checkpoint, phase, requirement, watched, noErrorFound, choices);
    }

    /** The usual request: the spec of that sprint, a requirement, the watch file and two choices. */
    private ShowstopperRequest onTheSpec(String sprint) {
        return asks(sprint, "RAW_SPEC", "", "", "decide whether the spec goes on", watch.toString(), false, twoChoices());
    }

    private Answer raise(ShowstopperRequest asked) {
        return record.raiseShowstopper(Channel.BRAIN, asked);
    }

    private byte[] fileBytes() throws IOException {
        return Files.exists(controlFile()) ? Files.readAllBytes(controlFile()) : null;
    }

    private int showstoppersHeld() {
        return record.sprints().stream().mapToInt(sprint -> sprint.showstoppers().size()).sum();
    }

    /** What a refused call must leave as it was: the file's bytes, the history and the showstoppers held. */
    private record Held(byte[] file, int history, int showstoppers) {
    }

    private Held held() throws IOException {
        return new Held(fileBytes(), record.history().size(), showstoppersHeld());
    }

    private void assertRefused(Answer answer, String sentence, Held before) throws IOException {
        Held after = held();
        assertAll(
            () -> assertFalse(answer.applied(), "the showstopper was raised"),
            () -> assertEquals(sentence, answer.reason()),
            () -> assertArrayEquals(before.file(), after.file(), "the file changed"),
            () -> assertEquals(before.history(), after.history(), "the history changed"),
            () -> assertEquals(before.showstoppers(), after.showstoppers(), "a showstopper is held"));
    }

    private List<CommandEntry> showstopperEntries() {
        return record.history().stream().filter(entry -> entry.name().equals("showstopper")).toList();
    }

    @Test
    @DisplayName("(1) a showstopper raised on a spec whose raw to spec audit refused twice is x1 on the sprint with its step, requirement, watch, choices and the clock's raisedAt, open, and 2 rounds")
    void aShowstopperIsHeldOnTheSprint() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 2);

        Answer answer = raise(onTheSpec("28p"));

        List<Showstopper> held = sprint.showstoppers();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(1, held.size()),
            () -> assertEquals("x1", held.get(0).id()),
            () -> assertEquals(AuditStep.spec(), held.get(0).step()),
            () -> assertEquals("decide whether the spec goes on", held.get(0).requirement()),
            () -> assertEquals(watch.toString(), held.get(0).watch()),
            () -> assertFalse(held.get(0).noErrorFound()),
            () -> assertEquals(List.of(new Choice("Fix it", "the pm orders the fix", Choice.Kind.ORDER),
                new Choice("Go on", "override the step", Choice.Kind.OVERRIDE)), held.get(0).choices()),
            () -> assertEquals(NOW, held.get(0).raisedAt()),
            () -> assertEquals("agent", held.get(0).raisedBy()),
            () -> assertNull(held.get(0).decided(), "an open showstopper is not decided"),
            () -> assertEquals(2, sprint.roundsOf(held.get(0))));
    }

    @Test
    @DisplayName("(2) the rounds are the audits of the step counted at every read: 3 audits give 3, one more audit gives 4, one audit gives 1, and the request has no rounds to give")
    void theRoundsAreCountedNotGiven() throws IOException {
        Sprint three = sprintNamed("28p");
        refuse(three, AuditStep.spec(), 3);
        Sprint one = sprintNamed("28q");
        refuse(one, AuditStep.spec(), 1);

        Answer raisedOnThree = raise(onTheSpec("28p"));
        Answer raisedOnOne = raise(onTheSpec("28q"));
        int afterThree = three.roundsOf(three.showstoppers().get(0));
        refuse(three, AuditStep.spec(), 1);
        int afterAnotherAudit = three.roundsOf(three.showstoppers().get(0));

        List<String> components = Arrays.stream(ShowstopperRequest.class.getRecordComponents()).map(component -> component.getName()).toList();
        assertAll(
            () -> assertTrue(raisedOnThree.applied() && raisedOnOne.applied(), raisedOnThree.reason() + " " + raisedOnOne.reason()),
            () -> assertEquals(3, afterThree),
            () -> assertEquals(4, afterAnotherAudit, "the rounds are counted at every read"),
            () -> assertEquals(1, one.roundsOf(one.showstoppers().get(0))),
            () -> assertFalse(components.stream().anyMatch(name -> name.toLowerCase().contains("round")), "the request carries rounds: " + components));
    }

    @Test
    @DisplayName("(3a) an unknown sprint is refused: no sprint <name>; nothing is written")
    void noSprint() throws IOException {
        sprintNamed("28p");
        Held before = held();

        assertRefused(raise(onTheSpec("nope")), "no sprint nope", before);
    }

    @Test
    @DisplayName("(3b) a gate that is none of RAW_SPEC, SPEC_PLAN, CHECKPOINT is refused with the three named; nothing is written")
    void noSuchGate() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        Held before = held();

        assertRefused(raise(asks("28p", "FINAL", "", "", "decide", watch.toString(), false, twoChoices())),
            "no such gate FINAL; one of RAW_SPEC, SPEC_PLAN, CHECKPOINT", before);
    }

    @Test
    @DisplayName("(3c) a checkpoint no stage of the sprint carries is refused: sprint <name> has no checkpoint <checkpoint>; nothing is written")
    void noSuchCheckpoint() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.checkpoint("C9"), 1);
        Held before = held();

        assertRefused(raise(asks("28p", "CHECKPOINT", "C9", "", "decide", watch.toString(), false, twoChoices())),
            "sprint 28p has no checkpoint C9", before);
    }

    @Test
    @DisplayName("(3d) a phase the sprint does not hold is refused: sprint <name> has no phase <phase>; nothing is written")
    void noSuchPhase() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.plan(), 1);
        Held before = held();

        assertRefused(raise(asks("28p", "SPEC_PLAN", "", "9z", "decide", watch.toString(), false, twoChoices())),
            "sprint 28p has no phase 9z", before);
    }

    @Test
    @DisplayName("(3e) a step with no audit run is refused: a showstopper follows the audits of its step; none was run; nothing is written")
    void noAuditRun() throws IOException {
        sprintNamed("28p");
        Held before = held();

        assertRefused(raise(onTheSpec("28p")), "a showstopper follows the audits of its step; none was run", before);
    }

    @Test
    @DisplayName("(3f) a step whose lock is open (an audit signed off the version now) is refused: nothing stops this step; nothing is written")
    void lockOpen() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        AuditFixtures.signOffRawSpec(sprint);
        Held before = held();

        assertRefused(raise(onTheSpec("28p")), "nothing stops this step", before);
    }

    @Test
    @DisplayName("(3g) a blank requirement is refused: a showstopper needs its requirement: say what must be decided; nothing is written")
    void blankRequirement() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        Held before = held();

        assertRefused(raise(asks("28p", "RAW_SPEC", "", "", "  ", watch.toString(), false, twoChoices())),
            "a showstopper needs its requirement: say what must be decided", before);
    }

    @Test
    @DisplayName("(3h) a watch that is blank, is no file, or is a folder is refused: the watch <path> is not a readable file; nothing is written")
    void unreadableWatch() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        Held before = held();
        String missing = folder.resolve("no-such-file.txt").toString();

        Answer blank = raise(asks("28p", "RAW_SPEC", "", "", "decide", "", false, twoChoices()));
        assertRefused(blank, "the watch  is not a readable file", before);
        assertRefused(raise(asks("28p", "RAW_SPEC", "", "", "decide", missing, false, twoChoices())), "the watch " + missing + " is not a readable file", before);
        assertRefused(raise(asks("28p", "RAW_SPEC", "", "", "decide", folder.toString(), false, twoChoices())),
            "the watch " + folder + " is not a readable file", before);
    }

    @Test
    @DisplayName("(3i) one choice only is refused, counted after Analyse is added: a showstopper needs two choices at least; with noErrorFound the one choice and Analyse are two; nothing is written")
    void oneChoiceOnly() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        Held before = held();
        List<ChoiceAsked> one = List.of(new ChoiceAsked("Go on", "override the step", "OVERRIDE"));

        Answer refused = raise(asks("28p", "RAW_SPEC", "", "", "decide", watch.toString(), false, one));
        assertRefused(refused, "a showstopper needs two choices at least", before);
        Answer accepted = raise(asks("28p", "RAW_SPEC", "", "", "decide", watch.toString(), true, one));

        assertAll(
            () -> assertTrue(accepted.applied(), accepted.reason()),
            () -> assertEquals(2, sprint.showstoppers().get(0).choices().size()));
    }

    @Test
    @DisplayName("(3j) a showstopper already open on the step is refused: a showstopper is already open on this step; nothing more is written")
    void openAlready() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        assertTrue(raise(onTheSpec("28p")).applied());
        Held before = held();

        assertRefused(raise(onTheSpec("28p")), "a showstopper is already open on this step", before);
        assertEquals(1, sprint.showstoppers().size());
    }

    @Test
    @DisplayName("(3k) a record that cannot be written is refused first of all, before the sprint is looked for, with the file's own sentence; nothing is written")
    void recordThatCannotBeWritten() throws IOException {
        Path newer = folder.resolve("newer").resolve("project-control.json");
        Files.createDirectories(newer.getParent());
        Files.writeString(newer, NEWER);
        ProjectRecord unwritable = ProjectRecord.keptInFile(newer, null);

        Answer answer = unwritable.raiseShowstopper(Channel.BRAIN, onTheSpec("nope"));

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(unwritable.cannotBeWritten().orElseThrow(), answer.reason()),
            () -> assertTrue(answer.reason().contains("newer jawata"), answer.reason()),
            () -> assertEquals(NEWER, Files.readString(newer), "the file is as the newer jawata wrote it"),
            () -> assertTrue(unwritable.history().isEmpty(), "a history entry was written"));
    }

    @Test
    @DisplayName("(4a) with noErrorFound the Analyse choice, kind ORDER with the means ANALYSE_MEANS, is first, followed by the caller's choices")
    void analyseIsFirst() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 2);

        Answer answer = raise(asks("28p", "RAW_SPEC", "", "", "decide", watch.toString(), true, twoChoices()));

        List<Choice> choices = sprint.showstoppers().get(0).choices();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertTrue(sprint.showstoppers().get(0).noErrorFound()),
            () -> assertEquals(3, choices.size()),
            () -> assertEquals(new Choice("Analyse", Showstopper.ANALYSE_MEANS, Choice.Kind.ORDER), choices.get(0)),
            () -> assertEquals("Fix it", choices.get(1).label()),
            () -> assertEquals("Go on", choices.get(2).label()),
            () -> assertTrue(Showstopper.ANALYSE_MEANS.contains("starting from the history of the lines the rounds changed"), Showstopper.ANALYSE_MEANS));
    }

    @Test
    @DisplayName("(4b) without noErrorFound there is no Analyse choice")
    void noAnalyseWithoutNoErrorFound() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 2);

        raise(onTheSpec("28p"));

        List<Choice> choices = sprint.showstoppers().get(0).choices();
        assertAll(
            () -> assertEquals(2, choices.size()),
            () -> assertTrue(choices.stream().noneMatch(choice -> choice.label().equals("Analyse"))));
    }

    @Test
    @DisplayName("(4c) a choice kind other than ORDER or OVERRIDE, a retry among them, is refused: a choice is ORDER or OVERRIDE, not <text>; nothing is written")
    void aKindThatIsNoKind() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        Held before = held();
        List<ChoiceAsked> withARetry = List.of(new ChoiceAsked("Go on", "override the step", "OVERRIDE"), new ChoiceAsked("Again", "audit again", "RETRY"));

        assertRefused(raise(asks("28p", "RAW_SPEC", "", "", "decide", watch.toString(), false, withARetry)), "a choice is ORDER or OVERRIDE, not RETRY", before);
    }

    @Test
    @DisplayName("(5) a raise writes exactly one history entry showstopper with the arguments sprint, id, gate, checkpoint and the derived rounds, on the channel that raised it")
    void oneHistoryEntryPerRaise() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 2);
        refuse(sprint, AuditStep.checkpoint("C1"), 1);

        raise(onTheSpec("28p"));
        List<CommandEntry> afterOne = showstopperEntries();
        raise(asks("28p", "CHECKPOINT", "C1", "", "decide", watch.toString(), false, twoChoices()));
        List<CommandEntry> afterTwo = showstopperEntries();

        CommandEntry first = afterOne.get(0);
        CommandEntry second = afterTwo.get(1);
        assertAll(
            () -> assertEquals(1, afterOne.size()),
            () -> assertEquals(2, afterTwo.size()),
            () -> assertEquals("28p", first.arguments().path("sprint").asText()),
            () -> assertEquals("x1", first.arguments().path("id").asText()),
            () -> assertEquals("RAW_SPEC", first.arguments().path("gate").asText()),
            () -> assertEquals("", first.arguments().path("checkpoint").asText("none")),
            () -> assertEquals(2, first.arguments().path("rounds").asInt(-1)),
            () -> assertEquals(5, first.arguments().size(), first.arguments().toString()),
            () -> assertEquals(Channel.BRAIN.name(), first.channel()),
            () -> assertEquals("x2", second.arguments().path("id").asText()),
            () -> assertEquals("CHECKPOINT", second.arguments().path("gate").asText()),
            () -> assertEquals("C1", second.arguments().path("checkpoint").asText()),
            () -> assertEquals(1, second.arguments().path("rounds").asInt(-1)));
    }

    @Test
    @DisplayName("(6a) a CHECKPOINT showstopper is of the step of that checkpoint: AuditStep.checkpoint(C1), with the audits of C1 counted")
    void aCheckpointShowstopper() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.checkpoint("C1"), 2);
        refuse(sprint, AuditStep.checkpoint("C2"), 1);

        Answer answer = raise(asks("28p", "CHECKPOINT", "C1", "", "decide", watch.toString(), false, twoChoices()));

        Showstopper held = sprint.showstoppers().get(0);
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(AuditStep.checkpoint("C1"), held.step()),
            () -> assertEquals(2, sprint.roundsOf(held)));
    }

    @Test
    @DisplayName("(6b) a SPEC_PLAN showstopper is of the sprint's plan, or with a phase of the plan of that phase: AuditStep.plan() and AuditStep.plan(2e), each with its own audits counted")
    void aPlanShowstopperAndAPhasePlanShowstopper() throws IOException {
        Sprint sprint = sprintNamed("28p");
        Path phasePlan = Files.writeString(folder.resolve("28p").resolve("plan-2e.md"), "the plan of 2e");
        assertTrue(sprint.addPhase("2e", phasePlan.toString()));
        refuse(sprint, AuditStep.plan(), 1);
        refuse(sprint, AuditStep.plan("2e"), 3);

        Answer ofThePlan = raise(asks("28p", "SPEC_PLAN", "", "", "decide the plan", watch.toString(), false, twoChoices()));
        Answer ofThePhase = raise(asks("28p", "SPEC_PLAN", "", "2e", "decide the phase", watch.toString(), false, twoChoices()));

        List<Showstopper> held = sprint.showstoppers();
        assertAll(
            () -> assertTrue(ofThePlan.applied(), ofThePlan.reason()),
            () -> assertTrue(ofThePhase.applied(), ofThePhase.reason()),
            () -> assertEquals(AuditStep.plan(), held.get(0).step()),
            () -> assertEquals(1, sprint.roundsOf(held.get(0))),
            () -> assertEquals(AuditStep.plan("2e"), held.get(1).step()),
            () -> assertEquals(3, sprint.roundsOf(held.get(1))),
            () -> assertEquals("x2", held.get(1).id()));
    }

    @Test
    @DisplayName("(7) the list the sprint gives is a copy that cannot be added to, and a copy taken before a raise does not grow with it")
    void theListIsACopy() throws IOException {
        Sprint sprint = sprintNamed("28p");
        refuse(sprint, AuditStep.spec(), 1);
        List<Showstopper> before = sprint.showstoppers();
        Showstopper stranger = new Showstopper("x9", AuditStep.spec(), "r", "w", false, List.of(), NOW, "agent", null);

        raise(onTheSpec("28p"));

        assertAll(
            () -> assertThrows(UnsupportedOperationException.class, () -> sprint.showstoppers().add(stranger)),
            () -> assertTrue(before.isEmpty(), "a copy taken before the raise grew"),
            () -> assertEquals(1, sprint.showstoppers().size()));
    }
}
