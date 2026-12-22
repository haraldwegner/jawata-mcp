package org.jawata.spi.lang;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** The answer for one reference kind, from the call's own arguments. */
    NavigationAnswer references(ReferenceKind kind, Map<String, Object> arguments);

    /** A search: the name pattern, the kind to keep (null keeps every kind) and the window of rows to return. */
    record SymbolQuery(String pattern, String kind, int window, String projectKey) {
    }

    /** One symbol found, as a row whose keys keep their insertion order. */
    record SymbolHit(Map<String, Object> row) {

        public SymbolHit {
            row = Collections.unmodifiableMap(new LinkedHashMap<>(row));
        }

        public String name() {
            return (String) row.get("name");
        }

        public String kind() {
            return (String) row.get("kind");
        }

        public Boolean binary() {
            return (Boolean) row.get("binary");
        }
    }

    /** The three reference kinds of a language. */
    enum ReferenceKind { REFERENCES, IMPLEMENTATIONS, METHOD_REFERENCES }

    /**
     * An answer carried losslessly: the success flag, the data, every meta field and, for an error, every error field with its next
     * step as the wire map.
     */
    record NavigationAnswer(boolean success, Object data, Meta meta, Error error) {

        /** The meta fields of a response, in the order of the response's own fields. */
        public record Meta(Integer totalCount, Integer returnedCount, Boolean truncated, List<String> suggestedNextTools,
                           String verbosity, String steering, Map<String, Object> searched) {
        }

        /** The error fields of a response; {@code nextStep} is the step's wire map, or null when there is none. */
        public record Error(String code, String message, String hint, String reason, Map<String, Object> nextStep) {
        }
    }
}
