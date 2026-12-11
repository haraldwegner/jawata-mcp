package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-C26-25, slice A: a hire that is still running keeps, for each tool call its brain streamed, the status its updates gave, the diff
 * content block and the output text, beside the call's line, so the transcript of a running hire can draw them.
 */
class ARunningHiresCallsKeepTheirDetailsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("28h-C26-25 A: a call updated as completed, with a diff block and an output text, keeps all three, answered by its call index")
    void aCompletedCallKeepsItsStatusDiffAndOutput() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration hire = hires.begin("developer", "c26-25 keeps all three", "", "", Optional.empty())) {
            hires.noteToolCall("call-1", "Edit Foo.java", JSON.createObjectNode());
            hires.noteCallUpdate("call-1", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"call-1","status":"completed",
                 "content":[{"type":"diff","path":"/w/Foo.java","oldText":"class Foo {}","newText":"class Foo { int x; }"},
                            {"type":"content","content":{"type":"text","text":"edited Foo.java"}}]}"""));

            HireRegistry.CallDetail detail = hires.callDetails("developer", "c26-25 keeps all three").get(0);

            assertAll(
                () -> assertEquals(Optional.of("completed"), detail.status(), "the status: " + detail),
                () -> assertEquals(Optional.of(new HireRegistry.CallDetail.Diff("/w/Foo.java", "class Foo {}", "class Foo { int x; }")), detail.diff(),
                    "the diff: " + detail),
                () -> assertEquals(Optional.of("edited Foo.java"), detail.output(), "the output: " + detail));
        }
    }

    @Test
    @DisplayName("28h-C26-25 A: a call updated as failed keeps failed")
    void aFailedCallKeepsFailed() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration hire = hires.begin("developer", "c26-25 failed", "", "", Optional.empty())) {
            hires.noteToolCall("call-f", "run_tests Foo", JSON.createObjectNode());
            hires.noteCallUpdate("call-f", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"call-f","status":"failed","rawOutput":"2 tests failed"}"""));

            HireRegistry.CallDetail detail = hires.callDetails("developer", "c26-25 failed").get(0);

            assertAll(
                () -> assertEquals(Optional.of("failed"), detail.status(), "the status: " + detail),
                () -> assertEquals(Optional.of("2 tests failed"), detail.output(), "the raw output as text: " + detail));
        }
    }

    @Test
    @DisplayName("28h-C26-25 A: an update with no diff block and no output keeps none of them, only its status")
    void anUpdateWithoutDiffAndOutputKeepsNone() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration hire = hires.begin("developer", "c26-25 bare", "", "", Optional.empty())) {
            hires.noteToolCall("call-b", "Read Foo.java", JSON.createObjectNode());
            hires.noteCallUpdate("call-b", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"call-b","status":"completed"}"""));

            HireRegistry.CallDetail detail = hires.callDetails("developer", "c26-25 bare").get(0);

            assertAll(
                () -> assertEquals(Optional.of("completed"), detail.status(), "the status: " + detail),
                () -> assertTrue(detail.diff().isEmpty(), "a diff was kept from nothing: " + detail),
                () -> assertTrue(detail.output().isEmpty(), "an output was kept from nothing: " + detail));
        }
    }

    @Test
    @DisplayName("28h-C26-25 A: the line of a call that is listed in calls() is the same before and after its update")
    void theUpdateLeavesTheCallsLineAsItWas() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration hire = hires.begin("developer", "c26-25 line", "", "", Optional.empty())) {
            hires.noteToolCall("call-l", "Edit Foo.java", JSON.createObjectNode());
            List<String> before = hires.progress("developer", "c26-25 line").orElseThrow().calls();

            hires.noteCallUpdate("call-l", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"call-l","status":"completed","rawOutput":"ok",
                 "content":[{"type":"diff","path":"/w/Foo.java","oldText":null,"newText":"class Foo {}"}]}"""));
            List<String> after = hires.progress("developer", "c26-25 line").orElseThrow().calls();

            assertAll(
                () -> assertEquals(1, before.size(), "CONTROL: one call is listed: " + before),
                () -> assertEquals(before, after, "THE CLAIM: the update changed the listed lines"),
                () -> assertNull(hires.callDetails("developer", "c26-25 line").get(0).diff().orElseThrow().oldText(),
                    "a new file's old text is null"));
        }
    }

    @Test
    @DisplayName("28h-C26-25 A: two calls keep their own details apart, each at its own index")
    void twoCallsKeepTheirOwnDetails() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration hire = hires.begin("developer", "c26-25 two", "", "", Optional.empty())) {
            hires.noteToolCall("call-1", "Read A.java", JSON.createObjectNode());
            hires.noteToolCall("call-2", "Edit B.java", JSON.createObjectNode());
            hires.noteCallUpdate("call-2", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"call-2","status":"failed","rawOutput":"no such file"}"""));
            hires.noteCallUpdate("call-1", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"call-1","status":"completed","rawOutput":"class A {}"}"""));

            Map<Integer, HireRegistry.CallDetail> details = hires.callDetails("developer", "c26-25 two");

            assertAll(
                () -> assertEquals(Optional.of("completed"), details.get(0).status(), "the first call: " + details),
                () -> assertEquals(Optional.of("class A {}"), details.get(0).output(), "the first call: " + details),
                () -> assertEquals(Optional.of("failed"), details.get(1).status(), "the second call: " + details),
                () -> assertEquals(Optional.of("no such file"), details.get(1).output(), "the second call: " + details));
        }
    }
}
