package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Holds the live inputs of the fifteen manager calls the studio's door reads (28l S6, C4fix F1k): each call has an inputs object in one of the
 * three recorded screen files, the object holds the key the door reads, and every path inside those inputs points into /tmp/c4-live-inputs.
 */
class ScreensLiveInputsFixtureTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String LIVE_FOLDER = "/tmp/c4-live-inputs";

    private static final String[] FILES = {
        "group1-memory-eclipse-0203021.json",
        "group1-seat-eclipse-0203021.json",
        "group2-studio-13a2483.json",
    };

    /** The call and the key its inputs object must hold, as the studio's door reads them. */
    private static final String[][] CALL_AND_KEY = {
        {"addProject", "input"},
        {"answerEditorUpdate", "id"},
        {"discoverWorkspaceProjects", "workspaceFile"},
        {"getRuntimeStatus", "projectId"},
        {"importWorkspaceProjects", "input"},
        {"renameProject", "input"},
        {"renameWorkspace", "input"},
        {"savePermissions", "allow"},
        {"scanFolderForProjects", "folder"},
        {"setProjectWorkspace", "input"},
        {"setWorkspaceDebuggable", "workspaceName"},
        {"setWorkspaceMaxHeap", "workspaceName"},
        {"setWorkspacePlansFolder", "workspaceName"},
        {"startRuntime", "projectId"},
        {"updateSettings", "input"},
    };

    private static JsonNode loadRecording(String file) {
        try (InputStream in = ScreensLiveInputsFixtureTest.class.getResourceAsStream("/test-resources/screens/" + file)) {
            return JSON.readTree(in);
        } catch (IOException unreadable) {
            throw new IllegalStateException("The recorded screen answers could not be read: " + file, unreadable);
        }
    }

    /** The inputs object of the call, from whichever of the three files holds it; null when none of them gives the call inputs. */
    private static JsonNode inputsOf(String call) {
        for (String file : FILES) {
            JsonNode inputs = loadRecording(file).path("calls").path(call).path("inputs");
            if (!inputs.isMissingNode()) {
                return inputs;
            }
        }
        return null;
    }

    /** Every string under the node that starts with a slash is a path, and it must point into the live folder. */
    private static void everyPathIsInTheLiveFolder(String call, JsonNode node) {
        if (node.isTextual() && node.asText().startsWith("/")) {
            assertTrue(node.asText().startsWith(LIVE_FOLDER), call + " has the path " + node.asText() + " outside " + LIVE_FOLDER);
        }
        for (JsonNode child : node) {
            everyPathIsInTheLiveFolder(call, child);
        }
    }

    @Test
    void theFifteenManagerCallsHaveTheirLiveInputs() {
        org.junit.jupiter.api.Assertions.assertEquals(15, CALL_AND_KEY.length, "the fifteen manager calls are listed");
        for (String[] callAndKey : CALL_AND_KEY) {
            String call = callAndKey[0];
            String key = callAndKey[1];
            JsonNode inputs = inputsOf(call);
            assertTrue(inputs != null && !inputs.path(key).isMissingNode() && !inputs.path(key).isNull(),
                call + " has no inputs object holding a non-null " + key);
            everyPathIsInTheLiveFolder(call, inputs);
        }
    }
}
