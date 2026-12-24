package org.jawata.spi.lang;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The read-only answers a language gives about its symbols: search, definition and the three kinds of reference. Every answer is
 * carried as plain types, so this package needs nothing from the engine.
 */
public interface SymbolNavigation {

    /** The language these answers are about, such as "java". */
    String language();

    /** The symbols whose names match the query, in the order the language gives them. */
    List<SymbolHit> search(SymbolQuery query);

    /** The symbol at an address, when it resolves. */
    Optional<SymbolHit> definition(String address, String projectKey);

    /** The reference kinds this language answers. */
    Set<ReferenceKind> referenceKinds();

    /** The typed answer for one reference kind: the rows, the total and what the answer is about; a refusal is a NavigationRefused. */
    SymbolRefs references(ReferenceKind kind, SymbolAddress at, ReferenceScope scope);

    /** A search: the name pattern, the kind to keep (null keeps every kind) and the window of rows to return. */
    record SymbolQuery(String pattern, String kind, int window, String projectKey) {
    }

    /** One symbol found; every component may be null when the language does not answer it. */
    record SymbolHit(String name, String kind, String filePath, Boolean binary, Integer line, Integer column,
            String qualifiedName, String packageName, String signature, String type, String containingType,
            String containingTypeQualified) {
    }

    /** The three reference kinds of a language. */
    enum ReferenceKind { REFERENCES, IMPLEMENTATIONS, METHOD_REFERENCES }
}
