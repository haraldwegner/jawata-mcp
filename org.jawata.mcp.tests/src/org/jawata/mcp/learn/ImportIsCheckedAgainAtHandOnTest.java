package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 round 3, Fix 4 (A2 of the architect re-check): his Import starts the record fresh, so it is checked again when it is handed on and not
 * only when it is given. While a live hire's plan or an order in work stands then, the Import keeps waiting with nothing copied and nothing wiped;
 * a leftover plan, the Import itself and an order that waits behind it do not stop it.
 */
class ImportIsCheckedAgainAtHandOnTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");
    private static final String BACKUP_PREFIX = "project-control.json.before-import-";

    /** A clock that stands still. */
    private static final class FixedClock extends Clock {
        @java.lang.Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @java.lang.Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @java.lang.Override
        public Instant instant() {
            return AT;
        }
    }

    @TempDir
    Path folder;

    private ProjectRecord record;

    @BeforeEach
    void aRecordKeptInAFile() {
        record = ProjectRecord.keptInFile(folder.resolve("project-control.json"), null, new FixedClock());
        record.ownersLiveBy(owner -> owner.startsWith("plan-live"));
        assertTrue(record.addSprint("old").addStage("1.1", "", "the old stage", "from the plan", "", false, ""), "CONTROL: the old sprint was added");
    }

    private PlanId anOpenPlanOf(String owner) {
        PlanId plan = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        record.ledger().ownedBy(plan, owner);
        return plan;
    }

    private void theImportIsGiven() {
        Answer given = record.giveOrder(Channel.HOST, "IMPORT", "/plans");
        assertTrue(given.applied(), "CONTROL: the Import order was given: " + given.reason());
    }

    private List<String> backupsBesideTheRecord() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.startsWith(BACKUP_PREFIX)).toList();
        }
    }

    private List<String> sprintNames() {
        return record.sprints().stream().map(ProjectRecord.Sprint::name).toList();
    }

    @Test
    @DisplayName("(1) a live hire's plan opened after the Import was given stops the hand-on: nothing is copied, wiped or changed, and the Import keeps waiting")
    void aLivePlanOpenedInBetweenStopsTheHandOn() throws IOException {
        theImportIsGiven();
        PlanId live = anOpenPlanOf("plan-live-1");

        Optional<Order> handed = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(handed.isEmpty(), "the Import was handed on while a live hire's plan is open: " + handed),
            () -> assertTrue(record.ledger().view().stream().anyMatch(view -> view.id().equals(live)), "the ledger lost the plan"),
            () -> assertEquals(List.of("old"), sprintNames(), "the old sprint was wiped"),
            () -> assertEquals(1, record.orders().size(), "the Import order is not in the list: " + record.orders()),
            () -> assertEquals(Order.State.WAITING, record.orders().get(0).state(), "the Import order does not wait any more: " + record.orders()),
            () -> assertEquals(List.of(), backupsBesideTheRecord(), "a backup copy was written"));
    }

    @Test
    @DisplayName("(2) with nothing opened in between the Import is handed on as before: in work, a backup copy beside the record, the old sprint gone")
    void withNothingOpenedTheImportIsHandedOn() throws IOException {
        theImportIsGiven();

        Optional<Order> handed = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(handed.isPresent(), "the Import was not handed on"),
            () -> assertEquals(Order.State.OPEN, handed.map(Order::state).orElse(null), "the Import is not in work"),
            () -> assertEquals(1, backupsBesideTheRecord().size(), "no backup copy beside the record: " + backupsBesideTheRecord()),
            () -> assertEquals(List.of(), sprintNames(), "the old sprint is still there"));
    }

    @Test
    @DisplayName("(3) a leftover plan, whose owner no hire holds, opened in between does not stop the hand-on")
    void aLeftoverPlanDoesNotStopTheHandOn() throws IOException {
        theImportIsGiven();
        anOpenPlanOf("plan-dead-1");

        Optional<Order> handed = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(handed.isPresent(), "a leftover plan stopped the hand-on"),
            () -> assertEquals(Order.State.OPEN, handed.map(Order::state).orElse(null), "the Import is not in work"),
            () -> assertEquals(1, backupsBesideTheRecord().size(), "no backup copy beside the record: " + backupsBesideTheRecord()),
            () -> assertEquals(List.of(), sprintNames(), "the old sprint is still there"));
    }

    @Test
    @DisplayName("(4) the Import that was stopped is not lost: once the live plan is closed the next hand-on hands it on")
    void theStoppedImportIsHandedOnOnceThePlanIsClosed() throws IOException {
        theImportIsGiven();
        PlanId live = anOpenPlanOf("plan-live-1");
        assertTrue(record.handOnTheNextOrder().isEmpty(), "CONTROL: the first hand-on was stopped");

        assertTrue(record.ledger().close(live), "CONTROL: the plan was closed");
        Optional<Order> handed = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(handed.isPresent(), "the Import was lost: it was not handed on once the plan was closed"),
            () -> assertEquals(Order.Kind.IMPORT, handed.map(Order::kind).orElse(null)),
            () -> assertEquals(1, backupsBesideTheRecord().size(), "no backup copy beside the record: " + backupsBesideTheRecord()),
            () -> assertEquals(List.of(), sprintNames(), "the old sprint is still there"));
    }

    @Test
    @DisplayName("(5) an order given after the Import waits behind it and does not stop it: the Import is the order handed on first")
    void anOrderBehindTheImportDoesNotStopIt() {
        theImportIsGiven();
        Answer behind = record.giveOrder(Channel.HOST, "REFRESH", "");
        assertTrue(behind.applied(), "CONTROL: an order was given while the Import waits: " + behind.reason());
        assertEquals(2, record.orders().size(), "CONTROL: both orders are in the list: " + record.orders());

        Optional<Order> handed = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(handed.isPresent(), "the order behind the Import stopped it"),
            () -> assertEquals(Order.Kind.IMPORT, handed.map(Order::kind).orElse(null), "the Import was not the order handed on first"),
            () -> assertFalse(sprintNames().contains("old"), "the old sprint is still there"));
    }
}
