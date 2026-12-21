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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.ChoiceAsked;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.ShowstopperRequest;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.1 C2c H5: the report says, as one boolean, whether the page may offer [Try again] for the last push: {@code pushState.retry} is true
 * only when the push state is {@code RecordPublisher.PUSH_REFUSED}. Nothing else in the report carries a retry.
 */
class PushStateRetryTest {

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Path watch;

    /** A stand-in publisher that answers one state to every publish and every push again. */
    private record Answering(RecordPublisher.PushState state) implements RecordPublisher {
        @Override
        public PushState publish(Path recordFile, String message) {
            return state;
        }

        @Override
        public PushState pushAgain(Path recordFile) {
            return state;
        }
    }

    @BeforeEach
    void aRecordKeptInAFileWithAFixedClock() throws IOException {
        record = ProjectRecord.keptInFile(folder.resolve("plans").resolve("project-control.json"), null);
        watch = Files.writeString(folder.resolve("watch.txt"), "the lines the rounds changed");
    }

    private void publishingAnswers(String state, String reason) {
        record.publishTo(new Answering(new RecordPublisher.PushState(state, reason, "c1")));
        record.addSprint("28r");
    }

    private JsonNode pushState() {
        return ProjectSnapshot.of(record).path("pushState");
    }

    @Test
    @DisplayName("a record whose last push state is PUSH_REFUSED gives pushState.retry true, with state 'committed, push refused'")
    void aRefusedPushMayBeTriedAgain() {
        publishingAnswers(RecordPublisher.PUSH_REFUSED, "could not resolve host github.com");

        JsonNode pushState = pushState();

        assertAll(
            () -> assertEquals("committed, push refused", pushState.path("state").asText()),
            () -> assertTrue(pushState.path("retry").isBoolean(), "retry is present as a boolean"),
            () -> assertTrue(pushState.path("retry").asBoolean(false)));
    }

    @Test
    @DisplayName("a record with no publisher (NOT_PUBLISHED) gives retry false, and a record whose last push was PUSHED gives retry false")
    void aPushThatIsNotRefusedIsNotRetried() {
        JsonNode notPublished = pushState();
        publishingAnswers(RecordPublisher.PUSHED, "");
        JsonNode pushed = pushState();

        assertAll(
            () -> assertEquals(RecordPublisher.NOT_PUBLISHED, notPublished.path("state").asText()),
            () -> assertTrue(notPublished.path("retry").isBoolean(), "retry is present as a boolean"),
            () -> assertFalse(notPublished.path("retry").asBoolean(true)),
            () -> assertEquals(RecordPublisher.PUSHED, pushed.path("state").asText()),
            () -> assertTrue(pushed.path("retry").isBoolean(), "retry is present as a boolean"),
            () -> assertFalse(pushed.path("retry").asBoolean(true)));
    }

    @Test
    @DisplayName("retry is a JSON boolean, not text, and is the last key of the pushState object")
    void retryIsABooleanAndTheLastKey() {
        publishingAnswers(RecordPublisher.PUSH_REFUSED, "rejected");

        JsonNode pushState = pushState();
        List<String> keys = new ArrayList<>();
        Iterator<String> names = pushState.fieldNames();
        names.forEachRemaining(keys::add);

        assertAll(
            () -> assertTrue(pushState.path("retry").isBoolean(), "a boolean, not text: " + pushState.path("retry")),
            () -> assertFalse(pushState.path("retry").isTextual()),
            () -> assertEquals(List.of("state", "reason", "commit", "retry"), keys));
    }

    private Sprint sprintWithDocumentsAndAStage(String name) throws IOException {
        Path home = Files.createDirectories(folder.resolve(name));
        Sprint sprint = record.addSprint(name);
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of " + name);
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        return sprint;
    }

    @Test
    @DisplayName("with a refused push, waitingForYou holds no row that carries a retry or a push, and no showstopper choice has a kind other than ORDER or OVERRIDE")
    void nothingElseCarriesARetry() throws IOException {
        record.publishTo(new Answering(new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED, "rejected", "c1")));
        Sprint sprint = sprintWithDocumentsAndAStage("28p");
        ShowstopperFixtures.refused(sprint, Audit.Gate.RAW_SPEC, "", 2);
        Answer answer = record.raiseShowstopper(Channel.BRAIN, new ShowstopperRequest("28p", "RAW_SPEC", "", "", "decide whether the spec goes on",
            watch.toString(), false, List.of(new ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"), new ChoiceAsked("Go on", "override the step", "OVERRIDE"))));
        assertTrue(answer.applied(), answer.reason());

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode rows = snapshot.path("waitingForYou");
        List<String> carrying = new ArrayList<>();
        List<String> choiceKinds = new ArrayList<>();
        for (JsonNode row : rows) {
            String text = row.toString().toLowerCase();
            if (row.has("retry") || row.path("kind").asText().toLowerCase().matches(".*(retry|push).*") || text.contains("try again")) {
                carrying.add(row.toString());
            }
            for (JsonNode choice : row.path("choices")) {
                choiceKinds.add(choice.path("kind").asText());
            }
        }

        assertAll(
            () -> assertTrue(snapshot.path("pushState").path("retry").asBoolean(false), "the push is refused, so retry is true there"),
            () -> assertTrue(rows.size() >= 1, "the showstopper waits"),
            () -> assertEquals(List.of(), carrying),
            () -> assertEquals(List.of("ORDER", "OVERRIDE"), choiceKinds),
            () -> assertEquals(List.of("ORDER", "OVERRIDE"), Arrays.stream(ProjectRecord.Choice.Kind.values()).map(Enum::name).toList()));
    }
}
