package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 R-A9: his command {@code retry_push} pushes the record that is already saved and committed once more, and does nothing else: no
 * publish of a change, no check, no audit, no question. The line "push refused" appears only when the push itself failed; a refusal by an
 * audit is never a push state.
 */
class ProjectRecordRetryPushTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode NO_ARGUMENTS = JSON.createObjectNode();
    private static final String NO_REPOSITORY = "no plans repository handed over";
    private static final String NO_HOST = "could not resolve host github.com";

    @TempDir
    Path folder;

    /** A stand-in publisher that counts its calls and answers what it is told. */
    private static final class Counting implements RecordPublisher {
        int publishCalls;
        int pushAgainCalls;
        PushState publishAnswer = new PushState(PUSHED, "", "c1");
        PushState pushAgainAnswer = new PushState(PUSHED, "", "c1");

        @Override
        public PushState publish(Path recordFile, String message) {
            publishCalls++;
            return publishAnswer;
        }

        @Override
        public PushState pushAgain(Path recordFile) {
            pushAgainCalls++;
            return pushAgainAnswer;
        }
    }

    private Path controlFile() {
        return folder.resolve("plans").resolve("project-control.json");
    }

    /** A record kept in a file of the folder, handed the stand-in; it holds one sprint with one stage so that there is something to compare. */
    private ProjectRecord recordWith(Counting publisher) {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        record.publishTo(publisher);
        record.addSprint("28r").addStage("S1", "", "first", "from the plan", "", false, "");
        return record;
    }

    private static String heldOf(ProjectRecord record) {
        StringBuilder held = new StringBuilder();
        record.sprints().forEach(sprint -> {
            held.append(sprint.name()).append(' ').append(sprint.standing()).append('\n');
            sprint.stages().forEach(stage -> held.append("  ").append(stage.id()).append(" marked=").append(stage.toDo().marked()).append('\n'));
        });
        return held.toString();
    }

    private static long retryEntries(ProjectRecord record) {
        return record.history().stream().filter(entry -> entry.name().equals("retry_push")).count();
    }

    @Test
    @DisplayName("(1) retry_push is in HIS_COMMANDS and is its fifth entry from the end (since 28i R1.1 C2c H4 decide follows it, and since 28i S2 finding_seen_live, finding_close and finding_read_in)")
    void retryPushIsTheLastOfHisCommands() {
        assertTrue(ProjectRecord.HIS_COMMANDS.contains("retry_push"));
        assertEquals("retry_push", ProjectRecord.HIS_COMMANDS.get(ProjectRecord.HIS_COMMANDS.size() - 5));
    }

    @Test
    @DisplayName("(2) from his channel with a publisher whose pushAgain answers pushed: {\"ok\":true}, the push state reads pushed, the history holds one retry_push entry, publish was called zero times and pushAgain once")
    void aSuccessfulRetryIsAppliedAndRecorded() {
        Counting publisher = new Counting();
        ProjectRecord record = recordWith(publisher);
        publisher.publishAnswer = new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED, NO_HOST, "c1");
        record.addSprint("28s");
        assertEquals(RecordPublisher.PUSH_REFUSED + ": " + NO_HOST, record.pushState());
        int publishesBefore = publisher.publishCalls;

        var answer = record.command(Channel.HOST, "retry_push", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("{\"ok\":true}", answer.toString()),
            () -> assertEquals("pushed", record.pushState()),
            () -> assertEquals(1, retryEntries(record)),
            () -> assertEquals(publishesBefore, publisher.publishCalls, "no publish of a change"),
            () -> assertEquals(1, publisher.pushAgainCalls));
    }

    @Test
    @DisplayName("(3) with a publisher whose pushAgain answers push refused with a reason: {\"ok\":false,\"refused\":<git's reason>}, the push state reads committed, push refused with that reason, no history entry, nothing else of the record changed")
    void aRefusedRetryCarriesGitsReasonAndChangesNothing() throws IOException {
        Counting publisher = new Counting();
        ProjectRecord record = recordWith(publisher);
        publisher.pushAgainAnswer = new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED, NO_HOST, "c2");
        String held = heldOf(record);
        int history = record.history().size();
        String file = Files.readString(controlFile());

        var answer = record.command(Channel.HOST, "retry_push", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("{\"ok\":false,\"refused\":\"" + NO_HOST + "\"}", answer.toString()),
            () -> assertEquals(RecordPublisher.PUSH_REFUSED + ": " + NO_HOST, record.pushState()),
            () -> assertEquals(0, retryEntries(record)),
            () -> assertEquals(history, record.history().size(), "no history entry"),
            () -> assertEquals(held, heldOf(record), "sprints and stages unchanged"),
            () -> assertEquals(file, Files.readString(controlFile()), "the saved file unchanged"),
            () -> assertEquals(1, publisher.pushAgainCalls));
    }

    @Test
    @DisplayName("(4) from the agent's channel the command is refused as his command, as give_order is refused from it (the assertion shape of ProjectToolHostOnlyTest: not applied, the reason names the command and says his command), and the publisher is not called")
    void fromTheAgentsChannelItIsRefused() {
        Counting publisher = new Counting();
        ProjectRecord record = recordWith(publisher);
        String held = heldOf(record);

        var answer = record.command(Channel.BRAIN, "retry_push", NO_ARGUMENTS);
        var given = record.command(Channel.BRAIN, "give_order", NO_ARGUMENTS);

        assertFalse(answer.path("ok").asBoolean(), "retry_push must be refused");
        String why = answer.path("refused").asText();
        assertTrue(why.contains("retry_push") && why.contains("his command"), "refused naming it as his command: " + why);
        assertFalse(given.path("ok").asBoolean());
        assertTrue(given.path("refused").asText().contains("his command"));
        assertEquals(0, publisher.pushAgainCalls);
        assertEquals(held, heldOf(record));
        assertEquals(0, retryEntries(record));
    }

    @Test
    @DisplayName("(5) a record with no publisher refuses with: no plans repository handed over")
    void aRecordWithNoPublisherRefuses() {
        ProjectRecord kept = ProjectRecord.keptInFile(controlFile(), null);
        ProjectRecord memory = ProjectRecord.inMemory();

        var inFile = kept.command(Channel.HOST, "retry_push", NO_ARGUMENTS);
        var inMemory = memory.command(Channel.HOST, "retry_push", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("{\"ok\":false,\"refused\":\"" + NO_REPOSITORY + "\"}", inFile.toString()),
            () -> assertEquals("{\"ok\":false,\"refused\":\"" + NO_REPOSITORY + "\"}", inMemory.toString()),
            () -> assertEquals(0, retryEntries(kept)));
    }

    @Test
    @DisplayName("(6) CONTROL, green from the start: a refused audit leaves the push state exactly as it was and never calls pushAgain, because a refusal by an audit is never a push state")
    void aRefusedAuditIsNeverAPushState() throws IOException {
        Counting publisher = new Counting();
        publisher.publishAnswer = new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED, NO_HOST, "c1");
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        record.publishTo(publisher);
        Sprint sprint = record.addSprint("s");
        Path home = Files.createDirectories(folder.resolve("s"));
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of s");
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        AuditFixtures.record(sprint, Gate.RAW_SPEC, "", Verdict.REFUSE, AuditFixtures.shaOf(sprint.documentStep(DocumentStep.SPEC).document()),
            new Audit.Hired("hire-1"));
        String stateBefore = record.pushState();
        assertEquals(RecordPublisher.PUSH_REFUSED + ": " + NO_HOST, stateBefore);

        Answer refused = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);

        assertAll(
            () -> assertFalse(refused.applied()),
            () -> assertEquals(stateBefore, record.pushState()),
            () -> assertEquals(0, publisher.pushAgainCalls));
    }

    @Test
    @DisplayName("(8) a publisher that does not override pushAgain answers not published, this publisher cannot push again, and the record carries that reason without applying the command")
    void thePortDefaultCannotPushAgain() {
        RecordPublisher plain = (file, message) -> new RecordPublisher.PushState(RecordPublisher.PUSHED, "", "c1");

        assertEquals(new RecordPublisher.PushState(RecordPublisher.NOT_PUBLISHED, "this publisher cannot push again", ""), plain.pushAgain(controlFile()));

        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        record.publishTo(plain);
        var answer = record.command(Channel.HOST, "retry_push", NO_ARGUMENTS);

        assertAll(
            () -> assertEquals("{\"ok\":false,\"refused\":\"this publisher cannot push again\"}", answer.toString()),
            () -> assertEquals(0, retryEntries(record)));
    }

    @Test
    @DisplayName("the nineteen names of HIS_COMMANDS keep the order of the eighteen before it")
    void theFirstEighteenNamesKeepTheirPlaces() {
        List<String> eighteen = List.of("mark", "unmark", "release_yes", "release_no", "approve_plan", "sign_off", "close_plan", "remove_stage",
            "run", "import_sprint", "close_sprint", "sign_import", "add_audit_from_file", "override", "give_order", "withdraw_order",
            "use_plans_folder", "start_sprint");

        assertEquals(eighteen, ProjectRecord.HIS_COMMANDS.subList(0, 18));
    }
}
