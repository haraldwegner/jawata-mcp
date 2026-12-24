package org.jawata.spi.lang;

import java.util.List;

/** The typed answer for one reference kind: the rows, the total and what the answer is about. */
public record SymbolRefs(List<SymbolRef> rows, int total, boolean truncated, Subject subject) {

    public SymbolRefs {
        rows = List.copyOf(rows);
    }

    /** What the answer is about: the symbol, and what was searched to find it. */
    public record Subject(String symbol, String symbolKind, String containingType, Integer overloadsSearched, Boolean isInterface,
                          String method, String declaringType, List<String> skippedFiles) {

        public Subject {
            skippedFiles = skippedFiles == null ? List.of() : List.copyOf(skippedFiles);
        }
    }
}
