package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-C26-25, slice B: what the registry kept of a running hire's calls (status, diff, output) is still there when the hire's answer is built,
 * after its registration closed and the registry dropped it, and is answered in the shape the answer carries it, by the call's position.
 */
class AnEndedHiresCallsKeepTheirDetailsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("28h-C26-25 B: a closed registration still answers what its calls kept, though the registry no longer holds the running hire")
    void aClosedRegistrationStillAnswersWhatItsCallsKept() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        HireRegistry.Registration hire = hires.begin("developer", "c26-25 b closed", "", "", Optional.empty());
        hires.noteToolCall("call-1", "Edit Foo.java", JSON.createObjectNode());
        hires.noteCallUpdate("call-1", JSON.readTree("""
            {"sessionUpdate":"tool_call_update","toolCallId":"call-1","status":"completed",
             "content":[{"type":"diff","path":"/w/Foo.java","oldText":"class Foo {}","newText":"class Foo { int x; }"},
                        {"type":"content","content":{"type":"text","text":"edited Foo.java"}}]}"""));
        hire.close();

        assertTrue(hires.callDetails("developer", "c26-25 b closed").isEmpty(), "CONTROL: the registry no longer holds the running hire");
        HireRegistry.CallDetail detail = hire.callDetails(1).get(0);

        assertEquals(Optional.of("completed"), detail.status(), "the status: " + detail);
        assertEquals(Optional.of(new HireRegistry.CallDetail.Diff("/w/Foo.java", "class Foo {}", "class Foo { int x; }")), detail.diff(), "the diff: " + detail);
        assertEquals(Optional.of("edited Foo.java"), detail.output(), "the output: " + detail);
    }

    @Test
    @DisplayName("28h-C26-25 B: the details are given only when the registry kept as many calls as the answer lists; a call whose title was blank is not kept, so no position can be told to agree")
    void theDetailsAreGivenOnlyWhenTheCallCountsAgree() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration hire = hires.begin("developer", "c26-25 b counts", "", "", Optional.empty())) {
            hires.noteToolCall("call-1", "Edit Foo.java", JSON.createObjectNode());
            hires.noteCallUpdate("call-1", JSON.readTree("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"call-1\",\"status\":\"completed\"}"));
            hires.noteToolCall("call-2", "", JSON.createObjectNode());

            assertEquals(Optional.of("completed"), hire.callDetails(1).get(0).status(), "the registry kept one call and the answer lists one");
            assertTrue(hire.callDetails(2).isEmpty(), "the answer lists two calls and the registry kept one: positions may differ");
        }
    }

    @Test
    @DisplayName("28h-C26-25 B: a call's details are answered as status, diff (path, oldText, newText) and output, each only when kept; a new file's oldText is JSON null")
    void aCallsDetailsAreAnsweredAsTheTranscriptNamesThem() {
        HireRegistry.CallDetail whole = new HireRegistry.CallDetail(Optional.of("completed"),
            Optional.of(new HireRegistry.CallDetail.Diff("/w/New.java", null, "class New {}")), Optional.of("created"));
        HireRegistry.CallDetail onlyStatus = new HireRegistry.CallDetail(Optional.of("failed"), Optional.empty(), Optional.empty());

        Map<String, Object> answered = whole.asAnswer();
        Map<String, Object> bare = onlyStatus.asAnswer();

        assertEquals(List.of("status", "diff", "output"), List.copyOf(answered.keySet()), answered.toString());
        assertEquals("completed", answered.get("status"));
        assertEquals("created", answered.get("output"));
        @SuppressWarnings("unchecked")
        Map<String, Object> diff = (Map<String, Object>) answered.get("diff");
        assertEquals(List.of("path", "oldText", "newText"), List.copyOf(diff.keySet()), diff.toString());
        assertEquals("/w/New.java", diff.get("path"));
        assertTrue(diff.containsKey("oldText") && diff.get("oldText") == null, "a new file's oldText is JSON null: " + diff);
        assertEquals("class New {}", diff.get("newText"));
        assertEquals(List.of("status"), List.copyOf(bare.keySet()), "a call with only a status: " + bare);
        assertFalse(bare.containsKey("diff") || bare.containsKey("output"), bare.toString());
    }
}
