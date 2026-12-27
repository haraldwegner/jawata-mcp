package org.jawata.mcp.complete;

import java.util.List;

/**
 * One source of words for a prefix. Candidates are best first, never more than {@code limit},
 * and never the prefix itself.
 */
public interface WordSource {

    List<String> candidates(String prefix, int limit);
}
