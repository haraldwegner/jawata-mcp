package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jawata.mcp.models.CodeAddress;
import org.jawata.mcp.models.NextStep;
import org.jawata.mcp.models.ResponseMeta;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

class NavigationAnswersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String json(Object value) throws Exception {
        return MAPPER.writeValueAsString(value);
    }

    private static ToolResponse roundTrip(ToolResponse original) {
        return NavigationAnswers.toResponse(NavigationAnswers.of(original));
    }

    @Test
    void successWithDataAndFullMetaRoundTrips() throws Exception {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("first", 1);
        data.put("second", "two");
        ResponseMeta meta = ResponseMeta.builder()
            .totalCount(3)
            .returnedCount(2)
            .truncated(true)
            .suggestedNextTools(List.of("find_references"))
            .verbosity("full")
            .steering("go on with the refactor tool")
            .build();
        ToolResponse original = ToolResponse.success(data, meta)
            .withSearched(Map.of("java", Map.of("projects", List.of("p"))));

        assertEquals(json(original), json(roundTrip(original)));
    }

    @Test
    void symbolNotFoundRoundTrips() throws Exception {
        ToolResponse original = ToolResponse.symbolNotFound("No symbol found", "com.example.Missing");

        assertEquals(json(original), json(roundTrip(original)));
    }

    @Test
    void invalidParameterWithReasonCodeRoundTrips() throws Exception {
        ToolResponse original = ToolResponse.invalidParameter("line", "must be zero or more", "NEGATIVE_LINE");

        assertEquals(json(original), json(roundTrip(original)));
    }

    @Test
    void ofSuccessKeepsTheSameDataInstance() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("key", "value");
        ToolResponse response = ToolResponse.success(data);

        assertSame(response.getData(), NavigationAnswers.of(response).data());
    }

    @Test
    void preconditionNotMetWithNextStepRoundTrips() throws Exception {
        JsonNode arguments = MAPPER.readTree(
            "{\"filePath\":\"/p/A.java\",\"line\":3,\"column\":4,\"symbol\":\"com.example.A.run\"}");
        NextStep step = new NextStep("find_references", CodeAddress.of(arguments),
            "same name, other kind", List.of("newName"));
        ToolResponse original = ToolResponse.preconditionNotMet("does not apply here", "NOT_A_FIELD", step);

        ToolResponse rebuilt = roundTrip(original);

        assertEquals(json(original), json(rebuilt));
        assertEquals(json(original.getError().getNextStep()), json(rebuilt.getError().getNextStep()));
    }
}
