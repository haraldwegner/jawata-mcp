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
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.FoundSignOff;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.3 F1 (spec D5 (f) and D7 (a) step 5): his Import also reads in the open findings, with no second command. A found sprint is given the
 * two files of its findings ledger ({@code holdFindingsOf}), and when the Import order takes the sprint open ({@code importedByOrder}) the
 * ledger's findings enter the sprint as {@code readInFindings} would enter them, once. A ledger that cannot be read does not refuse the Import:
 * its path joins the sprint's unread documents.
 */
class ImportReadsInTheFindingsTest {

    private static final Instant AT = Instant.parse("2026-12-29T11:00:00Z");
    private static final String HEADER = "id\traisedAt\tsource\tstate\treason\tclosedByTest\thome\tfinding\n";

    @TempDir
    Path scratch;

    private ProjectRecord record;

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
    void aRecordKeptInAFile() {
        record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null, new FixedClock());
    }

    private void anImportOrderInWork() {
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the order was handed on, so it is in work");
    }

    private String file(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    /** A ledger of one row: an open finding under the home text {@code HOME-A}. */
    private String ledgerWith(String name, String finding) throws IOException {
        return file(name, HEADER + "L1\t2026-12-20\ttester\topen\t\t\tHOME-A\t" + finding + "\n");
    }

    /** A stages file that gives the home text {@code HOME-A} the stage {@code 1.1}. */
    private String stages(String name) throws IOException {
        return file(name, "HOME-A\t1.1\n");
    }

    /** Enters a sprint as found, as sprint_found does: its spec, one stage 1.1, one sign-off line. */
    private Answer found(String name) throws IOException {
        Documents documents = new Documents("", "", file(name + "-spec.md", "the spec of " + name), "", "");
        List<FoundStage> stages = List.of(new FoundStage("1.1", "", "First", "from the plan", "", false, "", List.of(), ""));
        List<FoundSignOff> signOffs = List.of(new FoundSignOff(DocumentStep.SPEC, file(name + "-signoff.md", "signed"), "2026-12-20", "Harald: signed"));
        return record.found(name, documents, stages, List.of(), signOffs, null, List.of(), List.of(), List.of());
    }

    /** The whole Import of one sprint as the tool does it: found, the ledger files held, then taken open by the order. */
    private void imported(String name, String ledgerPath, String stagesPath) throws IOException {
        assertTrue(found(name).applied(), "CONTROL: the sprint was found");
        Answer held = record.holdFindingsOf(name, ledgerPath, stagesPath);
        assertTrue(held.applied(), "CONTROL: the ledger files were held: " + held.reason());
        Answer taken = record.importedByOrder(name);
        assertTrue(taken.applied(), "CONTROL: the sprint was imported by the order: " + taken.reason());
    }

    @Test
    @DisplayName("(a) a sprint found with its ledger and stages files and imported by the order holds the ledger's open finding: id f1, state OPEN, its text and the stage of its home")
    void theLedgersOpenFindingEntersTheSprint() throws IOException {
        anImportOrderInWork();

        imported("28q", ledgerWith("ledger.tsv", "the button does nothing"), stages("stages.tsv"));

        List<SprintFinding> findings = record.sprint("28q").orElseThrow().findings();
        assertAll(
            () -> assertEquals(1, findings.size(), String.valueOf(findings)),
            () -> assertEquals("f1", findings.get(0).id()),
            () -> assertEquals(SprintFinding.State.OPEN, findings.get(0).state()),
            () -> assertEquals("the button does nothing", findings.get(0).text()),
            () -> assertEquals("1.1", findings.get(0).home()),
            () -> assertEquals("ledger", findings.get(0).sourceKind()),
            () -> assertEquals("imported", findings.get(0).history().get(0).what()));
    }

    @Test
    @DisplayName("(c) the Import is a fresh start: a finding of the old record is gone after the reset, and the sprint holds only the finding of its ledger")
    void aFindingOfTheOldRecordIsGone() throws IOException {
        Sprint old = record.addSprint("old");
        assertTrue(old.addStage("1.1", "", "the old stage", "from the plan", "", false, ""), "CONTROL: the stage was added");
        assertTrue(record.enterFinding(Channel.BRAIN, "old", "1.1", "tester", "audit", "the old finding").applied(), "CONTROL: the old finding was entered");
        anImportOrderInWork();

        imported("28q", ledgerWith("ledger.tsv", "the ledger's finding"), stages("stages.tsv"));

        List<SprintFinding> findings = record.sprint("28q").orElseThrow().findings();
        assertAll(
            () -> assertTrue(record.sprint("old").isEmpty(), "the old sprint survived the fresh start"),
            () -> assertEquals(1, findings.size(), String.valueOf(findings)),
            () -> assertEquals("the ledger's finding", findings.get(0).text()),
            () -> assertFalse(findings.toString().contains("the old finding"), findings.toString()));
    }

    @Test
    @DisplayName("(d) a ledger path that does not exist leaves the sprint imported with no finding, and the path is among the sprint's unread documents")
    void aLedgerThatCannotBeReadDoesNotRefuseTheImport() throws IOException {
        anImportOrderInWork();
        String missing = scratch.resolve("no-such-ledger.tsv").toString();

        imported("28q", missing, stages("stages.tsv"));

        Sprint sprint = record.sprint("28q").orElseThrow();
        assertAll(
            () -> assertEquals(Sprint.Standing.OPEN, sprint.standing()),
            () -> assertEquals(List.of(), sprint.findings()),
            () -> assertTrue(sprint.unread().contains(missing), "the unread documents are " + sprint.unread()));
    }

    @Test
    @DisplayName("(e) a second sprint found with its own ledger holds its own findings, not the first sprint's")
    void eachSprintHoldsItsOwnLedgersFindings() throws IOException {
        anImportOrderInWork();

        imported("28q", ledgerWith("ledger-q.tsv", "finding of q"), stages("stages-q.tsv"));
        imported("28r", ledgerWith("ledger-r.tsv", "finding of r"), stages("stages-r.tsv"));

        List<SprintFinding> ofQ = record.sprint("28q").orElseThrow().findings();
        List<SprintFinding> ofR = record.sprint("28r").orElseThrow().findings();
        assertAll(
            () -> assertEquals(1, ofQ.size(), String.valueOf(ofQ)),
            () -> assertEquals("finding of q", ofQ.get(0).text()),
            () -> assertEquals(1, ofR.size(), String.valueOf(ofR)),
            () -> assertEquals("finding of r", ofR.get(0).text()));
    }

    @Test
    @DisplayName("(f) holding the ledger files of an unknown sprint, and of a sprint that is not FOUND, is refused with a sentence that names the sprint")
    void theLedgerFilesAreHeldOnlyForAFoundSprint() throws IOException {
        anImportOrderInWork();
        imported("28q", ledgerWith("ledger.tsv", "the button does nothing"), stages("stages.tsv"));

        Answer unknown = record.holdFindingsOf("nope", scratch.resolve("ledger.tsv").toString(), scratch.resolve("stages.tsv").toString());
        Answer notFound = record.holdFindingsOf("28q", scratch.resolve("ledger.tsv").toString(), scratch.resolve("stages.tsv").toString());

        assertAll(
            () -> assertFalse(unknown.applied(), "the files of an unknown sprint were held"),
            () -> assertTrue(unknown.reason().contains("no sprint nope"), unknown.reason()),
            () -> assertFalse(notFound.applied(), "the files of a sprint that is open were held"),
            () -> assertTrue(notFound.reason().contains("28q") && notFound.reason().contains("FOUND"), notFound.reason()));
    }
}
