package org.jawata.mcp.tools.refactoring;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ChangeMethodSignatureTool;
import org.jawata.mcp.tools.UndoRefactoringTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z150, the row's second tool: {@code change_method_signature kind=introduce_parameter_object} ends in a record.
 *
 * <p>Measured on 2026-12-07 before anything was built: asked for getters and no setters, which is the tool's default, JDT writes a
 * class with private fields, one constructor and a getter each, and JDT's conversion to a record takes that class as it stands. The
 * tool stopped one step short of what the class already was. These tests hold that it goes on, that a caller who asked for setters
 * keeps the class and is told why, and that one undo takes all of it back.</p>
 *
 * <p>The fixture is the one the tool's own tests use ({@code ParameterObjectTargets}, called from {@code ParameterObjectDesk} in
 * another file); it was not written for this.</p>
 */
class IntroduceParameterObjectThenRecordTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private ChangeMethodSignatureTool tool;
    private UndoRefactoringTool undoTool;
    private final ObjectMapper mapper = new ObjectMapper();
    private Path pkg;

    @BeforeEach
    void loadTheFixture() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        RefactoringChangeCache cache = new RefactoringChangeCache();
        tool = new ChangeMethodSignatureTool(() -> service, cache);
        undoTool = new UndoRefactoringTool(() -> service, cache, org.jawata.mcp.fixtures.JavaLifecycle.changes(service));
        pkg = service.getProjectRoot().resolve("src/main/java/com/example");
    }

    private ObjectNode asked() {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "introduce_parameter_object");
        args.put("symbol", "com.example.ParameterObjectTargets#describeDelivery");
        args.put("className", "DeliveryAddress");
        return args;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(ToolResponse response) {
        return (Map<String, Object>) response.getData();
    }

    private String flat(String file) throws Exception {
        return Files.readString(pkg.resolve(file), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }

    @Test
    @DisplayName("the parameter object is a record, the method reads its accessors, and the caller in another file still builds it")
    void theParameterObjectIsARecordAndItsCallersFollow() throws Exception {
        ToolResponse response = tool.execute(asked());

        assertTrue(response.isSuccess(), () -> "refused: " + response.getError());
        String address = flat("DeliveryAddress.java");
        String targets = flat("ParameterObjectTargets.java");
        String desk = flat("ParameterObjectDesk.java");
        assertAll(
            () -> assertEquals("record", data(response).get("writtenAs"), "no record, and the answer's reason is: " + data(response).get("whyNotARecord")),
            () -> assertTrue(address.contains("public record DeliveryAddress(String city, String street, int postcode)"),
                "the new type is not the record of the three parameters: " + address),
            () -> assertFalse(address.contains("getCity"), "the record still declares a getter: " + address),
            () -> assertTrue(targets.contains("parameterObject.city() + \"/\" + parameterObject.street() + \"/\" + parameterObject.postcode()"),
                "the method does not read the record's accessors: " + targets),
            () -> assertTrue(desk.contains("targets.describeDelivery(new DeliveryAddress(\"Berlin\", \"Hauptstrasse 1\", 10115))"),
                "THE CROSS-FILE HALF: the caller in another file does not build the record: " + desk),
            () -> assertEquals(Boolean.TRUE, data(response).get("compileVerified"), "the answer does not say the result compiles: " + data(response)),
            () -> assertTrue(String.valueOf(data(response).get("diff")).contains("+public record DeliveryAddress("),
                "the answer's diff does not show the record as the new file: " + data(response).get("diff")),
            () -> assertFalse(data(response).containsKey("whyNotARecord"), "a record was written and the answer gives a reason against one: " + data(response)));
    }

    @Test
    @DisplayName("asked for setters, the caller gets the class with its setters, and the answer says why it is no record")
    void askedForSettersItStaysAClass() throws Exception {
        ToolResponse response = tool.execute(asked().put("setters", true));

        assertTrue(response.isSuccess(), () -> "refused: " + response.getError());
        String address = flat("DeliveryAddress.java");
        assertAll(
            () -> assertEquals("class", data(response).get("writtenAs"), "a record was claimed: " + data(response)),
            () -> assertTrue(address.contains("public class DeliveryAddress") && address.contains("setCity("),
                "the class the caller asked for, with setters, was not written: " + address),
            () -> assertTrue(String.valueOf(data(response).get("whyNotARecord")).contains("setters=true"),
                "the answer does not say that the setters are why: " + data(response).get("whyNotARecord")));
    }

    @Test
    @DisplayName("a staged request is the one change of the class, writes nothing, and says the record needs it applied")
    void aStagedRequestSaysTheRecordNeedsItApplied() throws Exception {
        String before = Files.readString(pkg.resolve("ParameterObjectTargets.java"), StandardCharsets.UTF_8);

        ToolResponse response = tool.execute(asked().put("auto_apply", false));

        assertTrue(response.isSuccess(), () -> "refused: " + response.getError());
        assertAll(
            () -> assertEquals(Boolean.FALSE, data(response).get("applied"), String.valueOf(data(response))),
            () -> assertNotNull(data(response).get("changeId"), "a staged change owes its id: " + data(response)),
            () -> assertEquals("class", data(response).get("writtenAs"), String.valueOf(data(response))),
            () -> assertTrue(String.valueOf(data(response).get("whyNotARecord")).contains("auto_apply"),
                "the answer does not say that the record is written only when the change is applied at once: " + data(response)),
            () -> assertEquals(before, Files.readString(pkg.resolve("ParameterObjectTargets.java"), StandardCharsets.UTF_8), "a staged change wrote the file"),
            () -> assertFalse(Files.exists(pkg.resolve("DeliveryAddress.java")), "a staged change created the new file"));
    }

    @Test
    @DisplayName("ONE undo takes the record and the parameter object back: both files as they were, the new file gone")
    void oneUndoTakesAllOfItBack() throws Exception {
        String targetsBefore = Files.readString(pkg.resolve("ParameterObjectTargets.java"), StandardCharsets.UTF_8);
        String deskBefore = Files.readString(pkg.resolve("ParameterObjectDesk.java"), StandardCharsets.UTF_8);

        ToolResponse response = tool.execute(asked());
        assertTrue(response.isSuccess(), () -> "refused: " + response.getError());
        assertEquals("record", data(response).get("writtenAs"), "PROOF OF LIFE: this test is about undoing the record, and none was written: " + data(response));

        ToolResponse undone = undoTool.execute(mapper.createObjectNode().put("undoChangeId", (String) data(response).get("undoChangeId")));

        assertAll(
            () -> assertTrue(undone.isSuccess(), () -> "the undo was refused: " + undone.getError()),
            () -> assertEquals(targetsBefore, Files.readString(pkg.resolve("ParameterObjectTargets.java"), StandardCharsets.UTF_8),
                "the method's file is not back as it was, byte for byte"),
            () -> assertEquals(deskBefore, Files.readString(pkg.resolve("ParameterObjectDesk.java"), StandardCharsets.UTF_8),
                "the caller's file is not back as it was, byte for byte"),
            () -> assertFalse(Files.exists(pkg.resolve("DeliveryAddress.java")), "the record's file is still there after the undo"));
    }
}
