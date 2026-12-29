package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 1.3 part B1: the whole project record is kept in one stable, atomically written json file and restored from it. */
class ProjectRecordFileTest {

    @TempDir
    Path folder;

    private static PlannedStep checked(String title) {
        return new PlannedStep(title, "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false);
    }

    /** Everything the record holds, in words, so two records can be compared without an equals. */
    private static String describe(ProjectRecord record) {
        StringBuilder text = new StringBuilder();
        for (Sprint sprint : record.sprints()) {
            text.append("sprint ").append(sprint.name()).append('\n');
            for (DocumentStep phase : DocumentStep.values()) {
                text.append(" phase ").append(phase).append(' ').append(sprint.documentStep(phase)).append('\n');
            }
            for (Stage stage : sprint.stages()) {
                text.append(" stage ").append(stage.id()).append('|').append(stage.title()).append('|').append(stage.origin()).append('|')
                    .append(stage.checkpoint()).append('|').append(stage.order()).append('|').append(stage.releaseAdvice()).append('|')
                    .append(stage.releaseChoice()).append('|').append(stage.toDo()).append('|').append(stage.getsRelease()).append('|')
                    .append(record.plansUnder(sprint.name(), stage.id())).append('\n');
            }
            text.append(" release ").append(sprint.releaseStages()).append('\n').append(" removed ").append(sprint.removed()).append('\n');
        }
        return text.append("loose ").append(record.notAttached()).append('\n').toString();
    }

    @Test
    @DisplayName("a record saved to its file and read back holds the same sprints, stages in order, marks, release choices, release stages and attached plans")
    void aSavedRecordIsRestoredEqual() {
        Path file = folder.resolve("plans").resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28i");
        sprint.setDocumentStep(DocumentStep.SPEC, "spec.md", DocumentStepState.DONE);
        sprint.addStage("1.1", "", "First", "from the plan", "cp1", true, "");
        sprint.addStage("1.3", "1.1", "Third", "his words", "", false, "");
        sprint.addStage("1.2", "1.1", "Second", "F-1,F-2", "", false, "");
        sprint.addStage("9", "", "Gone", "nobody", "", false, "");
        sprint.mark(Channel.HOST, "1.2");
        sprint.chooseRelease(Channel.HOST, "1.3", true);
        sprint.chooseRelease(Channel.HOST, "1.1", false);
        sprint.removeStage(Channel.HOST, "9");
        first.addSprint("28j");
        PlanId attached = first.ledger().openSprint("attached", "1.2", List.of(checked("A")));
        assertTrue(first.attach(attached, "28i", "1.2"));
        first.ledger().openSprint("loose", "", List.of(checked("B")));

        ProjectRecord second = ProjectRecord.keptInFile(file, null);

        assertTrue(describe(first).contains("stage 1.2|Second"), describe(first));
        assertEquals(describe(first), describe(second));
        assertEquals(List.of(attached), second.plansUnder("28i", "1.2"));
        assertEquals(1, second.notAttached().size());
    }

    @Test
    @DisplayName("two saves of one state are byte-equal, and marking one stage changes only the lines of that stage's mark")
    void theFileIsStable() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("a", "", "A", "from the plan", "", false, "");
        sprint.addStage("b", "a", "B", "from the plan", "", false, "");
        record.ledger().openSprint("plan", "b", List.of(checked("A")));
        byte[] once = Files.readAllBytes(file);

        sprint.setDocumentStep(DocumentStep.SPEC, "", DocumentStepState.NOT_STARTED);
        byte[] twice = Files.readAllBytes(file);
        sprint.mark(Channel.HOST, "b");
        com.fasterxml.jackson.databind.ObjectMapper reader = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.function.Function<byte[], String> withoutHistory = bytes -> {
            try {
                com.fasterxml.jackson.databind.JsonNode root = reader.readTree(bytes);
                ((com.fasterxml.jackson.databind.node.ObjectNode) root).remove("history");
                return reader.writerWithDefaultPrettyPrinter().writeValueAsString(root);
            } catch (IOException unreadable) {
                throw new java.io.UncheckedIOException(unreadable);
            }
        };
        List<String> before = List.of(withoutHistory.apply(twice).split("\n"));
        List<String> after = List.of(withoutHistory.apply(Files.readAllBytes(file)).split("\n"));

        assertTrue(java.util.Arrays.equals(once, twice), "the same state is written to the same bytes");
        String written = new String(twice);
        assertTrue(written.indexOf("\"plans\"") >= 0 && written.indexOf("\"plans\"") < written.indexOf("\"sprints\""), "the keys are in sorted order");
        int head = 0;
        while (head < before.size() && head < after.size() && before.get(head).equals(after.get(head))) {
            head++;
        }
        int tail = 0;
        while (tail < before.size() - head && tail < after.size() - head
            && before.get(before.size() - 1 - tail).equals(after.get(after.size() - 1 - tail))) {
            tail++;
        }
        List<String> removed = new ArrayList<>(before.subList(head, before.size() - tail));
        List<String> added = new ArrayList<>(after.subList(head, after.size() - tail));
        assertFalse(added.isEmpty(), "the mark is in the file");
        assertTrue(removed.size() <= 1 && added.size() <= 2, removed + " became " + added);
        assertTrue(added.stream().allMatch(line -> line.contains("marked") || line.contains("\"at\"")), added.toString());
    }

