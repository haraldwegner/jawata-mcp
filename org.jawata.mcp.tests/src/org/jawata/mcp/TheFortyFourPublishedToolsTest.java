package org.jawata.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.change.OperationRegistry;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * THE 44 TOOLS THE PRODUCT PUBLISHES ARE THE 44 IT PUBLISHED BEFORE THE PRODUCER WAS SPLIT (Sprint 28k, E12).
 *
 * <p>E12 divides {@code ShippedTools.build} into the tools that name no language and the contribution of the Java provider, and a
 * client must not be able to tell: the same names, in the same order, with the same input schemas. The record is
 * {@code build/28k-golden-tools.json}, taken from the running engine before the split began. This is the unit-level half of the
 * check; the built dist is held to the same file by {@code build/28k-e2e.sh}.</p>
 *
 * <p>What a client sees is the registry's own published list, not the producer's list: the registry puts the read-only tools first
 * and keeps registration order within each tier, so a producer that reorders its list changes what a truncating client is shown.
 * The comparison therefore runs on the registry's output.</p>
 *
 * <p>The last three tests are the control: the comparison is handed a list with two names swapped, with one schema replaced and with
 * one tool dropped, and must say so each time. A comparison that cannot fail would pass the real list for any reason.</p>
 */
class TheFortyFourPublishedToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode golden() {
        try {
            return JSON.readTree(Files.readString(
                EveryCrossBundlePackageIsImportedTest.repoRoot().resolve("build").resolve("28k-golden-tools.json"),
                StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError("cannot read build/28k-golden-tools.json: " + e + " - this check did NOT run", e);
        }
    }

    /**
     * What a client sees, for the shipped tools built with nothing behind the wiring. BORROW AND RETURN: registering publishes
     * into the process-wide operation registry, which later tests in this JVM would otherwise see (the lesson of
     * {@code ReadOnlyHintAnnotationTest}).
     */
    private static List<Map<String, Object>> published() {
        OperationRegistry operations = OperationRegistry.theRegistry();
        OperationRegistry.Snapshot borrowed = operations.snapshot();
        try {
            ToolRegistry registry = new ToolRegistry();
            InertShippedTools.tools().forEach(registry::register);
            return registry.getToolDefinitions();
        } finally {
            operations.restore(borrowed);
        }
    }

    /** Empty when the list equals the golden in names, order and input schemas; otherwise what differs. */
    private static String difference(List<Map<String, Object>> published, JsonNode golden) {
        List<String> names = new ArrayList<>();
        published.forEach(definition -> names.add(String.valueOf(definition.get("name"))));
        List<String> expected = new ArrayList<>();
        golden.forEach(tool -> expected.add(tool.get("name").asText()));
        if (!names.equals(expected)) {
            return "names or order differ: published " + names + ", golden " + expected;
        }
        List<String> changed = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            JsonNode schema = JSON.valueToTree(published.get(i).get("inputSchema"));
            if (!schema.equals(golden.get(i).get("inputSchema"))) {
                changed.add(names.get(i));
            }
        }
        if (!changed.isEmpty()) {
            return "input schemas differ for " + changed;
        }
        List<String> marked = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            JsonNode goldenCode = golden.get(i).get("code");
            String expectedCode = goldenCode == null ? null : goldenCode.asText();
            String actualCode = codeMark(published.get(i));
            if (expectedCode == null ? actualCode != null : !expectedCode.equals(actualCode)) {
                marked.add(names.get(i));
            }
        }
        return marked.isEmpty() ? "" : "code marks differ for " + marked;
    }

    /** The jawata code mark of a published definition (its _meta's jawata/code), or null for a tool that has none. */
    private static String codeMark(Map<String, Object> definition) {
        Object meta = definition.get("_meta");
        if (!(meta instanceof Map)) {
            return null;
        }
        Object code = ((Map<?, ?>) meta).get("jawata/code");
        return code == null ? null : String.valueOf(code);
    }

    @Test
    @DisplayName("the shipped tools publish the golden: 44 names, in order, with the same input schemas")
    void thePublishedListIsTheGolden() {
        List<Map<String, Object>> published = published();

        assertEquals(55, published.size(), "the product ships the 44 of the split plus plan_steps (S8), plan_board (S10), files, lookup and git (28h D57 (j)), models (28h D57 (c)), hire_wait (28h z30), shell (28h z31), shell_wait (the background shell, 2026-12-02), team (Phase 2b_1 item 6) and publish (28i step 1.9 I3: push, release, delete_ref, ci_rerun)");
        assertEquals("", difference(published, golden()));
    }

    @Test
    @DisplayName("control: two names swapped is seen")
    void aReorderedListIsSeen() {
        List<Map<String, Object>> reordered = new ArrayList<>(published());
        Collections.swap(reordered, 1, 2);

        assertTrue(difference(reordered, golden()).startsWith("names or order differ"),
            "a comparison that cannot see a swap would pass any producer");
    }

    @Test
    @DisplayName("control: a tool that lost its jawata code mark is seen, and named")
    void aChangedJavaMarkIsSeen() {
        List<Map<String, Object>> changed = new ArrayList<>(published());
        int index = -1;
        for (int i = 0; i < changed.size(); i++) {
            if (codeMark(changed.get(i)) != null) {
                index = i;
                break;
            }
        }
        assertTrue(index >= 0, "some published tool carries the jawata code mark");
        String name = String.valueOf(changed.get(index).get("name"));
        Map<String, Object> definition = new LinkedHashMap<>(changed.get(index));
        definition.put("_meta", Map.of());
        changed.set(index, definition);

        String difference = difference(changed, golden());
        assertTrue(difference.startsWith("code marks differ") && difference.contains(name), difference);
    }

    @Test
    @DisplayName("control: a changed input schema is seen, and named")
    void aChangedSchemaIsSeen() {
        List<Map<String, Object>> changed = new ArrayList<>(published());
        Map<String, Object> definition = new LinkedHashMap<>(changed.get(0));
        definition.put("inputSchema", Map.of("type", "object"));
        changed.set(0, definition);

        String difference = difference(changed, golden());
        assertTrue(difference.startsWith("input schemas differ") && difference.contains("health_check"), difference);
    }

    @Test
    @DisplayName("control: a dropped tool is seen")
    void aDroppedToolIsSeen() {
        List<Map<String, Object>> dropped = new ArrayList<>(published());
        dropped.remove(dropped.size() - 1);

        assertFalse(difference(dropped, golden()).isEmpty(), "a tool lost from the list must not pass");
    }

    /**
     * 28h D58 (b): Claude Code keeps the first 4,096 characters of a tool's explanation and drops the rest, so every explanation fits in
     * them, with the names of all its operations (the values of its {@code kind} or {@code action} parameter) before the details.
     */
    @Test
    @DisplayName("every explanation fits in 4,096 characters and names all its operations in its first 1,500")
    void everyExplanationFitsAndNamesItsOperationsFirst() {
        List<String> faults = new ArrayList<>();
        int total = 0;
        for (Map<String, Object> definition : published()) {
            String name = String.valueOf(definition.get("name"));
            String explanation = String.valueOf(definition.get("description"));
            total += explanation.length();
            if (explanation.length() > 4096) {
                faults.add(name + " is " + explanation.length() + " characters");
            }
            String head = explanation.substring(0, Math.min(1500, explanation.length()));
            JsonNode properties = JSON.valueToTree(definition.get("inputSchema")).path("properties");
            for (String selector : new String[] {"kind", "action"}) {
                List<String> missing = new ArrayList<>();
                for (JsonNode operation : properties.path(selector).path("enum")) {
                    if (!head.contains(operation.asText())) {
                        missing.add(operation.asText());
                    }
                }
                if (!missing.isEmpty()) {
                    faults.add(name + " does not name early: " + missing);
                }
            }
        }
        assertEquals("", String.join("\n", faults), "all explanations together are " + total + " characters");
    }

    /**
     * 28h D58 (b): one list is about 55,000 tokens instead of about 87,000, compared as characters: at most 55/87 of the whole list as it
     * stood when the change request was written.
     */
    @Test
    @DisplayName("the whole published list is at most 55/87 of what it was")
    void theWholeListIsTrimmed() throws IOException {
        int now = JSON.writeValueAsString(published()).length();
        int before = 267_739; // measured 2026-11-27, before any trimming
        assertTrue(now <= before * 55 / 87, "the published list is " + now + " characters");
    }
}
