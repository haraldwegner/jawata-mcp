package org.jawata.spi.lang;

import java.util.List;

/**
 * A type name that two or more loaded projects declare in their own sources, asked without a project key that says which one is meant
 * (row 28i-R11main-7). It carries data only: the name and, per declaring project, the project key and the file of the declaration.
 * The tool layer renders it as the refusal {@code AMBIGUOUS_TYPE}.
 */
public class AmbiguousTypeName extends RuntimeException {

    /** The error code a tool answers with for this refusal. */
    public static final String CODE = "AMBIGUOUS_TYPE";

    /** One declaration of the type: the key of the project that holds it and the file it is declared in. */
    public record Candidate(String projectKey, String filePath) {
    }

    private final String typeName;
    private final List<Candidate> candidates;

    /**
     * Builds the refusal, passing its message to {@link RuntimeException} and keeping an
     * unmodifiable copy of the candidate list.
     *
     * @param typeName   the type name that was asked for
     * @param candidates one declaration per loaded project that holds the type
     */
    public AmbiguousTypeName(String typeName, List<Candidate> candidates) {
        super(message(typeName, candidates));
        this.typeName = typeName;
        this.candidates = List.copyOf(candidates);
    }

    /** The type name that was asked for. */
    public String typeName() {
        return typeName;
    }

    /** The declarations, one per holding project; an unmodifiable list. */
    public List<Candidate> candidates() {
        return candidates;
    }

    private static String message(String typeName, List<Candidate> candidates) {
        StringBuilder text = new StringBuilder();
        text.append(candidates.size()).append(" loaded projects declare the type '").append(typeName).append("': ");
        for (int i = 0; i < candidates.size(); i++) {
            if (i > 0) {
                text.append(", ");
            }
            text.append(candidates.get(i).projectKey()).append(" (").append(candidates.get(i).filePath()).append(')');
        }
        text.append(". Pass projectKey with the one you mean, or filePath of a file in it.");
        return text.toString();
    }
}
