package org.jawata.mcp.tools.refactoring;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.DataTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z150 — {@code data kind=class_to_record}. jawata found the data classes that could be records and had no tool that converts one
 * (his word 2026-12-07: "Then this is a bug and needs to be fixed"). The conversion is JDT's; what these tests hold is that the door
 * reaches it: the class becomes a record, the getter calls in ANOTHER file follow, and a class JDT will not convert is refused with a
 * reason and left as it was.
 *
 * <p>The classes are written into the copy of the fixture before it is loaded, so the fixture every other test counts over is not
 * changed by this one.</p>
 */
class ClassToRecordToolTest {

    private static final String READING = """
        package com.example.z150;

        public final class Reading {
            private final String sensor;
            private final int celsius;

            public Reading(String sensor, int celsius) {
                this.sensor = sensor;
                this.celsius = celsius;
            }

            public String getSensor() {
                return sensor;
            }

            public int getCelsius() {
                return celsius;
            }
        }
        """;

    private static final String DESK = """
        package com.example.z150;

        public class ReadingDesk {
            public String describe() {
                Reading reading = new Reading("north", 21);
                return reading.getSensor() + " " + reading.getCelsius();
            }
        }
        """;

    private static final String COUNTER = """
        package com.example.z150;

        public class Counter {
            private int count;

            public int getCount() {
                return count;
            }

            public void increment() {
                count++;
            }
        }
        """;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private DataTool tool;
    private Path pkg;

    @BeforeEach
    void loadTheFixtureWithTheDataClasses() throws Exception {
        Path injected = helper.copyFixture("simple-maven").resolve("src/main/java/com/example/z150");
        Files.createDirectories(injected);
        Files.writeString(injected.resolve("Reading.java"), READING, StandardCharsets.UTF_8);
        Files.writeString(injected.resolve("ReadingDesk.java"), DESK, StandardCharsets.UTF_8);
        Files.writeString(injected.resolve("Counter.java"), COUNTER, StandardCharsets.UTF_8);
        // loadProjectCopy copies over the same destination and keeps the files written above.
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        tool = new DataTool(() -> service, new RefactoringChangeCache());
        pkg = service.getProjectRoot().resolve("src/main/java/com/example/z150");
    }

    private ToolResponse convert(String typeName) {
        ObjectNode args = new ObjectMapper().createObjectNode();
        args.put("kind", "class_to_record");
        args.put("typeName", typeName);
        return tool.execute(args);
    }

    private static String detail(ToolResponse response) {
        return response.getError() == null ? String.valueOf(response.getData())
            : response.getError().getReason() + " / " + response.getError().getCode() + " / " + response.getError().getMessage();
    }

    private String read(String file) throws Exception {
        return Files.readString(pkg.resolve(file), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("an immutable data class becomes a record, and the getter calls in ANOTHER file become the record's accessors")
    void theClassBecomesARecordAndItsCallersFollow() throws Exception {
        ToolResponse response = convert("com.example.z150.Reading");

        assertTrue(response.isSuccess(), () -> "the conversion was refused: " + detail(response));
        String record = read("Reading.java");
        String desk = read("ReadingDesk.java");
        assertAll(
            () -> assertTrue(record.contains("record Reading(String sensor, int celsius)"), "the class is not a record with its two components: " + record),
            () -> assertFalse(record.contains("getSensor") || record.contains("getCelsius"), "the getters a record replaces are still declared: " + record),
            () -> assertTrue(desk.contains("reading.sensor()") && desk.contains("reading.celsius()"),
                "THE CROSS-FILE HALF: the calls of the getters in another file were not rewritten, so the tree would not compile: " + desk),
            () -> assertTrue(desk.contains("new Reading(\"north\", 21)"), "the construction, which a record keeps, was changed: " + desk));
    }

    @Test
    @DisplayName("a class JDT will not convert is refused with a reason, and its file is left as it was")
    void aClassThatIsNoDataCarrierIsRefused() throws Exception {
        String before = read("Counter.java");

        ToolResponse response = convert("com.example.z150.Counter");

        assertAll(
            () -> assertFalse(response.isSuccess(), "a mutable class with behaviour was converted: " + detail(response)),
            () -> assertFalse(response.getError() == null || response.getError().getMessage().isBlank(), "the refusal gives no reason: " + detail(response)),
            // THE REFUSAL MUST BE ABOUT THE CLASS. A door that did not find the class refuses as well, so asking only for a refusal
            // would pass when the name was never resolved.
            () -> assertFalse(java.util.Set.of("SYMBOL_NOT_FOUND", "INVALID_COORDINATES", "FILE_NOT_FOUND")
                    .contains(String.valueOf(response.getError().getCode())) || response.getError().getMessage().contains("'typeName'"),
                "the door refused the NAME it was given and never judged the class: " + detail(response)),
            () -> assertEquals(before, read("Counter.java"), "a refused conversion changed the file"));
    }

    @Test
    @DisplayName("a type that is a record already is refused by name, before JDT is asked")
    void aRecordIsNotConvertedAgain() {
        ToolResponse response = convert("com.example.RecordComponentTargets.Reading");

        assertAll(
            () -> assertFalse(response.isSuccess(), "a record was converted: " + detail(response)),
            () -> assertEquals("ALREADY_A_RECORD", response.getError() == null ? "" : response.getError().getReason(), detail(response)));
    }
}
