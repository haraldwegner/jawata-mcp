package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.Sweeps;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

class FindQualityIssueDigestTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private FindQualityIssueTool tool;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        mapper = new ObjectMapper();
        tool = new FindQualityIssueTool(() -> service);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sweep(String key, Object value) {
        ObjectNode args = mapper.createObjectNode();
        args.put("family", "fowler");
        if (value instanceof Boolean b) {
            args.put(key, b);
        } else if (value instanceof Integer i) {
            args.put(key, i);
        }
        ToolResponse r = Sweeps.run(tool, args);
        assertTrue(r.isSuccess(), () -> "got: " + r.getError());
        return (Map<String, Object>) r.getData();
    }

    @SuppressWarnings("unchecked")
    private int fullTotal() {
        Map<String, Object> all = sweep("full", true);
        int total = ((List<?>) all.get("findings")).size();
        assertTrue(total > 10, "the fixture must yield more than the digest size, got " + total);
        return total;
    }

    @Test
    @DisplayName("a family sweep answers with counts per kind and the top findings, not every finding")
    @SuppressWarnings("unchecked")
    void defaultIsADigest() {
        int total = fullTotal();
        Map<String, Object> data = sweep("none", null);

        assertEquals(10, ((List<?>) data.get("findings")).size(), "only the top findings are listed");
        assertEquals(total, ((Number) data.get("count")).intValue(), "count is the true total");
        assertEquals(Boolean.TRUE, data.get("truncated"));
        Map<String, Integer> byKind = (Map<String, Integer>) data.get("byKind");
        assertNotNull(byKind, "counts per kind accompany the top findings");
        assertEquals(total, byKind.values().stream().mapToInt(Integer::intValue).sum(),
            "byKind counts every finding, not the listed ones");
        assertTrue(String.valueOf(data.get("hint")).contains("full"), "the hint names the parameter for the rest");
    }

    @Test
    @DisplayName("the top findings are the highest severity ones")
    @SuppressWarnings("unchecked")
    void topIsBySeverity() {
        fullTotal();
        List<Map<String, Object>> top = (List<Map<String, Object>>) sweep("none", null).get("findings");
        Map<String, Integer> rank = Map.of("error", 3, "warning", 2, "info", 1);
        for (int i = 1; i < top.size(); i++) {
            assertTrue(rank.getOrDefault(String.valueOf(top.get(i - 1).get("severity")), 0)
                    >= rank.getOrDefault(String.valueOf(top.get(i).get("severity")), 0),
                "severity never rises down the list at " + i);
        }
    }

    @Test
    @DisplayName("full=true returns every finding")
    void fullReturnsEverything() {
        int total = fullTotal();
        Map<String, Object> data = sweep("full", true);

        assertEquals(total, ((List<?>) data.get("findings")).size());
        assertFalse(Boolean.TRUE.equals(data.get("truncated")));
    }

    @Test
    @DisplayName("an explicit limit still pages as before")
    void explicitLimitStillPages() {
        int total = fullTotal();
        Map<String, Object> data = sweep("limit", 15);

        assertEquals(15, ((List<?>) data.get("findings")).size());
        assertEquals(total, ((Number) data.get("count")).intValue());
    }
}
