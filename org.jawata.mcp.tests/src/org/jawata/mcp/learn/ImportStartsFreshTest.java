package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 (his order of 2026-12-29, the Import is used once, so nothing is merged): when his Import order is handed on, the record is emptied and
 * its file written empty in the same call: the sprints, the plans attached to stages, the command history, the stages told as closed, every plan
 * of the ledger and every order but the Import order that is in work.
 */
class ImportStartsFreshTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String A_GIT_CONFLICT = "<<<<<<< HEAD\n{\"sprints\":[]}\n=======\n{\"sprints\":[{\"name\":\"28z\"}]}\n>>>>>>> other\n";

    @TempDir
    Path folder;

    private Path file;
    private ProjectRecord record;
    private PlanId attached;
    private PlanId closed;
    private List<CommandEntry> historyBefore;

    @BeforeEach
    void anOldRecordKeptInAFile() {
        file = folder.resolve("project-control.json");
        record = ProjectRecord.keptInFile(file, null);
    }

    /** The old record: a sprint "old" with a stage, a plan attached to that stage, a closed plan, an earlier order done, and the history those left. */
    private void theOldRecord() {
        assertTrue(record.addSprint("old").addStage("1.1", "", "the old stage", "from the plan", "", false, ""), "CONTROL: the stage was added");
        attached = record.ledger().openSprint("old plan", "1.1", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
        assertTrue(record.attach(attached, "old", "1.1"), "CONTROL: the plan hangs under the stage");
        closed = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        assertTrue(record.ledger().close(closed), "CONTROL: the plan is closed");
        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "CONTROL: the earlier order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the earlier order was handed on");
        assertTrue(record.orderDone(record.orders().get(0).id()).applied(), "CONTROL: the earlier order is done");
        historyBefore = new ArrayList<>(record.history());
        assertFalse(historyBefore.isEmpty(), "CONTROL: the old record has history");
    }

    private void anImportOrderIsHandedOn() {
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the Import order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the Import order was handed on");
    }

    private boolean ledgerHolds(PlanId plan) {
        return record.ledger().view().stream().anyMatch(view -> view.id().equals(plan));
    }

    private ToolResponse found(String name) throws IOException {
        Path spec = folder.resolve("spec.md");
        Files.writeString(spec, "the spec");
        Path signed = folder.resolve("spec-signoff.md");
        Files.writeString(signed, "signed");
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", name);
        call.putObject("documents").put("spec", spec.toString());
        call.withArray("stages").addObject().put("id", "1.1").put("title", "First").put("origin", "from the plan").put("releaseAdvice", "no");
        call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", signed.toString()).put("date", "2026-12-20").put("words", "signed");
        return new ProjectTool(() -> null, null, record).execute(call);
    }

    @Test
    @DisplayName("(a) an Import order handed on leaves only the Import order in work: no sprint, no attachment, no history entry from before and no plan, and the file the record is kept in holds the same")
    void theOldRecordIsGone() {
        theOldRecord();

        anImportOrderIsHandedOn();

        ProjectRecord reread = ProjectRecord.keptInFile(file, null);
        assertAll(
            () -> assertEquals(List.of(), record.sprints(), "a sprint of the old record is still held"),
            () -> assertEquals(List.of(), record.plansUnder("old", "1.1"), "the plan still hangs under the old stage"),
            () -> assertFalse(ledgerHolds(closed), "the closed plan is still in the ledger"),
            () -> assertFalse(ledgerHolds(attached), "the plan of the old stage is still in the ledger"),
            () -> assertTrue(record.history().stream().noneMatch(now -> historyBefore.stream().anyMatch(old -> old == now)), "a history entry of before is still held"),
            () -> assertEquals(List.of(), reread.sprints(), "the file still holds a sprint of the old record"),
            () -> assertEquals(1, reread.orders().size(), "the file holds more than the Import order: " + reread.orders()));
    }

    @Test
    @DisplayName("(b) after the reset a sprint the Import found, with importedByOrder, is the only sprint the record holds")
    void theSprintOfTheImportIsTheOnlyOne() throws IOException {
        theOldRecord();
        anImportOrderIsHandedOn();

        ToolResponse answer = found("28p");

        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(List.of("28p"), record.sprints().stream().map(ProjectRecord.Sprint::name).toList()));
    }

    @Test
    @DisplayName("(c) the Import order stays in work and every other order is gone")
    void onlyTheImportOrderStays() {
        theOldRecord();

        anImportOrderIsHandedOn();

        List<Order> orders = record.orders();
        assertAll(
            () -> assertEquals(1, orders.size(), orders.toString()),
            () -> assertEquals(Order.Kind.IMPORT, orders.get(0).kind()),
            () -> assertTrue(orders.get(0).inWork(), "the Import order is in work"));
    }

    @Test
    @DisplayName("(d) every plan of the ledger, closed or open, is gone after the reset")
    void everyPlanIsGone() {
        theOldRecord();
        PlanId open = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));

        anImportOrderIsHandedOn();

        assertAll(
            () -> assertFalse(ledgerHolds(open), "a plan with an open step was kept"),
            () -> assertFalse(ledgerHolds(closed), "a closed plan was kept"),
            () -> assertFalse(ledgerHolds(attached), "the attached plan of the old stage was kept"),
            () -> assertEquals(0, record.ledger().planCount(), "the ledger still holds plans"));
    }

    @Test
    @DisplayName("(h) an order given after the reset gets an id of its own, not the id of the Import order that stayed")
    void aLaterOrderDoesNotTakeTheIdOfTheImportOrder() {
        theOldRecord();
        anImportOrderIsHandedOn();
        String importId = record.orders().get(0).id();

        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "CONTROL: the later order was given");

        List<Order> orders = record.orders();
        assertAll(
            () -> assertEquals(2, orders.size(), orders.toString()),
            () -> assertEquals(importId, orders.get(0).id()),
            () -> assertFalse(importId.equals(orders.get(1).id()), "the later order took the id of the Import order: " + importId));
    }

    @Test
    @DisplayName("(e) an order of another kind than IMPORT handed on resets nothing")
    void anotherKindResetsNothing() {
        assertTrue(record.addSprint("old").addStage("1.1", "", "the old stage", "from the plan", "", false, ""), "CONTROL: the stage was added");
        PlanId plan = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        record.ledger().close(plan);
        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "CONTROL: the order was given");
        List<CommandEntry> given = new ArrayList<>(record.history());

        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the order was handed on");

        assertAll(
            () -> assertEquals(List.of("old"), record.sprints().stream().map(ProjectRecord.Sprint::name).toList()),
            () -> assertTrue(ledgerHolds(plan), "the closed plan was dropped by an order that is no Import"),
            () -> assertTrue(record.history().containsAll(given), "the history lost an entry"));
    }

    @Test
    @DisplayName("(f) a record a newer jawata wrote is not reset by the hand-on: its sprint and plans stay and no order is handed on")
    void anUnwritableRecordIsNotReset() throws IOException {
        theOldRecord();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the Import order was given");
        Files.writeString(file, A_GIT_CONFLICT);
        assertTrue(record.cannotBeWritten().isPresent(), "CONTROL: the record cannot be written");

        boolean handedOn = record.handOnTheNextOrder().isPresent();

        assertAll(
            () -> assertFalse(handedOn, "an order was handed on by a record that cannot be written"),
            () -> assertEquals(List.of("old"), record.sprints().stream().map(ProjectRecord.Sprint::name).toList()),
            () -> assertTrue(ledgerHolds(closed), "the closed plan was dropped from a record that cannot be written"),
            () -> assertEquals(List.of(attached), record.plansUnder("old", "1.1")));
    }

    @Test
    @DisplayName("(g) the reset runs once per Import order: a second hand-on for the same order in work changes nothing")
    void theResetRunsOnce() {
        theOldRecord();
        anImportOrderIsHandedOn();
        assertTrue(record.addSprint("after").addStage("1.1", "", "the new stage", "from the plan", "", false, ""), "CONTROL: a sprint after the reset");
        PlanId after = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));

        boolean second = record.handOnTheNextOrder().isPresent();

        assertAll(
            () -> assertFalse(second, "the order in work was handed on again"),
            () -> assertEquals(List.of("after"), record.sprints().stream().map(ProjectRecord.Sprint::name).toList()),
            () -> assertTrue(ledgerHolds(after), "a plan entered after the reset was dropped by a second reset"));
    }
}
