package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 Stage 2 repair R-E5 (audit finding C1.1-2 F11): his approval of a plan is refused, before the audit lock is asked, when the sprint's
 * plan document is not there to read, as his sign-off of a phase is; a refused approval writes no history entry and publishes nothing.
 */
class ProjectRecordApprovePlanDocumentTest {

    @TempDir
    Path folder;

    /** A stand-in publisher that counts what it was given. */
    private static final class Recording implements RecordPublisher {
        final List<String> messages = new CopyOnWriteArrayList<>();

        @Override
        public PushState publish(Path recordFile, String message) {
            messages.add(message);
            return new PushState(PUSHED, "", "c1");
        }
    }

    private static String documentSentence(String sprint) {
        return "the plan of " + sprint + " has no readable document to approve";
    }

    /** The Lock of the sprint's plan with no audit: what the record's own lock says; its sentence is rendered by the Lock alone. */
    private static ProjectRecord.Lock planLockOf(Sprint sprint) {
        ProjectRecord.Lock lock = sprint.lockOf(ProjectRecord.AuditStep.plan(), "").orElseThrow();
        assertEquals(new ProjectRecord.Lock(sprint.name(), ProjectRecord.AuditStep.plan(), "not audited", ""), lock);
        return lock;
    }

    /** A sprint of that name whose plan document is the given path text. */
    private static Sprint sprintWithPlanAt(ProjectRecord record, String name, String planDocument) {
        Sprint sprint = record.addSprint(name);
        sprint.setDocumentStep(DocumentStep.PLAN, planDocument, DocumentStepState.NOT_STARTED);
        return sprint;
    }

    /** A hired SIGN_OFF of the spec → plan gate that audited the given version. */
    private static void signedOffAs(Sprint sprint, String auditedSha) {
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, "", Verdict.SIGN_OFF, auditedSha, new Audit.Hired("hire-1"));
    }

    private static boolean historyHas(ProjectRecord record, String command) {
        return record.history().stream().anyMatch(entry -> entry.name().equals(command));
    }

    private static void assertRefusedAsNoDocument(ProjectRecord record, Sprint sprint, Answer answer) {
        assertAll(
            () -> assertFalse(answer.applied(), "the approval is not applied"),
            () -> assertEquals(documentSentence("s"), answer.reason()),
            () -> assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state(), "the plan phase stays not done"),
            () -> assertFalse(historyHas(record, "approve_plan")));
    }

    @Test
    @DisplayName("R-E5 T1: an approval of a sprint whose plan document path is empty is refused with the document sentence and the phase stays not done")
    void anEmptyPlanDocumentPathIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithPlanAt(record, "s", "");
        signedOffAs(sprint, "");

        assertRefusedAsNoDocument(record, sprint, record.approvePlan(Channel.HOST, "s", ""));
    }

    @Test
    @DisplayName("R-E5 T2: an approval of a sprint whose plan document names a file that does not exist is refused with the document sentence and the phase stays not done")
    void aMissingPlanDocumentIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithPlanAt(record, "s", folder.resolve("no-such-plan.md").toString());
        signedOffAs(sprint, "");

        assertRefusedAsNoDocument(record, sprint, record.approvePlan(Channel.HOST, "s", ""));
    }

    @Test
    @DisplayName("R-E5 T3: an approval of a sprint whose plan document path is not a valid path (a NUL character) is refused with the document sentence and the phase stays not done")
    void aPlanDocumentPathThatIsNotAPathIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithPlanAt(record, "s", folder.toString() + "/plan\0.md");
        signedOffAs(sprint, "");

        assertRefusedAsNoDocument(record, sprint, record.approvePlan(Channel.HOST, "s", ""));
    }

    @Test
    @DisplayName("R-E5 T4: the document refusal comes before the audit lock: a missing plan document and no audit answer the document sentence, not the lock sentence")
    void theDocumentIsAskedBeforeTheLock() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithPlanAt(record, "s", folder.resolve("no-such-plan.md").toString());

        Answer answer = record.approvePlan(Channel.HOST, "s", "");

        assertAll(
            () -> assertNotEquals(planLockOf(sprint).sentence(), answer.reason(), "not the lock's sentence"),
            () -> assertRefusedAsNoDocument(record, sprint, answer));
    }

    @Test
    @DisplayName("R-E5 T5: with a readable plan document and a hired SIGN_OFF audit of it the approval is still applied")
    void aReadablePlanWithAValidAuditIsApproved() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Path plan = Files.writeString(folder.resolve("plan.md"), "the plan of s");
        Sprint sprint = sprintWithPlanAt(record, "s", plan.toString());
        signedOffAs(sprint, AuditFixtures.shaOf(plan.toString()));

        Answer answer = record.approvePlan(Channel.HOST, "s", "");

        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state()),
            () -> assertTrue(historyHas(record, "approve_plan")));
    }

    @Test
    @DisplayName("R-E5 T7 (the READ of instruction 4): a SIGN-OFF audit imported from a file over a plan whose document is missing, once his Import order has taken the found sprint open (importedByOrder), opens the plan lock, so the document check is the only guard left")
    void anImportedAuditOfAMissingPlanOpensTheLockAndOnlyTheDocumentCheckRefuses() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ImportOrderInWork.importOrderInWork(record);
        Path auditFile = Files.writeString(folder.resolve("audit.md"), "VERDICT: SIGN-OFF\n");
        ProjectRecord.Answer found = record.found("s", new ProjectRecord.Documents("", "", "", folder.resolve("no-such-plan.md").toString(), ""), List.of(),
            List.of(new ProjectRecord.FoundAudit(Gate.SPEC_PLAN, "", auditFile.toString(), 0)), List.of(), List.of(), null, null, null);
        assertTrue(found.applied(), found.reason());
        Sprint sprint = record.sprint("s").orElseThrow();
        assertTrue(record.importedByOrder("s").applied());

        Answer answer = record.approvePlan(Channel.HOST, "s", "");

        assertAll(
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.plan(), ""), "the plan lock is open for the empty version"),
            () -> assertRefusedAsNoDocument(record, sprint, answer));
    }

    @Test
    @DisplayName("R-E5 T6: a refused approval writes nothing to the command history and the file, and hands nothing to the publisher")
    void aRefusedApprovalWritesAndPublishesNothing() throws IOException {
        Path controlFile = folder.resolve("plans").resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(controlFile, null);
        Sprint sprint = sprintWithPlanAt(record, "s", folder.resolve("no-such-plan.md").toString());
        signedOffAs(sprint, "");
        Recording publisher = new Recording();
        record.publishTo(publisher);
        int historyBefore = record.history().size();
        String fileBefore = Files.readString(controlFile);

        Answer answer = record.approvePlan(Channel.HOST, "s", "");

        assertAll(
            () -> assertRefusedAsNoDocument(record, sprint, answer),
            () -> assertEquals(historyBefore, record.history().size(), "no history entry"),
            () -> assertEquals(fileBefore, Files.readString(controlFile), "the file is not written"),
            () -> assertEquals(List.of(), publisher.messages, "nothing is published"));
    }
}