    @Test
    @DisplayName("a save that cannot be written leaves the earlier file as it was and the record goes on in memory")
    void aFailedSaveLeavesTheEarlierFile() throws IOException {
        Path plans = Files.createDirectory(folder.resolve("plans"));
        Path file = plans.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        record.addSprint("28i");
        byte[] earlier = Files.readAllBytes(file);

        Path blocking = Files.createDirectory(plans.resolve("project-control.json.tmp"));
        Files.write(blocking.resolve("held.txt"), List.of("held"));
        record.addSprint("28j");

        assertTrue(java.util.Arrays.equals(earlier, Files.readAllBytes(file)), "the earlier file is as it was");
        assertTrue(record.sprint("28j").isPresent(), "the record keeps working in memory");
        try (java.util.stream.Stream<Path> entries = Files.list(plans)) {
            assertEquals(List.of("project-control.json", "project-control.json.tmp"),
                entries.map(entry -> entry.getFileName().toString()).sorted().collect(java.util.stream.Collectors.toList()),
                "nothing else is in the plans folder");
        }
        try (java.util.stream.Stream<Path> held = Files.list(blocking)) {
            assertEquals(List.of("held.txt"),
                held.map(entry -> entry.getFileName().toString()).collect(java.util.stream.Collectors.toList()),
                "the blocking folder still holds its one file");
        }
    }

