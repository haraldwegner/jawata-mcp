package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 S4b, the third check: an item of the {@code audits} of {@code sprint_found} takes an optional {@code phase}. While his Import order is
 * in work an audit file given with the phase of the gate SPEC_PLAN counts at once for that phase's own plan; without a phase nothing changes.
 * The tests call the tool over an in-memory record, the way the project tool's other tests do.
 */
class SprintFoundAuditPhaseTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SIGN_OFF = "The plan holds.\nVERDICT: SIGN-OFF\n";
    private static final String SPRINT = "28s";

    @TempDir
    Path scratch;

    private final ProjectRecord record = ProjectRecord.inMemory();

    private String written(String name, String text) throws IOException {
        return Files.writeString(scratch.resolve(name), text).toString();
    }

    /** Puts an Import order in work on the record, as his give_order and the hand-over to an idle chat do. */
    private void importOrderInWork() {
        record.giveOrder(Channel.HOST, "IMPORT", "/plans");
        record.handOnTheNextOrder();
    }

    /**
     * The call of the sprint with its documents and a phase B with a plan of its own, and one audits item of the given gate; the item names the
     * phase when {@code phase} is not null.
     */
    private ToolResponse found(String gate, String phase, String phaseOfTheSprint) throws IOException {
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", SPRINT);
        call.putObject("documents").put("spec", written("spec.md", "the spec")).put("plan", written("plan.md", "the plan of the sprint"));
        call.withArray("phases").addObject().put("name", phaseOfTheSprint).put("plan", written("plan-b.md", "the plan of phase B"));
        ObjectNode item = call.withArray("audits").addObject().put("gate", gate).put("file", written("audit.md", SIGN_OFF));
        if (phase != null) {
            item.put("phase", phase);
        }
        return new ProjectTool(() -> null, null, record).execute(call);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse answer) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return (Map<String, Object>) answer.getData();
    }

    private List<String> auditIdsOfThePlanGate() {
        return record.sprint(SPRINT).orElseThrow().audits().stream().filter(audit -> audit.gate() == Audit.Gate.SPEC_PLAN).map(Audit::id).toList();
    }

    private static String shaOf(String path) throws IOException, NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(path))));
    }

    @Test
    @DisplayName("with an Import order in work an audits item with the phase B and gate SPEC_PLAN enters the sprint open with the audit under phase B, counted: phase B's plan is approved, the sprint's plan stays locked")
    void anAuditOfAPhaseCountsAtOnceForThatPhase() throws IOException, NoSuchAlgorithmException {
        importOrderInWork();

        Map<String, Object> data = dataOf(found("SPEC_PLAN", "B", "B"));
        ProjectRecord.Sprint sprint = record.sprint(SPRINT).orElseThrow();
        boolean approved = record.approvePlan(Channel.HOST, SPRINT, "B").applied();

        assertAll(
            () -> assertEquals("open", data.get("standing")),
            () -> assertEquals(List.of("SPEC_PLAN:phase:B#1"), auditIdsOfThePlanGate()),
            () -> assertTrue(approved, "phase B's plan can be approved at once"),
            () -> assertTrue(sprint.lockOn(AuditStep.plan(), shaOf(sprint.documents().plan())).isPresent(), "the sprint's own plan stays locked"));
    }

    @Test
    @DisplayName("the same call without a phase on the item stays as it was: the audit counts for the sprint's plan, phase B stays locked")
    void anAuditWithoutAPhaseCountsForTheSprintsPlan() throws IOException, NoSuchAlgorithmException {
        importOrderInWork();

        Map<String, Object> data = dataOf(found("SPEC_PLAN", null, "B"));
        ProjectRecord.Sprint sprint = record.sprint(SPRINT).orElseThrow();
        boolean approved = record.approvePlan(Channel.HOST, SPRINT, "B").applied();

        assertAll(
            () -> assertEquals("open", data.get("standing")),
            () -> assertEquals(List.of("SPEC_PLAN#1"), auditIdsOfThePlanGate()),
            () -> assertFalse(approved, "phase B's plan stays locked"),
            () -> assertTrue(sprint.lockOn(AuditStep.plan(), shaOf(sprint.documents().plan())).isEmpty(), "the sprint's own plan is not locked"));
    }

    @Test
    @DisplayName("an item with a phase and the gate RAW_SPEC is refused with the sentence of phaseWithOtherGateRefusal, and nothing is entered")
    void aPhaseWithAnotherGateIsRefused() throws IOException {
        importOrderInWork();

        ToolResponse answer = found("RAW_SPEC", "B", "B");

        assertAll(
            () -> assertFalse(answer.isSuccess()),
            () -> assertTrue(String.valueOf(answer.getError()).contains(AuditStep.phaseWithOtherGateRefusal("sprint_found", "B", Audit.Gate.RAW_SPEC)),
                String.valueOf(answer.getError())),
            () -> assertTrue(record.sprint(SPRINT).isEmpty(), "nothing is entered"));
    }

    @Test
    @DisplayName("an item with a phase the sprint does not have is refused naming that phase, and nothing is entered")
    void aPhaseTheSprintDoesNotHaveIsRefused() throws IOException {
        importOrderInWork();

        ToolResponse answer = found("SPEC_PLAN", "Z", "B");

        assertAll(
            () -> assertFalse(answer.isSuccess()),
            () -> assertTrue(String.valueOf(answer.getError()).contains("Z"), String.valueOf(answer.getError())),
            () -> assertTrue(record.sprint(SPRINT).isEmpty(), "nothing is entered"));
    }

    @Test
    @DisplayName("with no Import order in work the same call as the first leaves the sprint found, the audit held under phase B and nothing counts")
    void withNoOrderTheAuditIsHeldAndNothingCounts() throws IOException {
        Map<String, Object> data = dataOf(found("SPEC_PLAN", "B", "B"));
        boolean approved = record.approvePlan(Channel.HOST, SPRINT, "B").applied();

        assertAll(
            () -> assertEquals("found", data.get("standing")),
            () -> assertEquals(List.of("SPEC_PLAN:phase:B#1"), auditIdsOfThePlanGate()),
            () -> assertFalse(approved, "an audit held unsigned does not count"));
    }
}
