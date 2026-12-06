package org.jawata.mcp.tools.refactoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.engine.LanguageAwareReconciler;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ChangeMethodSignatureTool;
import org.jawata.mcp.tools.MoveTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.resident.workspace.OwnedReconciler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 28h z195 — a REPRODUCTION test with a caller in ANOTHER file. The signature change ADDS a
 * parameter (so the body and the caller survive without a type change); the caller in
 * Z195Caller.java is corrected BY HAND on disk; then {@code move kind=class} runs through the
 * registry. Does the move answer with the OLD signature in its error, or act on the corrected
 * text?
 *
 * <p>Green means "not reproduced" and the test stays as a pin. Red with the old signature in the
 * message means "reproduced".</p>
 */
class MoveClassAfterSignatureChangeInAnotherFileTest {

    private static final String MARKER = "// z195-corrected-by-hand";
    private static final String OLD_SIGNATURE = "formatMessage(String, int)";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    @DisplayName("28h z195: move kind=class after a hand correction of a caller in another file")
    void theMoveActsOnTheCallerCorrectedByHand() throws Exception {
        // The caller is written into the copy BEFORE the load; loadProject copies only the
        // fixture's own files, so this one survives the copy.
        Path copy = helper.copyFixture("simple-maven");
        Path copyCaller = copy.resolve("src/main/java/com/example/Z195Caller.java");
        Files.writeString(copyCaller, "package com.example;\n\n"
            + "public class Z195Caller {\n"
            + "    public String run() {\n"
            + "        return new RefactoringTarget().formatMessage(\"Items\", 5);\n"
            + "    }\n"
            + "}\n");

        JdtServiceImpl service = helper.loadProject("simple-maven");
        Path root = service.getProjectRoot();
        Path file = root.resolve("src/main/java/com/example/RefactoringTarget.java");
        Path caller = root.resolve("src/main/java/com/example/Z195Caller.java");

        RefactoringChangeCache cache = new RefactoringChangeCache();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new ChangeMethodSignatureTool(() -> service, cache));
        registry.register(new MoveTool(() -> service, cache));
        registry.setReconciler(new LanguageAwareReconciler(new OwnedReconciler(() -> service),
            () -> List.of(new JavaProvider())));
        CallerIdentity who = CallerIdentity.supplied("z195");

        // (1) the coupled signature change: a new last parameter `unused`, defaulted at callers.
        ObjectNode change = mapper.createObjectNode();
        change.put("kind", "change_signature");
        change.put("filePath", file.toString());
        change.put("line", 71);
        change.put("column", 18);
        ArrayNode params = mapper.createArrayNode();
        params.add(mapper.createObjectNode().put("name", "message").put("type", "String"));
        params.add(mapper.createObjectNode().put("name", "count").put("type", "int"));
        params.add(mapper.createObjectNode().put("name", "unused").put("type", "int")
            .put("defaultValue", "0"));
        change.set("newParameters", params);
        ToolResponse changed = registry.callTool("change_method_signature", change, who);
        assertTrue(changed.isSuccess(), () -> "the signature change must apply: " + changed.getError());
        assertTrue(Files.readString(file).contains("int unused"),
            "the new parameter is on disk in RefactoringTarget");

        // (2) the caller in ANOTHER file is corrected BY HAND, behind the service's back.
        String callerAfterTool = Files.readString(caller);
        String callerCorrected = callerAfterTool
            .replaceAll("formatMessage\\(\"Items\", 5(, [^)]*)?\\)", "formatMessage(\"Items\", 5, 42)")
            .replace("public class Z195Caller {", "public class Z195Caller {\n    " + MARKER);
        assertNotEquals(callerAfterTool, callerCorrected, "the hand correction must change the caller");
        assertTrue(callerCorrected.contains("formatMessage(\"Items\", 5, 42)"),
            "the caller passes the literal 42:\n" + callerCorrected);
        assertTrue(callerCorrected.contains(MARKER), "the marker is in the corrected caller");
        Files.writeString(caller, callerCorrected);

        // (3) move the class, through the registry.
        ObjectNode move = mapper.createObjectNode();
        move.put("kind", "class");
        move.put("typeName", "com.example.RefactoringTarget");
        move.put("targetPackage", "com.example.z195moved");
        ToolResponse moved = registry.callTool("move", move, who);
        String messages = String.valueOf(moved.getError()) + " / " + String.valueOf(moved.getData());
        assertTrue(moved.isSuccess(), () -> "the move after the hand correction must succeed: " + messages);
        assertFalse(messages.contains(OLD_SIGNATURE),
            "no message may name the OLD signature: " + messages);

        // (4) the moved class and the corrected caller, both from disk.
        Path newFile = root.resolve("src/main/java/com/example/z195moved/RefactoringTarget.java");
        assertTrue(Files.exists(newFile), "the class lives under the new package directory");
        String movedText = Files.readString(newFile);
        assertTrue(movedText.contains("int unused"), "the moved class has the new parameter:\n" + movedText);
        assertTrue(movedText.contains("package com.example.z195moved;"),
            "the package line names the new package:\n" + movedText);
        String callerNow = Files.readString(caller);
        assertTrue(callerNow.contains("formatMessage(\"Items\", 5, 42)") && callerNow.contains(MARKER),
            "the caller still holds the hand correction:\n" + callerNow);
        assertTrue(callerNow.contains("z195moved.RefactoringTarget"),
            "the caller now names the moved class:\n" + callerNow);
    }
}
