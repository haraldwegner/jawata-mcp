package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 2e W20, candidate 214 (row 28hb-214): the jobs of several members are recorded in one call. One job per call was how the
 * record verb was built, and it was measured on the 273 job records of one real session: about 276,000 characters moved to store 51,000
 * characters of descriptions, more than half of them the text the engine adds to every answer. The list form takes the jobs of a whole
 * unit at once, passes each through the same gate as a single record, and answers once: each job stored or refused by name.
 */
class SeveralJobsInOneCallTest {

    private static final String HANDLING = "com.example.ComplexMethods#methodWithExceptionHandling";
    private static final String TERNARY = "com.example.ComplexMethods#methodWithTernary";
    private static final String COGNITIVE = "com.example.ComplexMethods#highCognitiveComplexity";

    private static final String FOR_HANDLING = "The one place a parse failure becomes a number the caller can branch on, so the recovery rule lives here.";
    private static final String FOR_TERNARY = "Picks the larger of two values in one expression, kept as the sample a ternary-counting detector is measured on.";
    private static final String FOR_COGNITIVE = "A deliberately nested sample whose only use is to give the cognitive-complexity measure something to score.";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private H2ExperienceStore store;
    private ExperienceTool tool;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void aLoadedProjectAndAnEmptyStore() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        store = H2ExperienceStore.open(null);
        // with the piece that resolves a member against the loaded project, as the product is built, so a member that is not there is refused
        tool = ExperienceTool.withAnchors(() -> new org.jawata.mcp.java.JavaSourceUnits(service), store, java.util.List::of,
            new org.jawata.mcp.java.JavaProvider(() -> service).memoryAnchors());
    }

    /** Four words that are the member's own name and nothing more: the one summary only the restatement rule refuses (three words fall to the claim-length rule first). */
    private static final String RESTATES_HANDLING = "Method with exception handling.";

    @AfterEach
    void closeTheStore() {
        if (store != null) {
            store.close();
        }
    }

    /** One call that records jobs as a list: the arguments come in pairs, a member and what it is for. */
    private ToolResponse recordJobs(String... memberThenJob) {
        ObjectNode call = json.createObjectNode().put("kind", "record").put("type", "job");
        ArrayNode jobs = call.putArray("jobs");
        for (int at = 0; at + 1 < memberThenJob.length; at += 2) {
            jobs.addObject().put("symbol", memberThenJob[at]).put("summary", memberThenJob[at + 1]);
        }
        return tool.execute(call);
    }

    /** What the lane holds for these members afterwards, as the bulk question answers it: the members with a job, and those without. */
    private String heldFor(String... members) {
        ObjectNode ask = json.createObjectNode().put("kind", "describe").put("action", "jobs_for");
        ArrayNode symbols = ask.putArray("symbols");
        for (String member : members) {
            symbols.add(member);
        }
        Map<?, ?> answer = (Map<?, ?>) tool.execute(ask).getData();
        return "described=" + ((List<?>) answer.get("described")).stream().map(row -> ((Map<?, ?>) row).get("symbol")).toList()
            + " missing=" + answer.get("missing");
    }

    @Test
    @DisplayName("2e W20 (214): the jobs of several members given as one list are each recorded, in one call with one answer that names each member and its row")
    void theJobsOfSeveralMembersAreRecordedInOneCall() {
        ToolResponse answer = recordJobs(HANDLING, FOR_HANDLING, TERNARY, FOR_TERNARY);
        Map<?, ?> data = answer.isSuccess() ? (Map<?, ?>) answer.getData() : Map.of();
        List<?> rows = (List<?>) (data.get("jobs") instanceof List<?> list ? list : List.of());

        assertAll(
            () -> assertTrue(answer.isSuccess(), "THE CLAIM: a list of jobs was not taken: " + answer.getError()),
            () -> assertEquals(2, data.get("recorded"), "how many were recorded: " + data),
            () -> assertEquals(0, data.get("refused"), "how many were refused: " + data),
            () -> assertEquals(List.of(HANDLING, TERNARY), rows.stream().map(row -> ((Map<?, ?>) row).get("symbol")).toList(), "each member is named in the answer"),
            () -> assertTrue(rows.stream().allMatch(row -> ((Map<?, ?>) row).get("id") != null), "each recorded job says the row it became: " + rows),
            () -> assertEquals("described=[" + HANDLING + ", " + TERNARY + "] missing=[" + COGNITIVE + "]", heldFor(HANDLING, TERNARY, COGNITIVE),
                "the lane holds a job for each member of the list, and for no other"));
    }

    @Test
    @DisplayName("2e W20 (214): each job of a list passes the same gate as a single record: one that restates its member's name, and one whose member does not exist, are refused by name with the reason, and the others are stored")
    void aRefusedJobOfAListIsSaidByNameAndTheOthersAreStored() {
        ToolResponse answer = recordJobs(TERNARY, FOR_TERNARY, HANDLING, RESTATES_HANDLING,
            "com.example.ComplexMethods#noSuchMember", "A member that is not there, so the anchor cannot be resolved by the compiler.", COGNITIVE, FOR_COGNITIVE);
        Map<?, ?> data = answer.isSuccess() ? (Map<?, ?>) answer.getData() : Map.of();
        List<?> rows = (List<?>) (data.get("jobs") instanceof List<?> list ? list : List.of());
        String refusedRows = rows.stream().filter(row -> ((Map<?, ?>) row).containsKey("refused")).map(String::valueOf).toList().toString();

        assertAll(
            () -> assertTrue(answer.isSuccess(), "a list with two good jobs was refused whole: " + answer.getError()),
            () -> assertEquals(2, data.get("recorded"), String.valueOf(data)),
            () -> assertEquals(2, data.get("refused"), "THE CLAIM: the refused jobs are not counted: " + data),
            () -> assertTrue(refusedRows.contains(HANDLING) && refusedRows.contains("restates the member's own name"),
                "the job that restates its member's name is not refused by name with the single record's reason: " + refusedRows),
            () -> assertTrue(refusedRows.contains("noSuchMember"), "the job whose member does not exist is not refused by name: " + refusedRows),
            () -> assertTrue(String.valueOf(data.get("next")).contains("send only those again"), "the answer does not say what to do with the refused ones: " + data.get("next")),
            () -> assertEquals("described=[" + TERNARY + ", " + COGNITIVE + "] missing=[" + HANDLING + "]", heldFor(HANDLING, TERNARY, COGNITIVE),
                "the good jobs of the list are stored and the refused one is not"));
    }

    @Test
    @DisplayName("2e W20 (214): a list of which no job is stored is a failed call that says each reason; an empty list, a list beside a single job, and a list for another type are refused")
    void aListOfWhichNothingIsStoredIsAFailedCall() {
        ToolResponse nothingStored = recordJobs(HANDLING, RESTATES_HANDLING);
        ToolResponse empty = recordJobs();
        ObjectNode both = json.createObjectNode().put("kind", "record").put("type", "job").put("symbol", HANDLING).put("summary", FOR_HANDLING);
        both.putArray("jobs").addObject().put("symbol", TERNARY).put("summary", FOR_TERNARY);
        ObjectNode otherType = json.createObjectNode().put("kind", "record").put("type", "domain_fact");
        otherType.putArray("jobs").addObject().put("symbol", TERNARY).put("summary", FOR_TERNARY);

        assertAll(
            () -> assertFalse(nothingStored.isSuccess(), "a call that stored nothing answered as a success: " + nothingStored.getData()),
            () -> assertTrue(String.valueOf(nothingStored.getError()).contains(HANDLING) && String.valueOf(nothingStored.getError()).contains("restates the member's own name"),
                "the failed call does not say which job was refused and why: " + nothingStored.getError()),
            () -> assertFalse(empty.isSuccess(), "an empty list was taken"),
            () -> assertFalse(tool.execute(both).isSuccess(), "a list beside a single job was taken, so one of the two would be dropped unseen"),
            () -> assertFalse(tool.execute(otherType).isSuccess(), "a list of jobs was taken for a record of another type"),
            () -> assertEquals("described=[] missing=[" + HANDLING + ", " + TERNARY + "]", heldFor(HANDLING, TERNARY), "CONTROL: a refused call stored something"));
    }
}
