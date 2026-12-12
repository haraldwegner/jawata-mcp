package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.java.RunnerClasspath;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.transport.HttpTransport;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, Stage 25, decision 22 (item 4a): the debugger's door on the engine reads the engine's own project model. A launch that names
 * neither a main class nor a classpath, sent through the door's route, reaches the debug tool with the classpath and the one main class of
 * the loaded project that holds its folder; on a folder no project holds it is refused. The debug tool is a scripted surface that records
 * its calls and starts nothing.
 */
class DapFaceProjectModelTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** The debug tool as the server sees it: it records each call it is asked for and answers a launch with a session. */
    private static final class RecordingTools implements ToolCalls {

        final List<JsonNode> calls = new CopyOnWriteArrayList<>();

        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            assertEquals("debug", name);
            calls.add(arguments);
            return ToolResponse.success(Map.of("sessionId", "s-1"));
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    /** A built copy of the fixture with one class that declares main beside {@code Clean}; the folder of its source file. */
    private Path sourceFolderOfTheProjectsMainClass(JdtServiceImpl service) throws Exception {
        AtomicReference<IFile> anchor = new AtomicReference<>();
        service.getJavaProject().getProject().accept(resource -> {
            if (resource instanceof IFile f && "Clean.java".equals(f.getName())) {
                anchor.compareAndSet(null, f);
            }
            return true;
        });
        assertNotNull(anchor.get(), "Clean.java must be present in the loaded project");
        IContainer folder = anchor.get().getParent();
        IFile file = folder.getFile(new org.eclipse.core.runtime.Path("Launcher.java"));
        String source = "package com.example;\npublic class Launcher {\n    public static void main(String[] args) {\n    }\n}\n";
        file.create(new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), true, new NullProgressMonitor());
        assertEquals(null, RunnerClasspath.buildAndCheck(service.getJavaProject(), new NullProgressMonitor()), "the fixture builds");
        return file.getLocation().toFile().toPath().getParent();
    }

    /** The answer the door gave to the launch that names only {@code folder} as its working folder. */
    private JsonNode launchedFrom(DapFace face, String folder) throws Exception {
        face.attach((EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> "tools".equals(method.getName()) ? tools : null));
        HttpTransport transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", "tok"), new TransportFixtures.RecordingLifecycle());
        transport.mount(face.path(), face.handler());
        TransportFixtures.runInBackground(transport);
        try {
            int port = transport.getActualPort();
            BlockingQueue<JsonNode> answers = new LinkedBlockingQueue<>();
            Thread reader = new Thread(() -> {
                try {
                    HttpRequest events = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/dap/events?conn=a"))
                        .header("Authorization", "Bearer tok").GET().build();
                    HTTP.send(events, HttpResponse.BodyHandlers.ofLines()).body().forEach(line -> {
                        if (line.startsWith("data: ")) {
                            try {
                                answers.add(JSON.readTree(line.substring("data: ".length())).path("params"));
                            } catch (Exception e) {
                                throw new IllegalStateException(e);
                            }
                        }
                    });
                } catch (Exception ignored) {
                    // a stream the resident closed ends here either way
                }
            }, "dap-face-model-test-stream");
            reader.setDaemon(true);
            reader.start();
            String launch = "{\"jsonrpc\":\"2.0\",\"method\":\"dap\",\"params\":{\"seq\":7,\"type\":\"request\",\"command\":\"launch\",\"arguments\":{\"cwd\":"
                + JSON.writeValueAsString(folder) + "}}}";
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/dap?conn=a"))
                .header("Authorization", "Bearer tok").POST(HttpRequest.BodyPublishers.ofString(launch)).build();
            assertEquals(202, HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
            while (true) {
                JsonNode message = answers.poll(30, TimeUnit.SECONDS);
                assertNotNull(message, "no answer to the launch reached the stream");
                if ("response".equals(message.path("type").asText()) && message.path("request_seq").asInt() == 7) {
                    return message;
                }
            }
        } finally {
            transport.close();
        }
    }

    private final RecordingTools tools = new RecordingTools();

    @Test
    @DisplayName("a launch that names neither a main class nor a classpath, from a folder of a loaded project, reaches the debug tool with the project's classpath and its one main class")
    void aLaunchFromTheFolderOfALoadedProjectTakesItsClasspathAndMainClass() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("compile-clean");
        Path folder = sourceFolderOfTheProjectsMainClass(service);
        PersonDebugTurn turn = new PersonDebugTurn();
        DapFace face = new DapFace(() -> () -> turn, () -> service);

        JsonNode answer = launchedFrom(face, folder.toString());

        assertTrue(answer.path("success").asBoolean(), answer.toString());
        JsonNode call = tools.calls.get(0);
        assertEquals("com.example.Launcher", call.path("mainClass").asText());
        String outputFolder = Path.of(service.getJavaProject().getProject().getLocationURI())
            .resolve(service.getJavaProject().getOutputLocation().removeFirstSegments(1).toString()).toString();
        assertTrue(List.of(call.path("classpath").asText().split(File.pathSeparator)).contains(outputFolder),
            "the output folder " + outputFolder + " is on " + call.path("classpath").asText());
    }

    @Test
    @DisplayName("the same launch from a folder that no loaded project holds is refused with the sentence that no loaded project holds it, and the debug tool is not asked")
    void aLaunchFromAFolderNoLoadedProjectHoldsIsRefused() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("compile-clean");
        sourceFolderOfTheProjectsMainClass(service);
        PersonDebugTurn turn = new PersonDebugTurn();
        DapFace face = new DapFace(() -> () -> turn, () -> service);

        JsonNode answer = launchedFrom(face, "/elsewhere");

        assertFalse(answer.path("success").asBoolean(), answer.toString());
        assertTrue(answer.path("message").asText().contains("no loaded project holds /elsewhere"), answer.toString());
        assertTrue(tools.calls.isEmpty(), "the debug tool is not asked to launch");
    }
}
