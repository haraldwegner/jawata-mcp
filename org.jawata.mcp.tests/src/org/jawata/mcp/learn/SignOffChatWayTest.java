package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Override;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry.Way;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 S4 group B, D5 (c) and (d, chat way): main enters his sign-off typed in the chat with his words verbatim and the date, and that is the
 * sign-off; nothing is looked up and nothing is checked. Where the step's audit has not signed off, his chat sign-off is the override: the audit is
 * marked skipped with his words, the date and the how CHAT, and the sign-off goes through. The tool action {@code sign_off_typed} is main's.
 */
class SignOffChatWayTest {

    private static final Instant AT = Instant.parse("2026-12-29T10:00:00Z");
    private static final String WORDS = "Sign off the spec. It is right, I read it twice.";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path plans;
    private Path spec;
    private ProjectRecord record;
    private Sprint sprint;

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

    @BeforeEach
    void aSprintWhoseSpecLiesInAPlansRepository() throws IOException, InterruptedException {
        plans = Files.createDirectory(scratch.resolve("plans"));
        AuditFixtures.git(plans, "init", "-q");
        spec = plans.resolve("spec.md");
        Files.writeString(spec, "the spec");
        AuditFixtures.git(plans, "add", "spec.md");
        AuditFixtures.git(plans, "commit", "-q", "-m", "the spec");
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), new FixedClock());
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve("project-control.json"));
        sprint = record.addSprint("s");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.NOT_STARTED);
    }

    private static String shaOf(String text) {
        return PlanRecordFile.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    /** What the record holds of the sprint that a sign-off could change: its entries, its overrides and the history's length. */
    private String held() {
        return sprint.documentStep(DocumentStep.SPEC).entries() + " " + sprint.documentStep(DocumentStep.SPEC).state() + " " + sprint.overrides()
            + " history=" + record.history().size();
    }

    private JsonNode shownSpecRow() {
        for (JsonNode shown : ProjectSnapshot.of(record).path("sprints")) {
            if (shown.path("name").asText().equals("s")) {
                for (JsonNode step : shown.path("documentSteps")) {
                    if (step.path("documentStep").asText().equals("SPEC")) {
                        return step;
                    }
                }
            }
        }
        throw new AssertionError("no SPEC step of sprint s in the snapshot");
    }

    @Test
    @DisplayName("main's typed sign-off of a spec whose audit has signed off appends one entry: the way CHAT, his words verbatim, the date, the SHA-256 and the commit; the step is DONE and no override is made")
    void aTypedSignOffWithTheAuditSignedOffMakesOneEntryAndNoOverride() throws IOException, InterruptedException {
        // His sign-off line stands in the spec and is committed (the one hash rule, 28i R1.3 F3): the entry's commit is the first commit that
        // holds that line, here the head; its SHA-256 is that of the spec without the line.
        Files.writeString(spec, "the spec\n" + WORDS);
        AuditFixtures.git(plans, "add", "spec.md");
        AuditFixtures.git(plans, "commit", "-q", "-m", "his sign-off line");
        AuditFixtures.signOffRawSpec(sprint);

        Answer answer = record.signOffTyped("s", DocumentStep.SPEC, WORDS);

        List<SignOffEntry> entries = sprint.documentStep(DocumentStep.SPEC).entries();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(1, entries.size()),
            () -> assertEquals(Way.CHAT, entries.get(0).way()),
            () -> assertEquals(WORDS, entries.get(0).words()),
            () -> assertEquals(AT, entries.get(0).at()),
            () -> assertEquals(spec.toString(), entries.get(0).document()),
            () -> assertEquals(shaOf("the spec"), entries.get(0).sha256()),
            () -> assertEquals(AuditFixtures.git(plans, "rev-parse", "HEAD"), entries.get(0).commit()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(List.of(), sprint.overrides(), "the audit had signed off: nothing is skipped"));
    }

    @Test
    @DisplayName("the same typed sign-off with NO audit signed off marks that audit skipped (an override with how CHAT, his words, the date) and signs the step; no transcript is given and none is read")
    void aTypedSignOffWithTheAuditMissingSkipsTheAuditAndSigns() {
        Answer answer = record.signOffTyped("s", DocumentStep.SPEC, WORDS);

        List<Override> overrides = sprint.overrides();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(1, overrides.size()),
            () -> assertEquals(org.jawata.mcp.learn.ReleaseOrder.How.CHAT, overrides.get(0).how()),
            () -> assertEquals(WORDS, overrides.get(0).words()),
            () -> assertEquals(AT, overrides.get(0).at()),
            () -> assertEquals(AuditStep.spec(), overrides.get(0).step()),
            () -> assertEquals(1, sprint.documentStep(DocumentStep.SPEC).entries().size()),
            () -> assertEquals(Way.CHAT, sprint.documentStep(DocumentStep.SPEC).entries().get(0).way()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()));
    }

    @Test
    @DisplayName("empty or blank words are refused with a sentence and nothing changes in the record")
    void emptyWordsAreRefused() {
        String before = held();

        Answer empty = record.signOffTyped("s", DocumentStep.SPEC, "");
        Answer blank = record.signOffTyped("s", DocumentStep.SPEC, "  \n");
        Answer none = record.signOffTyped("s", DocumentStep.SPEC, null);

        assertAll(
            () -> assertFalse(empty.applied()),
            () -> assertTrue(empty.reason().contains("words"), empty.reason()),
            () -> assertFalse(blank.applied()),
            () -> assertFalse(none.applied()),
            () -> assertEquals(before, held()));
    }

    @Test
    @DisplayName("an order to release never takes the how CHAT: the record refuses it with a sentence and opens no order")
    void anOrderNeverTakesChat() {
        Answer answer = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.CHAT, AT);

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertTrue(answer.reason().contains("CHAT"), answer.reason()),
            () -> assertEquals(Optional.empty(), record.releaseOrder()));
    }

    private ToolResponse callAs(String caller, String arguments) throws IOException {
        JsonNode asked = JSON.readTree(arguments);
        ProjectTool tool = new ProjectTool(() -> null, null, record);
        return new CallerIdentity(caller, CallerIdentity.Origin.CLIENT_SUPPLIED).speaking(() -> tool.execute(asked));
    }

    private static final String SIGN_OFF_TYPED = "{\"action\":\"sign_off_typed\",\"sprint\":\"s\",\"documentStep\":\"SPEC\",\"words\":\"" + WORDS + "\"}";

    @Test
    @DisplayName("the tool action sign_off_typed is accepted for main's caller and refused for a hire's caller, naming it as main's, and the record is equal after the refusal")
    void theToolActionIsMainsAndNoHires() throws IOException {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor("sot-main-key", "sot-chat");
        String before = held();

        ToolResponse refused;
        try (HireRegistry.Registration running = hires.begin("developer", "sot-brief", "", "", Optional.empty())) {
            hires.planOpened("plan-sot-developer");
            refused = callAs("plan-sot-developer", SIGN_OFF_TYPED);
        }
        String afterRefusal = held();
        ToolResponse unknown = callAs("sot-nobody", SIGN_OFF_TYPED);
        String afterUnknown = held();
        ToolResponse accepted = callAs("sot-main-key", SIGN_OFF_TYPED);

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a hire's call must be refused"),
            () -> assertTrue(refused.getError().getMessage().contains("sign_off_typed") && refused.getError().getMessage().contains("main"),
                "the refusal names the action and main: " + refused.getError().getMessage()),
            () -> assertEquals(before, afterRefusal, "the refusal changed the record"),
            () -> assertFalse(unknown.isSuccess(), "a caller that is no seat is no main"),
            () -> assertEquals(before, afterUnknown, "the refusal of an unknown caller changed the record"),
            () -> assertTrue(accepted.isSuccess(), String.valueOf(accepted.getError())),
            () -> assertEquals(Way.CHAT, sprint.documentStep(DocumentStep.SPEC).entries().get(0).way()),
            () -> assertEquals(WORDS, sprint.documentStep(DocumentStep.SPEC).entries().get(0).words()));
    }

    @Test
    @DisplayName("the snapshot shows the entry with the way CHAT and his words, and the audit row skipped with his words, the date and the how CHAT")
    void theSnapshotShowsTheEntryAndTheSkippedAudit() {
        record.signOffTyped("s", DocumentStep.SPEC, WORDS);

        JsonNode row = shownSpecRow();
        JsonNode entry = row.path("entries").get(0);
        JsonNode skipped = row.path("audit").path("skipped");
        assertAll(
            () -> assertEquals("CHAT", entry.path("way").asText()),
            () -> assertEquals(WORDS, entry.path("words").asText()),
            () -> assertEquals(AT.toString(), entry.path("at").asText()),
            () -> assertEquals("DONE", row.path("state").asText()),
            () -> assertEquals("overridden", row.path("audit").path("state").asText()),
            () -> assertEquals(WORDS, skipped.path("words").asText()),
            () -> assertEquals(AT.toString(), skipped.path("at").asText()),
            () -> assertEquals("CHAT", skipped.path("how").asText()));
    }
}
