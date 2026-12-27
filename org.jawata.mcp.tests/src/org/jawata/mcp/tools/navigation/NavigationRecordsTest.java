package org.jawata.mcp.tools.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;
import org.junit.jupiter.api.Test;

class NavigationRecordsTest {

    private static SymbolRef ref(String name) {
        return new SymbolRef("F.java", 1, 2, null, null, null, null, null, null, null, null, null, null, name, null, null);
    }

    private static SymbolRefs.Subject subjectWithSkippedFiles(List<String> skippedFiles) {
        return new SymbolRefs.Subject("s", null, null, null, null, null, null, skippedFiles);
    }

    @Test
    void rowsGivenToSymbolRefsAreCopied() {
        List<SymbolRef> source = new ArrayList<>(List.of(ref("a")));
        SymbolRefs refs = new SymbolRefs(source, 1, false, subjectWithSkippedFiles(null));
        source.add(ref("b"));
        assertEquals(1, refs.rows().size());
    }

    @Test
    void rowsOfSymbolRefsAreUnmodifiable() {
        SymbolRefs refs = new SymbolRefs(new ArrayList<>(List.of(ref("a"))), 1, false, subjectWithSkippedFiles(null));
        assertThrows(UnsupportedOperationException.class, () -> refs.rows().add(ref("c")));
    }

    @Test
    void subjectWithNullSkippedFilesAnswersEmptyList() {
        assertEquals(List.of(), subjectWithSkippedFiles(null).skippedFiles());
    }

    @Test
    void navigationRefusedAnswersItsParts() {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("tool", "search_symbols");
        NavigationRefused e = new NavigationRefused("code", "msg", "hint", "reason", step);
        assertEquals("code", e.code());
        assertEquals("msg", e.getMessage());
        assertEquals("hint", e.hint());
        assertEquals("reason", e.reason());
        assertEquals(step, e.nextStep());
        assertThrows(UnsupportedOperationException.class, () -> e.nextStep().put("k", 1));
    }
}
