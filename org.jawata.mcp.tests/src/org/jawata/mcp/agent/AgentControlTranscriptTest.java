package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h, S9 (his ruling on the Agent Control panel, 2026-10-31): unfolding one agent in the panel returns what was said to it and what it
 * answered. The transcript is built from the hire's own brief and its answer, both of which the agent sees as the hire call goes by; the
 * method name is provisional until the chat's recording R12 carries it.
 */
class AgentControlTranscriptTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ObjectNode hireCall(String kind, String status) {
        return JSON.createObjectNode().put("sessionUpdate", kind).put("toolCallId", "t1").put("status", status)
            .put("title", "mcp__jawata-javata-dev__hire");
    }

    /** An agent whose brain issues one hire, with the given updates after it, and a connection on which {@code _jawata/hire/transcript} is asked. */
    private static final class Connection {
        final List<JsonNode> said = new ArrayList<>();
        final AcpServer server;

        Connection(List<ObjectNode> hireUpdates) {
            AgentBrain brain = new AgentBrain() {
                @Override
                public void answer(String prompt, Consumer<String> chunks) {
                    answer(prompt, chunks, call -> { });
                }

                @Override
                public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                    hireUpdates.forEach(toolCalls);
                    chunks.accept("ok");
                }
            };
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
            server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", "go");
            server.receive(JsonRpcMessage.request(2, "session/prompt", params));
        }

        JsonNode transcriptOf(String planId) {
            ObjectNode params = JSON.createObjectNode();
            if (planId != null) {
                params.put("planId", planId);
            }
            server.receive(JsonRpcMessage.request(9, "_jawata/hire/transcript", params));
            return said.stream().filter(m -> m.path("id").asInt() == 9).findFirst().orElseThrow();
        }
    }

    private static ObjectNode started() {
        ObjectNode update = hireCall("tool_call", "pending");
        update.putObject("rawInput").put("hirer", "pm").put("seat", "chief-engineer").put("brief", "build the stage");
        return update;
    }

    private static ObjectNode finished(String answerJson) {
        return hireCall("tool_call_update", "completed").put("rawOutput", answerJson);
    }

    @Test
    @DisplayName("a finished hire's transcript is what its issuer asked and what it answered, each with who said it, in that order")
    void aFinishedHireReturnsTheBriefAndTheAnswer() {
        Connection connection = new Connection(List.of(started(),
            finished("{\"data\":{\"cleanExit\":true,\"answer\":\"done: the stage is built\"}}")));

        JsonNode answer = connection.transcriptOf("t1");

        assertNull(answer.get("error"), answer.toString());
        assertEquals("t1", answer.path("result").path("planId").asText());
        JsonNode turns = answer.path("result").path("turns");
        assertEquals(2, turns.size(), turns.toString());
        assertEquals("pm", turns.get(0).path("from").asText());
        assertEquals("build the stage", turns.get(0).path("text").asText());
        assertEquals("chief-engineer", turns.get(1).path("from").asText());
        assertEquals("done: the stage is built", turns.get(1).path("text").asText());
    }

    @Test
    @DisplayName("28h D57 (i): a finished hire's transcript shows the tool calls it made, in order, between its brief and its answer")
    void aFinishedHireShowsItsToolCallsBetweenTheBriefAndTheAnswer() {
        Connection connection = new Connection(List.of(started(),
            finished("{\"data\":{\"cleanExit\":true,\"toolsCalled\":[\"Read\",\"Edit\"],\"answer\":\"done\"}}")));

        JsonNode turns = connection.transcriptOf("t1").path("result").path("turns");

        assertEquals(4, turns.size(), turns.toString());
        assertEquals(List.of("user", "tool", "tool", "assistant"), List.of(turns.get(0).path("role").asText(), turns.get(1).path("role").asText(),
            turns.get(2).path("role").asText(), turns.get(3).path("role").asText()));
        assertEquals("Read", turns.get(1).path("text").asText());
        assertEquals("Edit", turns.get(2).path("text").asText());
        assertEquals("chief-engineer", turns.get(1).path("from").asText(), "the hire made the call");
    }

    @Test
    @DisplayName("a hire still running has said nothing yet: its transcript is the brief alone, never an invented answer")
    void aRunningHireReturnsOnlyTheBrief() {
        Connection connection = new Connection(List.of(started()));

        JsonNode turns = connection.transcriptOf("t1").path("result").path("turns");

        assertEquals(1, turns.size(), turns.toString());
        assertEquals("build the stage", turns.get(0).path("text").asText());
    }

    @Test
    @DisplayName("a finished hire whose answer holds no text has no answer turn, so a failure is not shown as an empty reply")
    void anAnswerWithoutTextAddsNoTurn() {
        Connection connection = new Connection(List.of(started(), finished("{\"data\":{\"cleanExit\":false,\"timedOut\":true}}")));

        JsonNode turns = connection.transcriptOf("t1").path("result").path("turns");

        assertEquals(1, turns.size(), turns.toString());
    }

    @Test
    @DisplayName("28h-C26-25 A: the transcript of a running hire whose call completed with a diff and an output gives that call's turn status, diff (path, old text, new text) and output")
    void aRunningHiresCompletedCallTurnCarriesStatusDiffAndOutput() throws Exception {
        Connection connection = new Connection(List.of(started()));
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        try (org.jawata.mcp.execution.HireRegistry.Registration running = hires.begin("chief-engineer", "build the stage", "", "", java.util.Optional.empty())) {
            hires.noteToolCall("c1", "Edit Foo.java", JSON.createObjectNode());
            hires.noteCallUpdate("c1", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"c1","status":"completed",
                 "content":[{"type":"diff","path":"/w/Foo.java","oldText":"class Foo {}","newText":"class Foo { int x; }"},
                            {"type":"content","content":{"type":"text","text":"edited Foo.java"}}]}"""));

            JsonNode call = connection.transcriptOf("t1").path("result").path("turns").get(1);

            assertEquals("tool", call.path("role").asText(), call.toString());
            assertEquals("Edit Foo.java", call.path("text").asText(), call.toString());
            assertEquals("completed", call.path("status").asText(), call.toString());
            assertEquals("/w/Foo.java", call.path("diff").path("path").asText(), call.toString());
            assertEquals("class Foo {}", call.path("diff").path("oldText").asText(), call.toString());
            assertEquals("class Foo { int x; }", call.path("diff").path("newText").asText(), call.toString());
            assertEquals("edited Foo.java", call.path("output").asText(), call.toString());
        }
    }

    @Test
    @DisplayName("28h-C26-25 A: a failed call's turn says failed; a call with no diff has no diff member and one with no output has no output member; a new file's old text is JSON null")
    void aFailedCallHasItsStatusAndOnlyTheMembersItsUpdatesCarried() throws Exception {
        Connection connection = new Connection(List.of(started()));
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        try (org.jawata.mcp.execution.HireRegistry.Registration running = hires.begin("chief-engineer", "build the stage", "", "", java.util.Optional.empty())) {
            hires.noteToolCall("c1", "run_tests Foo", JSON.createObjectNode());
            hires.noteCallUpdate("c1", JSON.readTree("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\",\"status\":\"failed\"}"));
            hires.noteToolCall("c2", "Write New.java", JSON.createObjectNode());
            hires.noteCallUpdate("c2", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"c2","status":"completed",
                 "content":[{"type":"diff","path":"/w/New.java","oldText":null,"newText":"class New {}"}]}"""));

            JsonNode turns = connection.transcriptOf("t1").path("result").path("turns");

            assertEquals("failed", turns.get(1).path("status").asText(), turns.toString());
            org.junit.jupiter.api.Assertions.assertFalse(turns.get(1).has("diff"), "a call with no diff has a diff member: " + turns.get(1));
            org.junit.jupiter.api.Assertions.assertFalse(turns.get(1).has("output"), "a call with no output has an output member: " + turns.get(1));
            org.junit.jupiter.api.Assertions.assertFalse(turns.get(2).has("output"), "a call with no output has an output member: " + turns.get(2));
            org.junit.jupiter.api.Assertions.assertTrue(turns.get(2).path("diff").has("oldText") && turns.get(2).path("diff").path("oldText").isNull(), "a new file's old text is not JSON null: " + turns.get(2));
            assertEquals("class New {}", turns.get(2).path("diff").path("newText").asText(), turns.get(2).toString());
        }
    }

    @Test
    @DisplayName("28h-C26-25 A: a turn that is not a call, and a call no update said anything about, has exactly role, from and text")
    void aTurnWithNoDetailsHasExactlyTheThreeMembers() throws Exception {
        Connection connection = new Connection(List.of(started()));
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        try (org.jawata.mcp.execution.HireRegistry.Registration running = hires.begin("chief-engineer", "build the stage", "", "", java.util.Optional.empty())) {
            hires.noteToolCall("c1", "Read Foo.java", JSON.createObjectNode());
            hires.noteToolCall("c2", "Edit Foo.java", JSON.createObjectNode());
            hires.noteCallUpdate("c2", JSON.readTree("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c2\",\"status\":\"completed\",\"rawOutput\":\"ok\"}"));

            JsonNode turns = connection.transcriptOf("t1").path("result").path("turns");

            List<String> userMembers = new ArrayList<>();
            turns.get(0).fieldNames().forEachRemaining(userMembers::add);
            List<String> bareCallMembers = new ArrayList<>();
            turns.get(1).fieldNames().forEachRemaining(bareCallMembers::add);
            assertEquals(List.of("role", "from", "text"), userMembers, "the user turn: " + turns.get(0));
            assertEquals(List.of("role", "from", "text"), bareCallMembers, "a call nothing was said of: " + turns.get(1));
            assertEquals("completed", turns.get(2).path("status").asText(), "CONTROL: the call that was updated: " + turns.get(2));
        }
    }

    @Test
    @DisplayName("28h-C26-25 B: a finished hire's answer carrying the details of a call gives that call's turn status, diff (path, old text, new text) and output, as a running hire's turn has them")
    void anEndedHiresCallTurnCarriesStatusDiffAndOutput() {
        Connection connection = new Connection(List.of(started(), finished("""
            {"data":{"cleanExit":true,"callLines":["Edit Foo.java"],
             "callDetails":{"0":{"status":"completed","diff":{"path":"/w/Foo.java","oldText":"class Foo {}","newText":"class Foo { int x; }"},
                                 "output":"edited Foo.java"}},
             "answer":"done"}}""")));

        JsonNode call = connection.transcriptOf("t1").path("result").path("turns").get(1);

        assertEquals("tool", call.path("role").asText(), call.toString());
        assertEquals("Edit Foo.java", call.path("text").asText(), call.toString());
        assertEquals("completed", call.path("status").asText(), call.toString());
        assertEquals("/w/Foo.java", call.path("diff").path("path").asText(), call.toString());
        assertEquals("class Foo {}", call.path("diff").path("oldText").asText(), call.toString());
        assertEquals("class Foo { int x; }", call.path("diff").path("newText").asText(), call.toString());
        assertEquals("edited Foo.java", call.path("output").asText(), call.toString());
    }

    @Test
    @DisplayName("28h-C26-25 B: a finished hire's call that its answer said nothing of has a turn with exactly role, from and text; so has every call of an answer with no details")
    void anEndedHiresCallNothingWasSaidOfHasNoStatusDiffOrOutput() {
        Connection some = new Connection(List.of(started(), finished("""
            {"data":{"cleanExit":true,"callLines":["Read Foo.java","Edit Foo.java"],
             "callDetails":{"1":{"status":"completed"}},"answer":"done"}}""")));
        Connection none = new Connection(List.of(started(), finished(
            "{\"data\":{\"cleanExit\":true,\"callLines\":[\"Read Foo.java\",\"Edit Foo.java\"],\"answer\":\"done\"}}")));

        JsonNode turns = some.transcriptOf("t1").path("result").path("turns");
        JsonNode bare = none.transcriptOf("t1").path("result").path("turns");

        List<String> readMembers = new ArrayList<>();
        turns.get(1).fieldNames().forEachRemaining(readMembers::add);
        assertEquals(List.of("role", "from", "text"), readMembers, "the call nothing was said of: " + turns.get(1));
        assertEquals("completed", turns.get(2).path("status").asText(), "CONTROL: the call the answer said something of: " + turns.get(2));
        org.junit.jupiter.api.Assertions.assertFalse(turns.get(2).has("diff") || turns.get(2).has("output"), "members the answer did not carry: " + turns.get(2));
        for (int call = 1; call <= 2; call++) {
            List<String> members = new ArrayList<>();
            bare.get(call).fieldNames().forEachRemaining(members::add);
            assertEquals(List.of("role", "from", "text"), members, "an answer with no details: " + bare.get(call));
        }
    }

    @Test
    @DisplayName("28h-C26-25 B: a finished hire's details are the ones its answer carried: a transcript asked after the hire left the registry still has them, and the registry's own running record does not replace them")
    void anEndedHiresDetailsSurviveItsLeavingTheRegistry() throws Exception {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        org.jawata.mcp.execution.HireRegistry.Registration running = hires.begin("chief-engineer", "build the stage", "", "", java.util.Optional.empty());
        hires.noteToolCall("c1", "Edit Foo.java", JSON.createObjectNode());
        hires.noteCallUpdate("c1", JSON.readTree("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c1\",\"status\":\"failed\",\"rawOutput\":\"the registry's own\"}"));
        Connection connection = new Connection(List.of(started(), finished("""
            {"data":{"cleanExit":true,"callLines":["Edit Foo.java"],
             "callDetails":{"0":{"status":"completed","output":"edited Foo.java"}},"answer":"done"}}""")));
        running.close();

        JsonNode call = connection.transcriptOf("t1").path("result").path("turns").get(1);

        assertEquals("completed", call.path("status").asText(), call.toString());
        assertEquals("edited Foo.java", call.path("output").asText(), call.toString());
    }

    @Test
    @DisplayName("28h-C26-25 B: the answer a closed registration gives, read for the finished hire, makes each call's turn equal to the turn the running hire's call had")
    void anEndedHiresCallTurnsAreEqualToTheRunningTurns() throws Exception {
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        ObjectNode answer = JSON.createObjectNode();
        ObjectNode data = answer.putObject("data").put("cleanExit", true);
        JsonNode running;
        try (org.jawata.mcp.execution.HireRegistry.Registration hire = hires.begin("chief-engineer", "build the stage", "", "", java.util.Optional.empty())) {
            hires.noteToolCall("c1", "Edit Foo.java", JSON.createObjectNode());
            hires.noteCallUpdate("c1", JSON.readTree("""
                {"sessionUpdate":"tool_call_update","toolCallId":"c1","status":"completed",
                 "content":[{"type":"diff","path":"/w/Foo.java","oldText":null,"newText":"class Foo {}"},
                            {"type":"content","content":{"type":"text","text":"created Foo.java"}}]}"""));
            hires.noteToolCall("c2", "Read Foo.java", JSON.createObjectNode());
            hires.noteToolCall("c3", "run_tests Foo", JSON.createObjectNode());
            hires.noteCallUpdate("c3", JSON.readTree("{\"sessionUpdate\":\"tool_call_update\",\"toolCallId\":\"c3\",\"status\":\"failed\",\"rawOutput\":\"1 failed\"}"));
            running = new Connection(List.of(started())).transcriptOf("t1").path("result").path("turns");
            List<String> calls = hires.progress("chief-engineer", "build the stage").orElseThrow().calls();
            data.set("callLines", JSON.valueToTree(calls));
            data.set("callDetails", JSON.valueToTree(hire.callDetailsAnswer(calls.size())));
        }
        data.put("answer", "done");

        JsonNode ended = new Connection(List.of(started(), finished(answer.toString()))).transcriptOf("t1").path("result").path("turns");

        assertEquals(5, ended.size(), ended.toString());
        for (int call = 1; call <= 3; call++) {
            assertEquals(running.get(call), ended.get(call), "call " + call + " of the ended hire: " + ended.get(call));
        }
        assertEquals("failed", ended.get(3).path("status").asText(), "CONTROL: the third call's detail: " + ended.get(3));
    }

    @Test
    @DisplayName("a hire the agent never saw, or no plan id at all, is refused as a bad request and not answered with an empty transcript")
    void anUnknownHireIsRefused() {
        Connection connection = new Connection(List.of(started()));

        for (String planId : new String[] {"nope", null}) {
            JsonNode answer = connection.transcriptOf(planId);
            assertNotNull(answer.get("error"), "planId " + planId + ": " + answer);
            assertEquals(-32602, answer.path("error").path("code").asInt(), "planId " + planId + ": " + answer);
        }
    }
}
