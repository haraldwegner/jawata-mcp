package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.agent.AcpServer;
import org.jawata.mcp.agent.AgentFace;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, step 1.4c-2: the engine answers its workspace's project record through the API a face holds, and the agent face gives its
 * server that record, so the running engine answers the project requests; an API that has no record leaves the server with none.
 */
class JawataEngineApiProjectRecordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private JawataEngine engineFor(FakeHost host) {
        return new JawataEngine(host, new RefactoringChangeCache(), new RuntimeSessionRegistry());
    }

    /** What the face's server answered to one snapshot request, as the host would read it. */
    private static JsonNode snapshotAnswerOf(EngineApi api) {
        List<JsonNode> said = new ArrayList<>();
        AgentFace face = new AgentFace();
        face.attach(api);
        AcpServer server = face.open((prompt, chunks) -> chunks.accept("x"), message -> said.add(JSON.valueToTree(message)), null);
        server.receive(JsonRpcMessage.request(5, "_jawata/project/snapshot", JSON.createObjectNode()));
        return said.stream().filter(message -> message.path("id").asInt(-1) == 5).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("an engine built for a workspace answers, through the API a face holds, the record the engine keeps for that workspace")
    void theEngineApiAnswersTheWorkspacesRecord() {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of());

        assertSame(JawataEngine.projectRecordFor(host), engineFor(host).api().projectRecord());
    }

    @Test
    @DisplayName("an agent face over that engine answers the snapshot request with format 1 of the workspace's record")
    void theFaceOverTheEngineAnswersTheSnapshot() {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of());
        ProjectRecord record = JawataEngine.projectRecordFor(host);
        record.addSprint("28j");

        JsonNode answer = snapshotAnswerOf(engineFor(host).api());

        assertEquals(1, answer.path("result").path("format").asInt(), answer.toString());
        assertEquals("28j", answer.path("result").path("sprints").get(0).path("name").asText());
        assertEquals(ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock(null, false, "single")).toString(), answer.path("result").toString());
    }

    @Test
    @DisplayName("an agent face over an API that has no record offers its server none, and the request is refused naming it")
    void aFaceOverAnApiWithoutARecordRefusesTheRequest() {
        EngineApi withoutRecord = (EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> null);

        assertNull(withoutRecord.projectRecord());
        JsonNode answer = snapshotAnswerOf(withoutRecord);

        assertTrue(answer.has("error"), answer.toString());
        assertEquals(-32602, answer.path("error").path("code").asInt());
        assertTrue(answer.path("error").path("message").asText().contains("project record"), answer.toString());
    }
}