    @Test
    @DisplayName("T1: the given release orders are saved in the file and restored from it, oldest first, with their stage binding and their state")
    void theGivenOrdersSurviveASaveAndARestoreWithTheirStageAndState() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "A", "from the plan", "", true, "");
        sprint.addStage("1.5", "1.4", "B", "from the plan", "", true, "");
        sprint.addStage("1.6", "1.5", "C", "from the plan", "", true, "");
        boolean first = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.parse("2026-12-12T10:00:00Z")).applied();
        boolean used = record.useReleaseOrder();
        boolean second = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.parse("2026-12-12T11:00:00Z")).applied();

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(first, "the first order was refused"),
            () -> assertTrue(used, "the first order was not used"),
            () -> assertTrue(second, "the second order was refused"),
            () -> assertEquals(2, restored.releaseOrders().size()),
            () -> assertEquals(record.releaseOrders(), restored.releaseOrders()),
            () -> assertEquals(org.jawata.mcp.learn.ReleaseOrder.State.USED, restored.releaseOrders().get(0).state()),
            () -> assertEquals(org.jawata.mcp.learn.ReleaseOrder.State.OPEN, restored.releaseOrders().get(1).state()),
            () -> assertEquals(org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, restored.releaseOrders().get(1).how()),
            () -> assertEquals("1.4", restored.releaseOrders().get(0).stage(), "the first order binds to the barrier, the first release stage"),
            () -> assertEquals("1.5", restored.releaseOrders().get(1).stage(), "the second order binds to the barrier then, the next release stage"),
            () -> assertTrue(restored.released("28i", "1.4"), "the used order of 1.4 releases it"),
            () -> assertTrue(restored.released("28i", "1.5"), "the open order of 1.5 releases it"),
            () -> assertFalse(restored.released("28i", "1.6"), "no order is bound to 1.6"));
    }

    @Test
    @DisplayName("E8: the instant a used order was used is written as ISO-8601 text and restored equal")
    void theInstantAnOrderWasUsedSurvivesASaveAndARestore() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        boolean opened = record.openReleaseOrder(Channel.HOST, "v9.9.9", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean used = record.useReleaseOrder();
        java.time.Instant usedAt = record.releaseOrder().orElseThrow().usedAt();

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        com.fasterxml.jackson.databind.JsonNode stored = new ObjectMapper().readTree(Files.readAllBytes(file)).path("orders").get(0).path("release");
        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(opened && used, "CONTROL: the order was not opened and used"),
            () -> org.junit.jupiter.api.Assertions.assertNotNull(usedAt, "using the order stamped no usedAt"),
            () -> assertEquals(String.valueOf(usedAt), stored.path("usedAt").asText("absent")),
            () -> assertEquals(usedAt, restored.releaseOrder().orElseThrow().usedAt()),
            () -> assertEquals(ReleaseOrder.State.USED, restored.releaseOrder().orElseThrow().state()));
    }

    @Test
    @DisplayName("E8: a record file with no usedAt field, which is every file written before, restores usedAt null and a used order stays used")
    void aFileWithoutUsedAtRestoresItNull() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        boolean opened = record.openReleaseOrder(Channel.HOST, "v9.9.9", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean used = record.useReleaseOrder();
        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.path("orders").get(0).path("release")).remove("usedAt");
        Files.write(file, json.writeValueAsBytes(root));

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(opened && used, "CONTROL: the order was not opened and used"),
            () -> assertFalse(Files.readString(file).contains("usedAt"), "CONTROL: the file still names usedAt"),
            () -> org.junit.jupiter.api.Assertions.assertNull(restored.releaseOrder().orElseThrow().usedAt()),
            () -> assertEquals(ReleaseOrder.State.USED, restored.releaseOrder().orElseThrow().state()));
    }

    @Test
    @DisplayName("T2: the commit a gate ended green on is kept in the open order across a save and a restore; a file written without the key restores an empty gateGreenAt")
    void theGreenGateFactSurvivesASaveAndARestore() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        boolean opened = record.openReleaseOrder(Channel.HOST, "v9.9.9", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean marked = record.gateWentGreen("/repos/a", "abc123");

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        for (com.fasterxml.jackson.databind.JsonNode order : root.path("orders")) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) order.path("release")).remove("gateGreenAt");
        }
        Path withoutTheKey = folder.resolve("without-the-key.json");
        Files.write(withoutTheKey, json.writeValueAsBytes(root));
        ProjectRecord plain = ProjectRecord.keptInFile(withoutTheKey, null);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(opened, "CONTROL: the order was not opened"),
            () -> assertTrue(marked, "the green gate was not taken by the open order"),
            () -> assertEquals("abc123", record.releaseOrder().orElseThrow().gateGreenAt()),
            () -> assertEquals("abc123", restored.releaseOrder().orElseThrow().gateGreenAt()),
            () -> assertEquals(ReleaseOrder.State.OPEN, restored.releaseOrder().orElseThrow().state()),
            () -> assertEquals(1, plain.releaseOrders().size(), "CONTROL: the file without the key lost the order"),
            () -> assertEquals("", plain.releaseOrder().orElseThrow().gateGreenAt()));
    }

    @Test
    @DisplayName("28i E2 (N3): the commit each repository's gate ended green on survives a save and a restore: the restored order is green for A at A's commit and for B at B's commit, and for no third folder")
    void theGreenGateFactOfEachRepositorySurvivesASaveAndARestore() throws IOException {
        Path file = folder.resolve("project-per-repository.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        boolean opened = record.openReleaseOrder(Channel.HOST, "v9.9.9", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        boolean markedA = record.gateWentGreen("/repos/a", "commit-a");
        boolean markedB = record.gateWentGreen("/repos/b", "commit-b");

        ReleaseOrder restored = ProjectRecord.keptInFile(file, null).releaseOrder().orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(opened, "CONTROL: the order was not opened"),
            () -> assertTrue(markedA && markedB, "CONTROL: a green gate was not taken by the open order"),
            () -> assertTrue(restored.greenAt("/repos/a", "commit-a"), "A is not green at its commit after a restore"),
            () -> assertTrue(restored.greenAt("/repos/b", "commit-b"), "B is not green at its commit after a restore"),
            () -> assertFalse(restored.greenAt("/repos/a", "commit-b"), "A is green at B's commit"),
            () -> assertFalse(restored.greenAt("/repos/c", "commit-a"), "a third folder is green at A's commit"),
            () -> assertFalse(restored.greenAt("/repos/c", "commit-c"), "a third folder is green"));
    }

    @Test
    @DisplayName("P3 (11): a file that stores IN_PROGRESS for a phase, as an older engine wrote it, restores the phase worked out from its document; a stored DONE restores DONE")
    void aStoredInProgressIsWorkedOutFromTheDocumentOnRestore() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("28j", folder.resolve("plans"), null);
        Files.writeString(Path.of(sprint.documents().plan()), "# Sprint 28j - plan\nthe stages\n");
        boolean signed = record.signOff(Channel.HOST, "28j", DocumentStep.BRAINSTORM).applied();
        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        com.fasterxml.jackson.databind.node.ObjectNode phases = (com.fasterxml.jackson.databind.node.ObjectNode) root.path("sprints").get(0).path("documentSteps");
        ((com.fasterxml.jackson.databind.node.ObjectNode) phases.path("SPEC")).put("state", "IN_PROGRESS");
        ((com.fasterxml.jackson.databind.node.ObjectNode) phases.path("PLAN")).put("state", "IN_PROGRESS");
        ((com.fasterxml.jackson.databind.node.ObjectNode) phases.path("AUDIT")).put("document", "audit.md").put("state", "IN_PROGRESS");
        Files.write(file, json.writeValueAsBytes(root));

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28j").orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(signed, "CONTROL: the brainstorm was not signed off"),
            () -> assertTrue(Files.readString(file).contains("IN_PROGRESS"), "CONTROL: the file does not hold IN_PROGRESS"),
            () -> assertEquals(DocumentStepState.NOT_STARTED, back.documentStep(DocumentStep.SPEC).state(), "a template spec stored IN_PROGRESS"),
            () -> assertEquals(DocumentStepState.IN_PROGRESS, back.documentStep(DocumentStep.PLAN).state(), "an edited plan"),
            () -> assertEquals(DocumentStepState.DONE, back.documentStep(DocumentStep.BRAINSTORM).state(), "a stored DONE"),
            () -> assertEquals(DocumentStepState.NOT_STARTED, back.documentStep(DocumentStep.AUDIT).state(), "a stored IN_PROGRESS of the AUDIT phase is ignored on reading"));
    }

    @Test
    @DisplayName("T1: a file that holds the old releaseOrders array restores no order for any stage and no exception, and the rest of the record is restored")
    void aFileWithTheOldReleaseOrdersArrayRestoresNoOrderForAnyStage() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "A", "from the plan", "", true, "");
        sprint.addStage("1.5", "1.4", "B", "from the plan", "", true, "");
        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        com.fasterxml.jackson.databind.node.ArrayNode old = root.putArray("releaseOrders");
        old.addObject().put("sprint", "28i").put("stage", "1.4").put("channel", "HOST").put("at", "2026-12-11T10:15:30Z");
        old.addObject().put("sprint", "28i").put("stage", "1.5").put("channel", "HOST").put("at", "2026-12-11T10:16:30Z");
        Files.write(file, json.writeValueAsBytes(root));

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertFalse(restored.released("28i", "1.4"), "an old order of 1.4 released it"),
            () -> assertFalse(restored.released("28i", "1.5"), "an old order of 1.5 released it"),
            () -> assertTrue(restored.releaseOrder().isEmpty(), "an old order was restored as the held order"),
            () -> assertTrue(restored.releaseOrders().isEmpty(), "an old order was restored as a given order"),
            () -> assertEquals(2, restored.sprint("28i").orElseThrow().stages().size(), "the sprints were not restored"));
    }

    @Test
    @DisplayName("P4b: a hired audit written through auditHireEnded survives a save and a reload with every field equal")
    void aHiredAuditSurvivesASaveAndAReload() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28k", Files.createDirectory(folder.resolve("plans")), null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec");
        first.auditHireEnded("hire-7", "spec-auditor", new AuditOrder("28k", Audit.Gate.RAW_SPEC, ""), "Fine.\nVERDICT: SIGN-OFF\n");
        Audit written = sprint.audits().get(0);

        ProjectRecord second = ProjectRecord.keptInFile(file, null);
        List<Audit> read = second.sprint("28k").orElseThrow().audits();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(1, read.size(), "one audit was written"),
            () -> assertEquals(written.id(), read.get(0).id()),
            () -> assertEquals(Audit.Gate.RAW_SPEC, read.get(0).gate()),
            () -> assertEquals("", read.get(0).checkpoint()),
            () -> assertEquals(1, read.get(0).round()),
            () -> assertEquals(Audit.Verdict.SIGN_OFF, read.get(0).verdict()),
            () -> assertEquals(written.baselineSha(), read.get(0).baselineSha()),
            () -> assertEquals(written.auditedSha(), read.get(0).auditedSha()),
            () -> assertFalse(written.auditedSha().isEmpty(), "the spec was audited"),
            () -> assertEquals(written.at(), read.get(0).at()),
            () -> assertEquals(new Audit.Hired("hire-7"), read.get(0).source()),
            () -> assertEquals(written, read.get(0)));
    }

    @Test
    @DisplayName("P4b: an imported audit with signedAt null survives with signedAt null, and one with signedAt set survives with it")
    void anImportedAuditSurvivesWithItsSignature() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28k");
        java.time.Instant at = java.time.Instant.parse("2026-12-01T10:00:00Z");
        java.time.Instant signed = java.time.Instant.parse("2026-12-02T11:30:00Z");
        sprint.recordAudit(new Audit("RAW_SPEC#1", Audit.Gate.RAW_SPEC, "", 1, Audit.Verdict.REFUSE, "b1", "a1", at,
            new Audit.Imported("audits/one.md", "sha-one", null)));
        sprint.recordAudit(new Audit("RAW_SPEC#2", Audit.Gate.RAW_SPEC, "", 2, Audit.Verdict.SIGN_OFF, "b2", "a2", at,
            new Audit.Imported("audits/two.md", "sha-two", signed)));
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, "", DocumentStepState.NOT_STARTED);

        List<Audit> read = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow().audits();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(2, read.size()),
            () -> assertEquals(new Audit.Imported("audits/one.md", "sha-one", null), read.get(0).source(), "unsigned stays unsigned"),
            () -> assertEquals(new Audit.Imported("audits/two.md", "sha-two", signed), read.get(1).source(), "signed keeps its time"),
            () -> assertEquals(sprint.audits(), read));
    }

    @Test
    @DisplayName("P4b: several audits of one sprint (two gates, two rounds) survive in order and auditFor answers the same after the reload")
    void severalAuditsSurviveInOrder() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28k");
        java.time.Instant at = java.time.Instant.parse("2026-12-01T10:00:00Z");
        sprint.recordAudit(new Audit("RAW_SPEC#1", Audit.Gate.RAW_SPEC, "", 1, Audit.Verdict.REFUSE, "b1", "a1", at, new Audit.Hired("h1")));
        sprint.recordAudit(new Audit("SPEC_PLAN#1", Audit.Gate.SPEC_PLAN, "", 1, Audit.Verdict.NONE, "b2", "a2", at.plusSeconds(1), new Audit.Hired("h2")));
        sprint.recordAudit(new Audit("RAW_SPEC#2", Audit.Gate.RAW_SPEC, "", 2, Audit.Verdict.SIGN_OFF, "b3", "a3", at.plusSeconds(2),
            new Audit.Imported("audits/raw.md", "sha-raw", at.plusSeconds(3))));
        sprint.recordAudit(new Audit("SPEC_PLAN#2", Audit.Gate.SPEC_PLAN, "", 2, Audit.Verdict.SIGN_OFF, "b4", "a4", at.plusSeconds(4), new Audit.Hired("h4")));
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, "", DocumentStepState.NOT_STARTED);

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(sprint.audits(), back.audits(), "the same four, in the order recorded"),
            () -> assertEquals(List.of("RAW_SPEC#1", "SPEC_PLAN#1", "RAW_SPEC#2", "SPEC_PLAN#2"), back.audits().stream().map(Audit::id).toList()),
            () -> assertEquals(sprint.auditFor(Audit.Gate.RAW_SPEC, ""), back.auditFor(Audit.Gate.RAW_SPEC, "")),
            () -> assertEquals(sprint.auditFor(Audit.Gate.SPEC_PLAN, ""), back.auditFor(Audit.Gate.SPEC_PLAN, "")),
            () -> assertEquals(java.util.Optional.empty(), back.auditFor(Audit.Gate.CHECKPOINT, "C1")));
    }

    @Test
    @DisplayName("P4b: a file whose sprint object has no audits key reads as no audits and the record still loads")
    void aFileWithNoAuditsKeyReadsAsNoAudits() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28k");
        sprint.recordAudit(new Audit("RAW_SPEC#1", Audit.Gate.RAW_SPEC, "", 1, Audit.Verdict.SIGN_OFF, "b", "a", java.time.Instant.parse("2026-12-01T10:00:00Z"),
            new Audit.Hired("h1")));
        sprint.addStage("1.1", "", "First", "from the plan", "", false, "");
        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        assertTrue(root.path("sprints").get(0).has("audits"), "the writer writes the key for every sprint");
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.path("sprints").get(0)).remove("audits");
        Files.write(file, json.writeValueAsBytes(root));

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(restored.sprint("28k").orElseThrow().audits().isEmpty(), "no key reads as no audits"),
            () -> assertEquals(1, restored.sprint("28k").orElseThrow().stages().size(), "the rest of the record still loads"),
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"));
    }

    @Test
    @DisplayName("P4b: the AUDIT phase worked out as done before the save is done after the reload, the spec file unchanged")
    void aDoneAuditStepIsDoneAfterTheReload() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = first.addSprint("28k", Files.createDirectory(folder.resolve("plans")), null);
        Files.writeString(Path.of(sprint.documents().spec()), "the spec");
        first.auditHireEnded("hire-7", "spec-auditor", new AuditOrder("28k", Audit.Gate.RAW_SPEC, ""), "VERDICT: SIGN-OFF\n");
        assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.AUDIT).state(), "done before the save");

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        assertEquals(DocumentStepState.DONE, back.documentStep(DocumentStep.AUDIT).state());
    }

    @Test
    @DisplayName("P4b: a file whose AUDIT phase entry says DONE, with no audits, reads as not started for AUDIT")
    void aStoredDoneOfAuditWithNoAuditsIsNotStarted() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.addSprint("28k").setDocumentStep(DocumentStep.AUDIT, "audit.md", DocumentStepState.NOT_STARTED);
        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.path("sprints").get(0).path("documentSteps").path("AUDIT")).put("state", "DONE");
        Files.write(file, json.writeValueAsBytes(root));

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        assertEquals(new ProjectRecord.DocumentStepEntry("audit.md", DocumentStepState.NOT_STARTED), back.documentStep(DocumentStep.AUDIT));
    }

    // ---- P5b: the unread names and the imported sign-offs of a found or imported sprint are kept in the file

    private String written(String name, String text) throws IOException {
        Path directory = Files.createDirectories(folder.resolve("found"));
        Path path = directory.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    /** A record kept in {@code file} that found sprint 28k: two unread names, a SPEC sign-off file and one audit file. */
    private ProjectRecord keptWithAFoundSprint(Path file) throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        String signoff = written("spec-signoff.md", "signed by him");
        String audit = written("a1.md", "VERDICT: SIGN-OFF");
        ProjectRecord.Answer answer = record.found("28k", ProjectRecord.Documents.none(),
            List.of(new ProjectRecord.FoundStage("1.1", "", "title 1.1", "found", "", false, "", List.of())),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)),
            List.of(new ProjectRecord.FoundSignOff(DocumentStep.SPEC, signoff)), List.of("notes.txt", "scratch.md"), null, null, null);
        assertTrue(answer.applied(), answer.reason());
        return record;
    }

    /** As keptWithAFoundSprint, but the Import order is handed on first, so the reset does not take the found sprint. */
    private ProjectRecord keptWithTheImportOrderThenAFoundSprint(Path file) throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        ImportOrderInWork.importOrderInWork(record);
        String signoff = written("spec-signoff.md", "signed by him");
        String audit = written("a1.md", "VERDICT: SIGN-OFF");
        ProjectRecord.Answer answer = record.found("28k", ProjectRecord.Documents.none(),
            List.of(new ProjectRecord.FoundStage("1.1", "", "title 1.1", "found", "", false, "", List.of())),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)),
            List.of(new ProjectRecord.FoundSignOff(DocumentStep.SPEC, signoff)), List.of("notes.txt", "scratch.md"), null, null, null);
        assertTrue(answer.applied(), answer.reason());
        return record;
    }

    @Test
    @DisplayName("P5b: a found sprint read back from its file is still FOUND and holds its two unread names in order, its imported sign-off and its unsigned imported audit")
    void aFoundSprintKeepsItsUnreadAndItsImportedSignOffsInTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        Sprint held = keptWithAFoundSprint(file).sprint("28k").orElseThrow();
        assertEquals(1, held.importedSignOffs().size(), "the sprint held a sign-off before the save");
        assertEquals(DocumentStep.SPEC, held.importedSignOffs().get(0).step());

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(Sprint.Standing.FOUND, back.standing()),
            () -> assertEquals(List.of("notes.txt", "scratch.md"), back.unread()),
            () -> assertEquals(held.importedSignOffs(), back.importedSignOffs(), "phase, file and file sha of the sign-off"),
            () -> assertEquals(1, back.audits().size()),
            () -> assertFalse(back.audits().get(0).counts(), "the imported audit is still unsigned"),
            () -> assertEquals(null, ((Audit.Imported) back.audits().get(0).source()).signedAt()));
    }

    @Test
    @DisplayName("P5b: after importedByOrder (his Import order in work) and a re-read the sprint is OPEN, its audit counts, SPEC is DONE, and the unread names and imported sign-offs are still held")
    void anImportedAndSignedSprintKeepsItsUnreadAndItsImportedSignOffsInTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = keptWithTheImportOrderThenAFoundSprint(file);
        Sprint held = first.sprint("28k").orElseThrow();
        assertTrue(first.importedByOrder("28k").applied());
        List<ProjectRecord.ImportedSignOff> signOffs = held.importedSignOffs();

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(Sprint.Standing.OPEN, back.standing()),
            () -> assertEquals(1, back.audits().size()),
            () -> assertTrue(back.audits().get(0).counts(), "the imported audit is signed and counts"),
            () -> assertEquals(DocumentStepState.DONE, back.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(1, signOffs.size()),
            () -> assertEquals(signOffs, back.importedSignOffs()),
            () -> assertEquals(List.of("notes.txt", "scratch.md"), back.unread()));
    }

    @Test
    @DisplayName("arch-2: a found sprint's specSignedOn and additions, entered by found and refreshRawAdditions, are written to the file and read back")
    void aFoundSprintKeepsItsSpecSignedOnAndItsAdditionsInTheFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        String raw = written("raw.md", "# Raw\n## Appendix B\n### 2026-12-09, before\n### 2026-12-11, after one\n### 2026-12-12, after two\n");
        String spec = written("spec.md", "> **STATUS: signed 2026-12-10 at GATE 1.**\n");
        ProjectRecord.Answer answer = record.found("28k", new ProjectRecord.Documents(raw, "", spec, "", ""), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of());
        assertTrue(answer.applied(), answer.reason());
        record.giveOrder(Channel.HOST, "REFRESH", "");
        Sprint held = record.sprint("28k").orElseThrow();
        assertEquals(java.time.LocalDate.parse("2026-12-10"), held.specSignedOn().orElseThrow(), "specSignedOn before the save");
        assertEquals(2, held.additions(), "additions before the save");

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals(java.time.LocalDate.parse("2026-12-10"), back.specSignedOn().orElseThrow(), "specSignedOn read back"),
            () -> assertEquals(2, back.additions(), "additions read back"));
    }

    @Test
    @DisplayName("P5b: an older file whose sprints have neither key reads as OPEN with no unread names, no imported sign-offs and no audits")
    void anOlderFileWithNeitherKeyReadsAsOpenWithNothingHeld() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, """
            {"sprints":[
              {"name":"old-a","phases":{"SPEC":{"document":"spec.md","state":"NOT_STARTED"}},
               "stages":[{"id":"1.1","title":"First","origin":"from the plan","checkpoint":"","order":1,"releaseAdvice":false,
                          "toDo":{"marked":false},"plans":[]}]},
              {"name":"old-b","standing":"OPEN","phases":{},"stages":[]}
            ]}
            """);

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        for (String name : List.of("old-a", "old-b")) {
            Sprint sprint = restored.sprint(name).orElseThrow();
            org.junit.jupiter.api.Assertions.assertAll(name,
                () -> assertEquals(Sprint.Standing.OPEN, sprint.standing()),
                () -> assertEquals(List.of(), sprint.unread()),
                () -> assertEquals(List.of(), sprint.importedSignOffs()),
                () -> assertEquals(List.of(), sprint.audits()));
        }
        assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside");
    }

    @Test
    @DisplayName("P5b: a stored sign-off row with an unknown phase name fails the read strictly: the file is moved aside and the new record is empty")
    void aSignOffRowWithAnUnknownDocumentStepMovesTheFileAside() throws IOException {
        Path file = folder.resolve("project-control.json");
        keptWithAFoundSprint(file);
        ObjectMapper json = new ObjectMapper();
        com.fasterxml.jackson.databind.node.ObjectNode root = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(Files.readAllBytes(file));
        com.fasterxml.jackson.databind.JsonNode rows = root.path("sprints").get(0).path("importedSignOffs");
        assertEquals(1, rows.size(), "the writer wrote the sign-off row");
        ((com.fasterxml.jackson.databind.node.ObjectNode) rows.get(0)).put("documentStep", "NO_SUCH_STEP");
        Files.write(file, json.writeValueAsBytes(root));

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was moved aside"),
            () -> assertTrue(restored.sprint("28k").map(sprint -> sprint.importedSignOffs().isEmpty()).orElse(true),
                "the record starts as far as it got: no sign-off of the bad stored list is held"));
    }

    @Test
    @DisplayName("P5b: a file written twice with no change between is byte-equal, the new arrays do not make the writer unstable")
    void aFileWrittenTwiceWithNoChangeBetweenIsByteEqual() throws IOException {
        Path file = folder.resolve("project-control.json");
        keptWithAFoundSprint(file);
        byte[] first = Files.readAllBytes(file);

        ProjectRecord.keptInFile(file, null);
        byte[] second = Files.readAllBytes(file);
        ProjectRecord.keptInFile(file, null);
        byte[] third = Files.readAllBytes(file);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(new String(first, java.nio.charset.StandardCharsets.UTF_8).contains("notes.txt"), "the file holds the unread names"),
            () -> assertTrue(java.util.Arrays.equals(first, second), "the first re-read and save changed the bytes"),
            () -> assertTrue(java.util.Arrays.equals(second, third), "the second re-read and save changed the bytes"));
    }
}
