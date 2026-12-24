package org.jawata.spi.lang;

/**
 * One reference row. Every component may be null: a null is a key the tool does not render.
 */
public record SymbolRef(String filePath, Integer line, Integer column, Integer endLine, Integer endColumn, String context,
                        String referenceKind, Boolean resolved, String unresolvedReason, Boolean unresolved, Integer offset,
                        Integer length, String method, String name, String qualifiedName, String kind) {
}
