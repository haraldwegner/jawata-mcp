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

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 finding A2: his Import starts the record fresh, so it is given only when nothing would be lost unseen: it is refused while a hire's plan
 * is open or another order is in work (an order that only waits does not stop it), the old record is copied beside its file before the reset and the history names the copy, and the Import's
 * words say that the record is replaced.
 */
class ImportIsAFreshStartGuardedTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");
    private static final String BACKUP_NAME = "project-control.json.before-import-20261229-120000";
    private static final String SENTENCE = "Import starts the record fresh: every sprint, plan and order in it is replaced by what the plans folder holds,"
        + " and a backup copy of the record is kept beside it.";

    /** A clock that stands still, so the name of the copy is known. */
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

    private Path file;
    private ProjectRecord record;

    @BeforeEach
    void aRecordKeptInAFile() {
        file = folder.resolve("project-control.json");
        record = ProjectRecord.keptInFile(file, null, new FixedClock());
    }

    private void anOldSprint() {
        assertTrue(record.addSprint("old").addStage("1.1", "", "the old stage", "from the plan", "", false, ""), "CONTROL: the stage was added");
    }

    private PlanId anOpenPlanOf(String owner) {
        PlanId plan = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        record.ledger().ownedBy(plan, owner);
        return plan;
    }

    private static boolean namesIt(CommandEntry entry, String text) {
        return entry.name().contains(text) || entry.arguments().toString().contains(text);
    }

    @Test
    @DisplayName("(a) an Import order is refused while a hire's plan is open: the reason names the plan and its owner, no order is entered and the ledger keeps the plan")
    void refusedWhileAHiresPlanIsOpen() {
        PlanId open = anOpenPlanOf("pm-1");

        Answer answer = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertFalse(answer.applied(), "the Import order was given while a hire's plan is open"),
            () -> assertTrue(answer.reason().contains(open.value()), "the reason does not name the plan: " + answer.reason()),
            () -> assertTrue(answer.reason().contains("pm-1"), "the reason does not name the owner: " + answer.reason()),
            () -> assertEquals(List.of(), record.orders(), "an order was entered"),
            () -> assertTrue(record.ledger().view().stream().anyMatch(view -> view.id().equals(open)), "the ledger lost the plan"));
    }

    @Test
    @DisplayName("(b) an Import order is refused while another order is in work, not while one waits: a waiting order is entered beside it, an order in work is named by id and kind")
    void refusedWhileAnotherOrderIsOpen() {
        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "CONTROL: the other order was given");
        String other = record.orders().get(0).id();

        Answer whileWaiting = record.giveOrder(Channel.HOST, "IMPORT", "/plans");
        List<Order> afterTheFirstImport = List.copyOf(record.orders());
        assertTrue(whileWaiting.applied(), "the Import order was refused while another order only waits: " + whileWaiting.reason());
        assertEquals(Order.State.WAITING, afterTheFirstImport.get(0).state(), "the waiting order was not left waiting");
        assertEquals(2, afterTheFirstImport.size(), "the Import order was not entered: " + afterTheFirstImport);

        // the refresh is handed on (it is the first that waits) and so is in work
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the other order was handed on");
        assertEquals(Order.State.OPEN, record.orders().get(0).state(), "CONTROL: the other order is in work");
        int before = record.orders().size();
        Answer whileInWork = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertFalse(whileInWork.applied(), "the Import order was given while another order is in work"),
            () -> assertTrue(whileInWork.reason().contains(other) && whileInWork.reason().contains("REFRESH"), "the reason does not name the order: " + whileInWork.reason()),
            () -> assertEquals(before, record.orders().size(), "a second Import order was entered: " + record.orders()));
    }

    @Test
    @DisplayName("(c) with no hire's plan and no other order open the Import order is given as before")
    void givenWhenNothingIsOpen() {
        record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "CONTROL: an earlier order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: it was handed on");
        assertTrue(record.orderDone(record.orders().get(0).id()).applied(), "CONTROL: it is done");

        Answer answer = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(Order.Kind.IMPORT, record.orders().get(record.orders().size() - 1).kind()));
    }

    @Test
    @DisplayName("(d) when the Import order is handed on the old record is written beside its file before the reset, and the fresh history names the copy once")
    void theOldRecordIsCopiedFirstAndTheHistoryNamesIt() throws IOException {
        anOldSprint();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the Import order was given");
        String before = Files.readString(file);

        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the Import order was handed on");

        Path backup = folder.resolve(BACKUP_NAME);
        assertAll(
            () -> assertTrue(Files.isRegularFile(backup), "no backup copy beside the file"),
            () -> assertTrue(Files.isRegularFile(backup) && Files.readString(backup).contains("\"old\""), "the copy does not hold the old sprint"),
            () -> assertTrue(Files.isRegularFile(backup) && before.equals(Files.readString(backup)), "the copy is not the file as it was before the reset"),
            () -> assertEquals(List.of(), record.sprints(), "CONTROL: the record was reset"),
            () -> assertEquals(1, record.history().stream().filter(entry -> namesIt(entry, BACKUP_NAME)).count(), "the history does not name the copy once: " + record.history()));
    }

    @Test
    @DisplayName("(e) a record kept in no file is reset as before and its history says that no backup was written")
    void aRecordWithoutAFileSaysItWroteNoBackup() {
        ProjectRecord inMemory = ProjectRecord.inMemory();
        assertTrue(inMemory.addSprint("old").addStage("1.1", "", "the old stage", "from the plan", "", false, ""), "CONTROL: the stage was added");
        assertTrue(inMemory.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the Import order was given");

        assertTrue(inMemory.handOnTheNextOrder().isPresent(), "CONTROL: the Import order was handed on");

        assertAll(
            () -> assertEquals(List.of(), inMemory.sprints(), "the record was not reset"),
            () -> assertEquals(1, inMemory.history().stream().filter(entry -> namesIt(entry, "import backup") && namesIt(entry, "none")).count(),
                "the history does not say that no backup was written: " + inMemory.history()));
    }

    @Test
    @DisplayName("(f) the words of the Import order say that the record is replaced and a backup is kept, then still tell the agent to call sprint_found once for each sprint")
    void theImportsWordsSayTheRecordIsReplaced() {
        String words = Order.Kind.IMPORT.words("/plans");

        assertAll(
            () -> assertTrue(words.startsWith(SENTENCE), "the sentence does not come first: " + words),
            () -> assertTrue(words.contains("call the project tool (action sprint_found) once"), "the instruction to call sprint_found is gone"),
            () -> assertTrue(words.contains("for each sprint"), "the instruction for each sprint is gone"));
    }

    @Test
    @DisplayName("(g) when the backup cannot be written the order is not handed on and the record keeps its sprints")
    void noBackupNoImport() throws IOException {
        anOldSprint();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the Import order was given");
        Path inTheWay = folder.resolve(BACKUP_NAME);
        Files.createDirectories(inTheWay.resolve("not-empty"));
        String before = Files.readString(file);

        boolean handedOn = record.handOnTheNextOrder().isPresent();

        assertAll(
            () -> assertFalse(handedOn, "the order was handed on without a backup"),
            () -> assertEquals(List.of("old"), record.sprints().stream().map(ProjectRecord.Sprint::name).toList(), "the record was reset"),
            () -> assertTrue(record.orders().get(0).needsHandOn(), "the order does not wait any more: " + record.orders()),
            () -> assertEquals(before, Files.readString(file), "the file changed"),
            () -> assertEquals(List.of("old"), ProjectRecord.keptInFile(file, null).sprints().stream().map(ProjectRecord.Sprint::name).toList()));
    }
}
