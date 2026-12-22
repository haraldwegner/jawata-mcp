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

    public List<String> complete(String before, int limit) {
        if (before == null || limit <= 0) {
            return List.of();
        }
        String prefix = lastWord(before);
        if (prefix.isEmpty()) {
            return List.of();
        }
        Set<String> offered = new LinkedHashSet<>();
        for (WordSource source : sources) {
            for (String candidate : source.candidates(prefix, limit)) {
                if (offered.size() >= limit) {
                    return List.copyOf(offered);
                }
                if (dictionary.contains(candidate) || names.contains(candidate)) {
                    offered.add(candidate);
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
