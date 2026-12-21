package org.jawata.mcp.models;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import org.jawata.spi.lang.AmbiguousTypeName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Row 28i-R11main-7, P3 Step 3: a type name two loaded projects declare is refused as AMBIGUOUS_TYPE naming the keys that settle it,
 * however deep the exception sits in the cause chain (executeWithTimeout wraps exceptions); every other exception answers as before.
 */
class AmbiguousTypeRefusalTest {

    private static AmbiguousTypeName ambiguous() {
        return new AmbiguousTypeName("com.example.SharedHelper", List.of(
            new AmbiguousTypeName.Candidate("keyA", "/x/a/SharedHelper.java"),
            new AmbiguousTypeName.Candidate("keyB", "/x/b/SharedHelper.java")));
    }

    @Test
    @DisplayName("an AmbiguousTypeName two wrappers deep answers AMBIGUOUS_TYPE with both keys and the candidates as data")
    void anAmbiguousTypeTwoWrappersDeepIsRefusedWithItsCandidates() {
        Throwable wrapped = new RuntimeException("outer", new IllegalStateException("middle", ambiguous()));

        ToolResponse response = ToolResponse.internalError(wrapped);

        ErrorInfo error = response.getError();
        Object data = response.getData();
        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertEquals("AMBIGUOUS_TYPE", error.getCode(), "THE CLAIM: the code is AMBIGUOUS_TYPE, not INTERNAL_ERROR"),
            () -> assertTrue((error.getMessage() + " " + error.getHint()).contains("keyA"), error.getMessage()),
            () -> assertTrue((error.getMessage() + " " + error.getHint()).contains("keyB"), error.getMessage()),
            () -> assertInstanceOf(Map.class, data),
            () -> assertEquals("com.example.SharedHelper", ((Map<?, ?>) data).get("typeName")),
            () -> {
                Object candidates = ((Map<?, ?>) data).get("candidates");
                assertInstanceOf(List.class, candidates);
                List<?> list = (List<?>) candidates;
                assertEquals(2, list.size());
                Map<?, ?> first = assertInstanceOf(Map.class, list.get(0));
                Map<?, ?> second = assertInstanceOf(Map.class, list.get(1));
                assertEquals("keyA", first.get("projectKey"));
                assertEquals("/x/a/SharedHelper.java", first.get("filePath"));
                assertEquals("keyB", second.get("projectKey"));
                assertEquals("/x/b/SharedHelper.java", second.get("filePath"));
            });
    }

    @Test
    @DisplayName("a plain RuntimeException still answers the internal error with its class name")
    void aPlainExceptionStillAnswersTheInternalError() {
        RuntimeException plain = new RuntimeException("boom");

        ToolResponse response = ToolResponse.internalError(plain);

        ErrorInfo expected = ErrorInfo.internalError("x");
        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertEquals(expected.getCode(), response.getError().getCode()),
            () -> assertTrue(response.getError().getMessage().contains("RuntimeException: boom"), response.getError().getMessage()));
    }

    @Test
    @DisplayName("a CancellationException still answers OPERATION_CANCELLED")
    void aCancellationStillAnswersOperationCancelled() {
        ToolResponse response = ToolResponse.internalError(new CancellationException("stop"));

        assertEquals("OPERATION_CANCELLED", response.getError().getCode());
    }
}
