package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.jawata.mcp.models.CodeAddress;
import org.jawata.mcp.models.NextStep;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

class NavigationAnswersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static String json(Object value) throws Exception {
        return MAPPER.writeValueAsString(value);
    }

    @Test
    void refusalOfKeepsTheCodeMessageHintReasonAndNextStepMap() throws Exception {
        JsonNode arguments = MAPPER.readTree(
            "{\"filePath\":\"/p/A.java\",\"line\":3,\"column\":4,\"symbol\":\"com.example.A.run\"}");
        NextStep step = new NextStep("find_references", CodeAddress.of(arguments),
            "same name, other kind", List.of("newName"));
        ToolResponse response = ToolResponse.preconditionNotMet("does not apply here", "NOT_A_FIELD", step);

        org.jawata.spi.lang.NavigationRefused refused = NavigationAnswers.refusalOf(response);

        assertEquals(response.getError().getCode(), refused.code());
        assertEquals(response.getError().getMessage(), refused.getMessage());
        assertEquals(response.getError().getHint(), refused.hint());
        assertEquals(response.getError().getReason(), refused.reason());
        assertEquals(json(response.getError().getNextStep().rendered()), json(refused.nextStep()));
    }

    @Test
    void refusalOfAnErrorWithoutANextStepHasNoStepMap() {
        ToolResponse response = ToolResponse.symbolNotFound("No symbol found", "com.example.Missing");

        org.jawata.spi.lang.NavigationRefused refused = NavigationAnswers.refusalOf(response);

        assertEquals(response.getError().getCode(), refused.code());
        org.junit.jupiter.api.Assertions.assertNull(refused.nextStep());
    }

    @Test
    void aRefusalBecomesAnErrorResponseWithTheSameFields() {
        org.jawata.spi.lang.NavigationRefused refused = new org.jawata.spi.lang.NavigationRefused(
            "NOT_A_FIELD", "does not apply here", "a hint", "a reason", null);

        ToolResponse response = NavigationAnswers.toResponse(refused);

        assertEquals(false, response.isSuccess());
        assertEquals("NOT_A_FIELD", response.getError().getCode());
        assertEquals("does not apply here", response.getError().getMessage());
        assertEquals("a hint", response.getError().getHint());
        assertEquals("a reason", response.getError().getReason());
    }
}
