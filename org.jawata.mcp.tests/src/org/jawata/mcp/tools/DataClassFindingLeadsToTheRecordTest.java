package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.domain.Finding;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.CodeAddress;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h z150: a {@code data_class} finding leads to {@code data kind=class_to_record}.
 *
 * <p>The conversion shipped one commit before its route, and the reason was the finder: a finding named the FILE's top-level type,
 * which is the wrong class for every candidate that is a second class in a file or a nested one, and it did not say whether the
 * class's values can change. A cure pointed at such a finding converted something the finding was not about, or was declined.
 * These tests hold the two things the finder now says and the route that follows from them: the finding names the class itself,
 * it names the fields somebody may write, and the address the finding carries is one the door takes and converts.</p>
 *
 * <p>The classes are written into the copy of the fixture, so the counts other tests take over the shared fixture do not move.</p>
 */
class DataClassFindingLeadsToTheRecordTest {

    /** Ledger has behaviour and is no data class. Its nested Line and the second class in its file, Posting, are. */
    private static final String LEDGER = """
        package com.example.z150f;

        public class Ledger {
            private int entries;

            public void add() {
                entries++;
            }

            public static class Line {
                private final String text;
                private final int amount;

                public Line(String text, int amount) {
                    this.text = text;
                    this.amount = amount;
                }

                public String getText() {
                    return text;
                }

                public int getAmount() {
                    return amount;
                }
            }
        }

        class Posting {
            private final String account;
            private final int cents;

            Posting(String account, int cents) {
                this.account = account;
                this.cents = cents;
            }

            String getAccount() {
                return account;
            }

            int getCents() {
                return cents;
            }
        }
        """;

    /** Fields anybody may write: a data class, and no record yet. */
    private static final String PARCEL = """
        package com.example.z150f;

        public class Parcel {
            public String label;
            int grams;
        }
        """;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private final ObjectMapper mapper = new ObjectMapper();
    private Path pkg;

    @BeforeEach
    void loadTheFixtureWithTheDataClasses() throws Exception {
        Path injected = helper.copyFixture("simple-maven").resolve("src/main/java/com/example/z150f");
        Files.createDirectories(injected);
        Files.writeString(injected.resolve("Ledger.java"), LEDGER, StandardCharsets.UTF_8);
        Files.writeString(injected.resolve("Parcel.java"), PARCEL, StandardCharsets.UTF_8);
        service = helper.loadProjectCopy("simple-maven");
        pkg = service.getProjectRoot().resolve("src/main/java/com/example/z150f");
    }

    /** The data_class findings of one file of the injected package, as the detector answers them. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> findingsIn(String file) {
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "data_class");
        args.put("maxResults", 5000);
        ToolResponse answered = ModernizationSmells.dataClass().detect(service, args);
        assertTrue(answered.isSuccess(), () -> "the detector did not answer: " + answered.getError());
        List<Map<String, Object>> all = (List<Map<String, Object>>) ((Map<String, Object>) answered.getData()).get("findings");
        return all.stream().filter(f -> String.valueOf(f.get("filePath")).endsWith("z150f/" + file)).toList();
    }

    private Map<String, Object> findingOf(String file, String symbol) {
        return findingsIn(file).stream().filter(f -> symbol.equals(f.get("symbol"))).findFirst()
            .orElseThrow(() -> new AssertionError("no data_class finding carries the symbol " + symbol + "; found: " + findingsIn(file)));
    }

    /** The door called with exactly what the finding carries, the way a reader of the finding would call it. */
    private ToolResponse converted(Map<String, Object> finding) {
        CodeAddress address = CodeAddress.of(new Finding("data_class", (String) finding.get("filePath"),
            finding.get("line") instanceof Integer line ? line : -1, -1, "info", String.valueOf(finding.get("message")),
            (String) finding.get("symbol")));
        ObjectNode args = mapper.createObjectNode();
        args.put("kind", "class_to_record");
        address.arguments().forEach((key, value) -> args.put(key, String.valueOf(value)));
        return new DataTool(() -> service, new RefactoringChangeCache()).execute(args);
    }

