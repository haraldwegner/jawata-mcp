package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.SprintFinding;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 F1: the {@code project} tool's action {@code sprint_found} takes one more optional argument, {@code findings}, the object with the
 * absolute paths {@code ledger} and {@code stages} of the sprint's findings ledger. Under his Import order in work the call reads the ledger's
 * findings into the sprint, so the Import needs no second command.
 */
class SprintFoundFindingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private String file(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    @Test
    @DisplayName("sprint_found with findings {ledger, stages} under an Import order in work answers success and the sprint holds the ledger's open finding")
    void theFindingsArgumentReadsTheLedgerInUnderTheImportOrder() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the order was handed on, so it is in work");
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", "28q");
        call.putObject("documents").put("spec", file("spec.md", "the spec"));
        call.withArray("stages").addObject().put("id", "1.1").put("title", "First").put("origin", "from the plan").put("releaseAdvice", "no");
        call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", file("spec-signoff.md", "signed")).put("date", "2026-12-20")
            .put("words", "Harald: signed");
        call.putObject("findings")
            .put("ledger", file("ledger.tsv", "id\traisedAt\tsource\tstate\treason\tclosedByTest\thome\tfinding\n"
                + "L1\t2026-12-20\ttester\topen\t\t\tHOME-A\tthe button does nothing\n"))
            .put("stages", file("stages.tsv", "HOME-A\t1.1\n"));

        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);

        List<SprintFinding> findings = record.sprint("28q").orElseThrow().findings();
        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(1, findings.size(), String.valueOf(findings)),
            () -> assertEquals("the button does nothing", findings.get(0).text()),
            () -> assertEquals("1.1", findings.get(0).home()),
            () -> assertEquals(SprintFinding.State.OPEN, findings.get(0).state()));
    }
}
