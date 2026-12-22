package org.jawata.mcp.complete;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The package's one public verb: the words to offer after the text before the cursor. The prefix
 * is the text's last word. The sources are merged in priority order, and every candidate passes
 * the typo guard: it is offered only if the dictionary or a project name holds it.
 */
public final class NextWords {

    private final List<WordSource> sources;
    private final ProjectNames names;
    private final Dictionary dictionary;

    public NextWords(List<WordSource> sourcesInPriority, ProjectNames names, Dictionary dictionary) {
        this.sources = List.copyOf(sourcesInPriority);
        this.names = names;
        this.dictionary = dictionary;
    }

    /**
     * The words to offer after {@code before}. A non-null {@code prefix} is used as given; a null one is the last word of
     * {@code before}, which is empty after a space or punctuation. Every source is asked for all its candidates, the typo guard
     * is applied, and the answer is cut at {@code limit} after the guard.
     */
    public List<String> complete(String before, String prefix, int limit) {
        if (before == null || limit <= 0) {
            return List.of();
        }
        String chosen = prefix != null ? prefix : lastWord(before);
        Set<String> offered = new LinkedHashSet<>();
        for (WordSource source : sources) {
            for (String candidate : source.candidates(chosen, Integer.MAX_VALUE)) {
                if (dictionary.contains(candidate) || names.contains(candidate)) {
                    offered.add(candidate);
                    if (offered.size() >= limit) {
                        return List.copyOf(offered);
                    }
                }
            }
        }
        return List.copyOf(offered);
    }

    private static String lastWord(String before) {
        int start = before.length();
        while (start > 0) {
            char c = before.charAt(start - 1);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '\'') {
                start--;
            } else {
                break;
            }
        }
        return before.substring(start);
    }
}
