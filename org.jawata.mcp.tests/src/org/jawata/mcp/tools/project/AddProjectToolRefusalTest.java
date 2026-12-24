package org.jawata.mcp.tools.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.AddProjectTool;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class AddProjectToolRefusalTest {

    @Test
    void aRefusalOfAddProjectAtIsAnInvalidParameterWithItsSentence() throws Exception {
        String sentence = "No compile_commands.json was found in X or in X/build.";

        ToolResponse response = run(path -> {
            throw new IllegalArgumentException(sentence);
        });

        assertEquals("INVALID_PARAMETER", response.getError().getCode());
        assertTrue(response.getError().getMessage().contains(sentence));
    }

    @Test
    void anotherFailureOfAddProjectAtStillAnswersTheInternalError() throws Exception {
        ToolResponse expected = ToolResponse.internalError(new IllegalStateException("boom"));

        ToolResponse response = run(path -> {
            throw new IllegalStateException("boom");
        });

        assertEquals(expected.getError().getCode(), response.getError().getCode());
    }

    @Test
    void aProjectAddedAnswersLoadedWithItsKey() throws Exception {
        ToolResponse response = run(path -> new LoadedWorkspace.ProjectInfo(
            "alpha", path, "maven", 1, 1, 1, 0, Instant.EPOCH, "alpha"));

        assertTrue(response.isSuccess());
        Map<?, ?> data = (Map<?, ?>) response.getData();
        assertEquals("loaded", data.get("status"));
        assertEquals("alpha", data.get("projectKey"));
    }

    private static ToolResponse run(Function<Path, LoadedWorkspace.ProjectInfo> add) throws Exception {
        Path folder = Files.createTempDirectory("add-refusal");
        try {
            LoadedWorkspace service = service(add);
            AddProjectTool tool = new AddProjectTool(() -> service, hostOwning());
            return tool.execute(new ObjectMapper().createObjectNode().put("projectPath", folder.toString()));
        } finally {
            Files.deleteIfExists(folder);
        }
    }

    private static LoadedWorkspace service(Function<Path, LoadedWorkspace.ProjectInfo> add) {
        return (LoadedWorkspace) Proxy.newProxyInstance(LoadedWorkspace.class.getClassLoader(),
            new Class<?>[] {LoadedWorkspace.class}, (proxy, method, args) -> {
                if (method.getName().equals("addProjectAt")) {
                    return add.apply((Path) args[0]);
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    private static HostWorkspace hostOwning() {
        return (HostWorkspace) Proxy.newProxyInstance(HostWorkspace.class.getClassLoader(),
            new Class<?>[] {HostWorkspace.class}, (proxy, method, args) -> {
                if (method.getName().equals("ownsWorkspace")) {
                    return true;
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }
}
