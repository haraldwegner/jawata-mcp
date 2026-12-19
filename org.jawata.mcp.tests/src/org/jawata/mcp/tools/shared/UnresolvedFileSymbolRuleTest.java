package org.jawata.mcp.tools.shared;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/** The rule that a request naming a symbol without a position is about the symbol, not about its file. */
class UnresolvedFileSymbolRuleTest {

    @Test
    void symbolWithoutPositionNamesASymbolWithoutAPosition() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"symbol\":\"a.B\"}");
        assertTrue(UnresolvedFile.namesASymbolWithoutAPosition(arguments));
    }

    @Test
    void typeNameWithoutPositionNamesASymbolWithoutAPosition() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"typeName\":\"a.B\"}");
        assertTrue(UnresolvedFile.namesASymbolWithoutAPosition(arguments));
    }

    @Test
    void symbolWithLineAndColumnDoesNotNameASymbolWithoutAPosition() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"symbol\":\"a.B\",\"line\":1,\"column\":2}");
        assertFalse(UnresolvedFile.namesASymbolWithoutAPosition(arguments));
    }

    @Test
    void symbolWithOnlyLineNamesASymbolWithoutAPosition() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"symbol\":\"a.B\",\"line\":1}");
        assertTrue(UnresolvedFile.namesASymbolWithoutAPosition(arguments));
    }

    @Test
    void neitherSymbolNorTypeNameDoesNotNameASymbol() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"filePath\":\"/x/A.java\"}");
        assertFalse(UnresolvedFile.namesASymbolWithoutAPosition(arguments));
    }

    @Test
    void aBlankSymbolDoesNotNameASymbol() throws Exception {
        JsonNode arguments = new ObjectMapper().readTree("{\"symbol\":\"  \"}");
        assertFalse(UnresolvedFile.namesASymbolWithoutAPosition(arguments));
    }
}
