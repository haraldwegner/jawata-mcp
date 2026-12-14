package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.DecisionOwners;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2e W17 (D13 item 6: every signed decision has an owner in the plan before building starts). The project tool's read action
 * {@code unowned_decisions} reads a sprint's spec and plan and lists the decisions of the spec no line of the plan names.
 */
class ProjectToolUnownedDecisionsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String SPEC = """
        # The sprint's spec

        **D1 A chief engineer can hire.** His words: *"Find why the file stays frozen."*
        More of the first decision, which also mentions D2 in passing.

        **D2 One server, the only path.** His words: *"Make one server the only path."*

        **D6a Stage 2a, step 0a — the window does not freeze on open.** Added later.

        **D13 Stage 2e — the team wastes less: it reads only what a change needs (CR-8,
        2026-12-12).**

        Not a decision: D99 is only mentioned here, and **bold text** that opens no decision.
        """;

    private static final String PLAN = """
        # The sprint's plan

        ## Stage 1 (D1)
        - step 1.1: the chief engineer hires (D1)
        - step 1.2: the ids D130 and XD2 and D6ab name no decision of the spec
        ## Stage 2e, D13 item 6
        - W17 names D13 again
        """;

    private Path folder;

    @BeforeEach
    void theSprintsTwoDocuments() throws Exception {
        folder = Files.createTempDirectory("jawata-unowned-decisions-");
        Files.writeString(folder.resolve("spec.md"), SPEC);
        Files.writeString(folder.resolve("plan.md"), PLAN);
    }

    @AfterEach
    void removeTheDocuments() throws Exception {
        try (var walk = Files.walk(folder)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private ToolResponse asked(String spec, String plan) {
        return new ProjectTool(() -> null, null, ProjectRecord.inMemory()).execute(JSON.createObjectNode().put("action", "unowned_decisions")
            .put("spec", spec).put("plan", plan));
    }

    @Test
    @DisplayName("2e W17: the project tool lists the decisions of a spec that no line of the plan names; a decision is named only by its own id as a word, and a decision another decision's text mentions is not thereby owned")
    @SuppressWarnings("unchecked")
    void theDecisionsNoLineOfThePlanNamesAreListed() {
        ToolResponse answer = asked(folder.resolve("spec.md").toString(), folder.resolve("plan.md").toString());
        Map<String, Object> data = answer.isSuccess() ? (Map<String, Object>) answer.getData() : Map.of();
        List<Map<String, Object>> decisions = (List<Map<String, Object>>) data.getOrDefault("decisions", List.of());

        assertAll(
            () -> assertTrue(answer.isSuccess(), "the action was refused: " + answer.getError()),
            () -> assertEquals(List.of("D1", "D2", "D6a", "D13"), decisions.stream().map(row -> row.get("id")).toList(),
                "the decisions read from the spec are not its four, in its order: " + decisions),
            () -> assertEquals(List.of("D2", "D6a"), data.get("unowned"), "the decisions no line of the plan names: " + data),
            () -> assertEquals("One server, the only path", decisions.size() > 1 ? decisions.get(1).get("title") : "", "a decision's title is not its opening words"),
            () -> assertEquals(List.of(3, 4), decisions.isEmpty() ? List.of() : decisions.get(0).get("planLines"), "the plan's lines that name D1: " + decisions),
            () -> assertEquals(2, decisions.size() > 3 ? decisions.get(3).get("named") : -1, "how many lines of the plan name D13: " + decisions),
            () -> assertTrue(String.valueOf(data.get("summary")).contains("2 of 4"), "the summary does not say how many are unowned: " + data.get("summary")));
    }

    @Test
    @DisplayName("2e W17: a spec or plan that cannot be read is said, never answered as a plan that owns everything; a spec with no decision is said too")
    void aDocumentThatCannotBeReadIsSaid() throws Exception {
        ToolResponse noPlan = asked(folder.resolve("spec.md").toString(), folder.resolve("gone.md").toString());
        ToolResponse noPaths = new ProjectTool(() -> null, null, ProjectRecord.inMemory()).execute(JSON.createObjectNode().put("action", "unowned_decisions"));
        Files.writeString(folder.resolve("empty-spec.md"), "# A spec with no decision in it\n");
        ToolResponse noDecisions = asked(folder.resolve("empty-spec.md").toString(), folder.resolve("plan.md").toString());

        assertAll(
            () -> assertFalse(noPlan.isSuccess(), "a plan that is not there was read as a plan"),
            () -> assertTrue(String.valueOf(noPlan.getError()).contains("gone.md"), "the refusal does not name the file: " + noPlan.getError()),
            () -> assertFalse(noPaths.isSuccess(), "a call that names no sprint and no files was answered"),
            () -> assertFalse(noDecisions.isSuccess(), "a spec in which no decision was found was answered as having none unowned"),
            () -> assertTrue(String.valueOf(noDecisions.getError()).contains("**D"), "the refusal does not say how a decision is written: " + noDecisions.getError()));
    }

    @Test
    @DisplayName("2e W17: a sprint that is named is read from the record: the spec and plan the record holds for it are the two files, and the answer says which were read; a sprint the record does not hold is refused")
    @SuppressWarnings("unchecked")
    void aNamedSprintIsReadFromTheRecord() {
        ProjectTool tool = new ProjectTool(() -> null, null, ProjectRecord.inMemory());
        ToolResponse found = tool.execute(JSON.createObjectNode().put("action", "sprint_found").put("name", "the-sprint")
            .set("documents", JSON.createObjectNode().put("spec", folder.resolve("spec.md").toString()).put("plan", folder.resolve("plan.md").toString())));
        ToolResponse answer = tool.execute(JSON.createObjectNode().put("action", "unowned_decisions").put("sprint", "the-sprint"));
        ToolResponse unknown = tool.execute(JSON.createObjectNode().put("action", "unowned_decisions").put("sprint", "no-such-sprint"));
        Map<String, Object> data = answer.isSuccess() ? (Map<String, Object>) answer.getData() : Map.of();

        assertAll(
            () -> assertTrue(found.isSuccess(), "the sprint was not entered in the record: " + found.getError()),
            () -> assertTrue(answer.isSuccess(), "the named sprint was not read: " + answer.getError()),
            () -> assertEquals(List.of("D2", "D6a"), data.get("unowned"), "the decisions no line of the record's plan names: " + data),
            () -> assertEquals(folder.resolve("plan.md").toString(), data.get("plan"), "the answer does not say which plan was read"),
            () -> assertFalse(unknown.isSuccess(), "a sprint the record does not hold was answered"),
            () -> assertTrue(String.valueOf(unknown.getError()).contains("no-such-sprint"), "the refusal does not name the sprint: " + unknown.getError()));
    }

    @Test
    @DisplayName("2e W17: the reading itself: an id with a letter is its own decision, and an id inside a longer word names nothing")
    void anIdIsReadAsAWordOfItsOwn() {
        List<DecisionOwners.Decision> read = DecisionOwners.of(SPEC, PLAN);

        assertAll(
            () -> assertEquals(4, read.size()),
            () -> assertEquals(3, read.get(0).specLine(), "the line of the spec a decision opens on is counted from 1"),
            () -> assertFalse(read.get(2).owned(), "D6a was read as named by D6ab"),
            () -> assertFalse(read.get(1).owned(), "D2 was read as named by XD2"),
            () -> assertTrue(read.get(3).owned() && read.get(3).title().startsWith("Stage 2e"), "D13: " + read.get(3)));
    }

    @Test
    @DisplayName("2e C2e (the architect's finding B1): the spec and the plan are put to the access policy before they are read, whether the call names them or the record holds them; one outside what the session may open is refused and not read")
    void aFileOutsideWhatTheSessionMayOpenIsNotRead() throws Exception {
        Path root = folder.toRealPath();
        Path allowed = Files.createDirectories(root.resolve("workspace"));
        Path outside = Files.createDirectories(root.resolve("outside"));
        Files.writeString(allowed.resolve("spec.md"), SPEC);
        Files.writeString(allowed.resolve("plan.md"), PLAN);
        Files.writeString(outside.resolve("spec.md"), SPEC);
        Path policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        org.jawata.mcp.access.AccessCheck access =
            new org.jawata.mcp.access.AccessCheck(policy, session -> List.of(allowed), root.resolve("home"), root.resolve("scratch"));
        ProjectTool withARecord = new ProjectTool(() -> null, null, ProjectRecord.inMemory());
        withARecord.execute(JSON.createObjectNode().put("action", "sprint_found").put("name", "its-spec-lies-outside")
            .set("documents", JSON.createObjectNode().put("spec", outside.resolve("spec.md").toString()).put("plan", allowed.resolve("plan.md").toString())));

        ToolResponse named = access.whileServing("a-session", () -> asked(outside.resolve("spec.md").toString(), allowed.resolve("plan.md").toString()));
        ToolResponse fromTheRecord = access.whileServing("a-session",
            () -> withARecord.execute(JSON.createObjectNode().put("action", "unowned_decisions").put("sprint", "its-spec-lies-outside")));
        ToolResponse inside = access.whileServing("a-session", () -> asked(allowed.resolve("spec.md").toString(), allowed.resolve("plan.md").toString()));

        assertAll(
            () -> assertFalse(named.isSuccess(), "a spec outside what the session may open was read"),
            () -> assertTrue(String.valueOf(named.getError()).contains("may not open"), "the refusal does not say the place is not allowed: " + named.getError()),
            () -> assertFalse(fromTheRecord.isSuccess(), "a spec the record holds, outside what the session may open, was read"),
            () -> assertTrue(inside.isSuccess(), "CONTROL: a spec and a plan inside the allowed folder were refused: " + inside.getError()));
    }
}