    @Test
    @DisplayName("a finding names the class it is about: the nested class and the second class in the file, never the file's own class")
    void theFindingNamesTheClassItIsAbout() {
        Set<String> symbols = new TreeSet<>();
        findingsIn("Ledger.java").forEach(f -> symbols.add(String.valueOf(f.get("symbol"))));

        assertEquals(Set.of("com.example.z150f.Ledger.Line", "com.example.z150f.Posting"), symbols,
            "Ledger.java holds two data classes, a nested one and a second top-level one, and Ledger itself has behaviour. A finding that"
                + " names com.example.z150f.Ledger points every cure at the one class in the file that is no data class");
    }

    @Test
    @DisplayName("a class nobody can write is offered the conversion by name; one with writable fields is told which fields and gets no such offer")
    void theFindingSaysWhetherTheValuesCanChange() {
        String ready = String.valueOf(findingOf("Ledger.java", "com.example.z150f.Posting").get("message"));
        String notYet = String.valueOf(findingOf("Parcel.java", "com.example.z150f.Parcel").get("message"));

        assertAll(
            () -> assertTrue(ready.contains("data kind=class_to_record"), "the finding does not name the tool that makes the record: " + ready),
            () -> assertTrue(notYet.contains("[label, grams]") && notYet.contains("written from outside"),
                "the finding does not name the fields somebody may write: " + notYet),
            () -> assertFalse(notYet.contains("data kind=class_to_record"), "a class with writable fields is offered the conversion, which declines it: " + notYet));
    }

    @Test
    @DisplayName("the address a finding carries drives the conversion: the second class in the file becomes a record, and so does the nested one")
    void theFindingsOwnAddressDrivesTheConversion() throws Exception {
        ToolResponse posting = converted(findingOf("Ledger.java", "com.example.z150f.Posting"));
        assertTrue(posting.isSuccess(), () -> "the door did not take the address of its own finding: " + posting.getError());
        ToolResponse line = converted(findingOf("Ledger.java", "com.example.z150f.Ledger.Line"));
        assertTrue(line.isSuccess(), () -> "the door did not take the address of a nested class's finding: " + line.getError());

        String ledger = Files.readString(pkg.resolve("Ledger.java"), StandardCharsets.UTF_8).replaceAll("\\s+", " ");
        assertAll(
            () -> assertTrue(ledger.contains("record Posting(String account, int cents)"), "the second class in the file is no record: " + ledger),
            () -> assertTrue(ledger.contains("record Line(String text, int amount)"), "the nested class is no record: " + ledger),
            () -> assertTrue(ledger.contains("public class Ledger {") && ledger.contains("entries++;"),
                "the file's own class, which no finding was about, was changed: " + ledger));
    }

    @Test
    @DisplayName("a class with writable fields is declined with a reason and left as it was")
    void aClassWithWritableFieldsIsDeclined() throws Exception {
        String before = Files.readString(pkg.resolve("Parcel.java"), StandardCharsets.UTF_8);

        ToolResponse parcel = converted(findingOf("Parcel.java", "com.example.z150f.Parcel"));

        assertAll(
            () -> assertFalse(parcel.isSuccess(), "a class whose fields anybody may write was made a record: " + parcel.getData()),
            () -> assertFalse(parcel.getError() == null || parcel.getError().getMessage().isBlank(), "the refusal gives no reason"),
            // THE REFUSAL MUST BE ABOUT THE CLASS, not about the address: a door that could not find what the finding names
            // refuses as well, and a test that only asks for a refusal passes on that one too.
            () -> assertFalse(Set.of("SYMBOL_NOT_FOUND", "INVALID_COORDINATES", "FILE_NOT_FOUND").contains(String.valueOf(parcel.getError().getCode()))
                    || parcel.getError().getMessage().contains("'typeName'"),
                "the door refused the ADDRESS its own finding carries, which is the defect this route was held back for: " + parcel.getError()),
            () -> assertEquals(before, Files.readString(pkg.resolve("Parcel.java"), StandardCharsets.UTF_8), "a declined conversion changed the file"));
    }
}
