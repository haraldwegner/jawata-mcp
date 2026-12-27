package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.ChoiceAsked;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.Decided;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.ShowstopperRequest;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 C2c H4: his command {@code decide} answers an open showstopper. An ORDER choice becomes a waiting order of the kind DECISION for main,
 * an OVERRIDE choice is his override of the step; each is one {@code decide} entry in the history and leaves the showstopper decided.
 */
class ShowstopperDecideTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final String REQUIREMENT = "decide whether the spec goes on";
    private static final String NOT_BY_GIVE_ORDER = "an order of the kind DECISION is given by his decide of a showstopper, not by give_order";
    private static final String SUBJECT = "28p spec: Fix it: the pm orders the fix";

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Path file;
    private Path watch;
    private Sprint sprint;

    @BeforeEach
    void aRecordKeptInAFileWithAFixedClockAndAnOpenShowstopper() throws IOException {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
        file = folder.resolve("project-control.json");
        ledger.getPlanRecordFile().keepRecord(record, file);
        watch = Files.writeString(folder.resolve("watch.txt"), "the lines the rounds changed");
        sprint = sprintNamed("28p");
        raised(sprint, "RAW_SPEC", "", "", 2, REQUIREMENT);
    }

    private Sprint sprintNamed(String name) throws IOException {
        Path home = Files.createDirectories(folder.resolve(name));
        Sprint made = record.addSprint(name);
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of " + name);
            made.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        made.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        made.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        return made;
    }

    /** Refuses the gate {@code times} times and raises a showstopper on it, with an ORDER choice (index 0) and an OVERRIDE choice (index 1). */
    private void raised(Sprint on, String gate, String checkpoint, String phase, int times, String requirement) {
        String stored = "SPEC_PLAN".equals(gate) && !phase.isEmpty() ? "phase:" + phase : checkpoint;
        ShowstopperFixtures.refused(on, Audit.Gate.valueOf(gate), stored, times);
        List<ChoiceAsked> choices = List.of(new ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"), new ChoiceAsked("Go on", "override the step", "OVERRIDE"));
        Answer answer = record.raiseShowstopper(Channel.BRAIN,
            new ShowstopperRequest(on.name(), gate, checkpoint, phase, requirement, watch.toString(), false, choices));
        assertTrue(answer.applied(), answer.reason());
    }

    private static ObjectNode decision(String sprintName, String showstopper, int choice) {
        return JSON.createObjectNode().put("sprint", sprintName).put("showstopper", showstopper).put("choice", choice);
    }

    private JsonNode decide(int choice) {
        return record.command(Channel.HOST, "decide", decision("28p", "x1", choice));
    }

    /** Everything a refused decide must leave as it was: the file's bytes, the history, the orders, the overrides and the showstoppers. */
    private String held() throws IOException {
        return Files.readString(file) + "\nhistory=" + record.history() + "\norders=" + record.orders() + "\noverrides=" + sprint.overrides()
            + "\nshowstoppers=" + sprint.showstoppers();
    }

    /** The history entries written after the first {@code before}, without the engine's own steps_changed rows. */
    private List<CommandEntry> historyAfter(List<CommandEntry> before) {
        List<CommandEntry> all = record.history();
        List<CommandEntry> added = new ArrayList<>(all.subList(before.size(), all.size()));
        added.removeIf(entry -> entry.name().equals("steps_changed"));
        return added;
    }

    private static Order.Kind decisionKind() {
        return Order.Kind.named("DECISION").orElse(null);
    }

    private Order lastOrder() {
        return record.orders().get(record.orders().size() - 1);
    }

    private long showstopperRows() {
        long rows = 0;
        for (JsonNode row : ProjectSnapshot.of(record).path("waitingForYou")) {
            rows += "showstopper".equals(row.path("kind").asText()) ? 1 : 0;
        }
        return rows;
    }

    @Test
    @DisplayName("an ORDER choice answers ok and gives exactly one new waiting order of the kind DECISION by VIEW, its subject <sprint> <what>: <label>: <means>, no override; the showstopper is decided with the order's id")
    void anOrderChoiceGivesOneWaitingDecisionOrder() {
        List<Order> ordersBefore = record.orders();
        int overridesBefore = sprint.overrides().size();

        JsonNode answer = decide(0);

        List<Order> added = new ArrayList<>(record.orders());
        added.removeAll(ordersBefore);
        Order order = added.isEmpty() ? null : added.get(0);
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(1, added.size()),
            () -> assertNotNull(decisionKind(), "Order.Kind has no DECISION"),
            () -> assertEquals(decisionKind(), order.kind()),
            () -> assertEquals(Order.State.WAITING, order.state()),
            () -> assertEquals(ReleaseOrder.How.VIEW, order.how()),
            () -> assertEquals(SUBJECT, order.subject()),
            () -> assertEquals(NOW, order.given()),
            () -> assertEquals(overridesBefore, sprint.overrides().size()),
            () -> assertEquals(new Decided(0, NOW, order.id()), sprint.showstoppers().get(0).decided()));
    }

    @Test
    @DisplayName("the words of a DECISION order carry the subject and end as every work order's words do, with the order_done sentence naming its own id")
    void theWordsCarryTheChoiceAndOrderDone() {
        assertTrue(record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "PHASES").put("subject", "28p")).path("ok").asBoolean());
        Order phases = lastOrder();
        String phasesEnding = phases.words().substring(Order.Kind.PHASES.words("28p").length()).replace(phases.id(), "<id>");

        decide(0);

        Order order = lastOrder();
        String expected = "His decision on a showstopper: " + SUBJECT
            + ". Carry it out as he chose it, change nothing he did not choose, and say what you did when it is done.";
        assertAll(
            () -> assertEquals(decisionKind(), order.kind()),
            () -> assertEquals(expected, decisionKind().words(SUBJECT)),
            () -> assertTrue(order.words().startsWith(expected), order.words()),
            () -> assertTrue(order.words().contains(SUBJECT), order.words()),
            () -> assertEquals(phasesEnding, order.words().substring(expected.length()).replace(order.id(), "<id>")),
            () -> assertTrue(order.words().endsWith("(action order_done, order = " + order.id() + ")."), order.words()));
    }

    @Test
    @DisplayName("an OVERRIDE choice gives one new override for the showstopper's step with words equal to the choice's means and how VIEW, and no order; the showstopper is decided with an empty order id")
    void anOverrideChoiceGivesOneOverrideAndNoOrder() {
        List<Order> ordersBefore = record.orders();
        var step = sprint.showstoppers().get(0).step();

        JsonNode answer = decide(1);

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(ordersBefore, record.orders()),
            () -> assertEquals(1, sprint.overrides().size()),
            () -> assertEquals(step, sprint.overrides().get(0).step()),
            () -> assertEquals("override the step", sprint.overrides().get(0).words()),
            () -> assertEquals(ReleaseOrder.How.VIEW, sprint.overrides().get(0).how()),
            () -> assertEquals(new Decided(1, NOW, ""), sprint.showstoppers().get(0).decided()));
    }

    @Test
    @DisplayName("an ORDER decide leaves exactly one history entry, decide, with the arguments sprint, showstopper, choice and the new order's id, on the channel HOST")
    void anOrderDecideIsOneHistoryEntry() {
        List<CommandEntry> before = record.history();

        decide(0);

        List<CommandEntry> added = historyAfter(before);
        String orderId = lastOrder().id();
        assertAll(
            () -> assertEquals(List.of("decide"), added.stream().map(CommandEntry::name).toList()),
            () -> assertEquals("HOST", added.get(0).channel()),
            () -> assertEquals("28p", added.get(0).arguments().path("sprint").asText()),
            () -> assertEquals("x1", added.get(0).arguments().path("showstopper").asText()),
            () -> assertEquals(0, added.get(0).arguments().path("choice").asInt(-1)),
            () -> assertEquals(orderId, added.get(0).arguments().path("order").asText()));
    }

    @Test
    @DisplayName("an OVERRIDE decide leaves in the history the override entry that the override writes and then exactly one decide entry, whose order is the empty text; nothing else")
    void anOverrideDecideIsOneDecideEntryAfterTheOverrideEntry() {
        List<CommandEntry> before = record.history();

        decide(1);

        List<CommandEntry> added = historyAfter(before);
        CommandEntry decided = added.get(added.size() - 1);
        assertAll(
            () -> assertEquals(List.of("override", "decide"), added.stream().map(CommandEntry::name).toList()),
            () -> assertEquals("HOST", decided.channel()),
            () -> assertEquals("28p", decided.arguments().path("sprint").asText()),
            () -> assertEquals("x1", decided.arguments().path("showstopper").asText()),
            () -> assertEquals(1, decided.arguments().path("choice").asInt(-1)),
            () -> assertTrue(decided.arguments().has("order") && decided.arguments().path("order").asText("none").isEmpty(), decided.arguments().toString()));
    }

    @Test
    @DisplayName("a second decide on the same showstopper is refused with 'showstopper x1 is not open' and writes nothing")
    void aSecondDecideIsRefused() throws IOException {
        assertTrue(decide(0).path("ok").asBoolean());
        String before = held();

        JsonNode again = decide(1);

        assertAll(
            () -> assertFalse(again.path("ok").asBoolean(), again.toString()),
            () -> assertEquals("showstopper x1 is not open", again.path("refused").asText()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("an agent's decide (channel BRAIN) is refused with the host-only sentence and writes nothing")
    void anAgentsDecideIsRefused() throws IOException {
        String before = held();

        JsonNode answer = record.command(Channel.BRAIN, "decide", decision("28p", "x1", 0));

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals("decide is his command, given on his channel; the BRAIN channel changes nothing", answer.path("refused").asText()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("called directly, decide of an agent's channel is refused with the host-only sentence of the member itself and writes nothing")
    void anAgentsDirectDecideIsRefused() throws IOException {
        String before = held();

        Answer answer = record.decide(Channel.BRAIN, "28p", "x1", 0);

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals("decide is his command, given on his channel; the BRAIN channel changes nothing", answer.reason()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("an unknown sprint, an unknown showstopper and a choice out of range (negative, too large) are each refused with their sentence and write nothing")
    void theRefusalsEachWriteNothing() throws IOException {
        String before = held();

        JsonNode noSprint = record.command(Channel.HOST, "decide", decision("28zz", "x1", 0));
        JsonNode noShowstopper = record.command(Channel.HOST, "decide", decision("28p", "x9", 0));
        JsonNode negative = decide(-1);
        JsonNode tooLarge = decide(2);

        assertAll(
            () -> assertEquals("no sprint 28zz", noSprint.path("refused").asText()),
            () -> assertEquals("no showstopper x9 in sprint 28p", noShowstopper.path("refused").asText()),
            () -> assertEquals("no choice -1: the showstopper has 2 choices (0 to 1)", negative.path("refused").asText()),
            () -> assertEquals("no choice 2: the showstopper has 2 choices (0 to 1)", tooLarge.path("refused").asText()),
            () -> assertFalse(noSprint.path("ok").asBoolean() || noShowstopper.path("ok").asBoolean() || negative.path("ok").asBoolean() || tooLarge.path("ok").asBoolean()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("a lapsed showstopper, whose lock a signing audit opened, is refused as not open and writes nothing")
    void aLapsedShowstopperIsRefused() throws IOException {
        AuditFixtures.signOffRawSpec(sprint);
        assertEquals(List.of(), sprint.openShowstoppers());
        String before = held();

        JsonNode answer = decide(0);

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals("showstopper x1 is not open", answer.path("refused").asText()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("a record that cannot be written refuses decide with the file's sentence and the file is as the newer jawata wrote it")
    void anUnwritableRecordIsRefused() throws IOException {
        Path newerFile = folder.resolve("newer").resolve("project-control.json");
        Files.createDirectories(newerFile.getParent());
        String newer = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true,\"stages\":[]}]}";
        Files.writeString(newerFile, newer);
        ProjectRecord unwritable = ProjectRecord.keptInFile(newerFile, null);

        JsonNode answer = unwritable.command(Channel.HOST, "decide", decision("28z", "x1", 0));

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(answer.path("refused").asText().contains("newer jawata"), answer.toString()),
            () -> assertEquals(newer, Files.readString(newerFile)));
    }

    @Test
    @DisplayName("a decided showstopper leaves waitingForYou, openShowstoppers and the sprint's waits; the snapshot's orders show the DECISION order with its words")
    void aDecidedShowstopperIsNoLongerWaitedFor() {
        assertEquals(1L, showstopperRows());
        assertEquals(1, sprint.openShowstoppers().size());

        decide(0);

        Order order = lastOrder();
        JsonNode shown = null;
        for (JsonNode row : ProjectSnapshot.of(record).path("orders")) {
            if (row.path("id").asText().equals(order.id())) {
                shown = row;
            }
        }
        JsonNode row = shown;
        assertAll(
            () -> assertEquals(0L, showstopperRows()),
            () -> assertEquals(List.of(), sprint.openShowstoppers()),
            () -> assertTrue(sprint.waits().stream().noneMatch(wait -> wait.kind() == ProjectRecord.Wait.Kind.SHOWSTOPPER), sprint.waits().toString()),
            () -> assertNotNull(row, "the snapshot's orders do not show " + order.id()),
            () -> assertEquals("DECISION", row.path("kind").asText()),
            () -> assertEquals(order.words(), row.path("words").asText()));
    }

    @Test
    @DisplayName("the order subject of a checkpoint showstopper names the stage that carries the checkpoint, as the wait sentence does")
    void aCheckpointSubjectNamesTheStage() {
        sprint.mark(Channel.HOST, "S1");
        raised(sprint, "CHECKPOINT", "C1", "", 1, "decide the checkpoint");

        JsonNode answer = record.command(Channel.HOST, "decide", decision("28p", "x2", 0));

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals("28p S1: Fix it: the pm orders the fix", lastOrder().subject()));
    }

    @Test
    @DisplayName("give_order with the kind DECISION is refused with the sentence that says decide gives it, and writes nothing")
    void giveOrderRefusesTheDecisionKind() throws IOException {
        String before = held();

        JsonNode answer = record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "DECISION").put("subject", "x"));

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(NOT_BY_GIVE_ORDER, answer.path("refused").asText()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("HIS_COMMANDS holds decide, last, and the project tool refuses decide from an agent naming it as his command, changing nothing")
    void decideIsHisCommandAndTheToolRefusesIt() throws IOException {
        String before = held();

        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(JSON.readTree(
            "{\"action\":\"decide\",\"sprint\":\"28p\",\"showstopper\":\"x1\",\"choice\":0}"));

        assertAll(
            () -> assertTrue(ProjectRecord.HIS_COMMANDS.contains("decide"), ProjectRecord.HIS_COMMANDS.toString()),
            () -> assertEquals("decide", ProjectRecord.HIS_COMMANDS.get(ProjectRecord.HIS_COMMANDS.indexOf("finding_seen_live") - 1)),
            () -> assertFalse(answer.isSuccess()),
            () -> assertTrue(answer.getError().getMessage().contains("decide") && answer.getError().getMessage().contains("his command"), answer.getError().getMessage()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("after an ORDER decide a record restored from the same file holds the DECISION order and the decided showstopper")
    void anOrderDecideSurvivesTheFile() {
        decide(0);
        Order order = lastOrder();

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        Sprint back = restored.sprint("28p").get();
        assertAll(
            () -> assertEquals(order, restored.orders().get(restored.orders().size() - 1)),
            () -> assertEquals(decisionKind(), restored.orders().get(restored.orders().size() - 1).kind()),
            () -> assertEquals(new Decided(0, NOW, order.id()), back.showstoppers().get(0).decided()),
            () -> assertEquals(List.of(), back.openShowstoppers()));
    }

    @Test
    @DisplayName("after an OVERRIDE decide a record restored from the same file holds the override and the decided showstopper")
    void anOverrideDecideSurvivesTheFile() {
        decide(1);

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        Sprint back = restored.sprint("28p").get();
        assertAll(
            () -> assertEquals(1, back.overrides().size()),
            () -> assertEquals("override the step", back.overrides().get(0).words()),
            () -> assertEquals(new Decided(1, NOW, ""), back.showstoppers().get(0).decided()),
            () -> assertEquals(List.of(), back.openShowstoppers()));
    }
}
