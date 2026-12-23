package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The notice that ships with the bundled word list. It is read through the class path only, never
 * from /usr/share, so the check is the same on every machine.
 */
class WordsNoticeTest {

    private static final String RESOURCE = "/complete/NOTICE-words.txt";
    private static final String WAMERICAN =
        "== wamerican (Debian package), copyright file /usr/share/doc/wamerican/copyright ==";
    private static final String WBRITISH =
        "== wbritish (Debian package), copyright file /usr/share/doc/wbritish/copyright ==";
    private static final List<String> SENTENCES = List.of(
        "Copyright 2000-2011 by Kevin Atkinson",
        "Copyright 1993, Geoff Kuenning, Granada Hills, CA",
        "Copyright (c) J Ross Beresford 1993-1999. All Rights Reserved.",
        "WordNet 1.6 Copyright 1997 by Princeton University.");
    private static final String LAST_LINE =
        "words.txt is the lowercased, sorted union (modified) of the two lists above.";
    private static final String TIER_SENTENCE =
        "words-ranked.txt is the same words ordered by the SCOWL size tiers (modified): size 10 first, then sizes 20, 35, 40 and 50, then any word in none of them; inside a size, shorter words first, then alphabetical.";

    private static List<String> notice() throws IOException {
        try (InputStream in = WordsNoticeTest.class.getResourceAsStream(RESOURCE)) {
            assertNotNull(in, "the notice resource is missing from the class path: " + RESOURCE);
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            List<String> lines = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
            return lines;
        }
    }

    /** The text after a heading, up to the next heading or the end of the notice. */
    private static String sectionAfter(List<String> lines, String heading) {
        int start = lines.indexOf(heading);
        assertTrue(start >= 0, "heading missing: " + heading);
        StringBuilder body = new StringBuilder();
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("== ") && line.endsWith(" ==")) {
                break;
            }
            body.append(line).append('\n');
        }
        return body.toString();
    }

    @Test
    void theNoticeIsOnTheClassPath() throws IOException {
        notice();
    }

    @Test
    void theWamericanHeadingIsPresent() throws IOException {
        assertTrue(notice().contains(WAMERICAN), "heading missing: " + WAMERICAN);
    }

    @Test
    void theWbritishHeadingIsPresent() throws IOException {
        assertTrue(notice().contains(WBRITISH), "heading missing: " + WBRITISH);
    }

    @Test
    void eachSectionHoldsTheFourSentencesWordForWord() throws IOException {
        List<String> lines = notice();
        for (String heading : List.of(WAMERICAN, WBRITISH)) {
            String body = sectionAfter(lines, heading);
            for (String sentence : SENTENCES) {
                assertTrue(body.contains(sentence), heading + " lacks the sentence: " + sentence);
            }
        }
    }

    @Test
    void theLastNonEmptyLineIsThePmSentence() throws IOException {
        String last = null;
        for (String line : notice()) {
            if (!line.isBlank()) {
                last = line;
            }
        }
        assertEquals(LAST_LINE, last);
    }

    @Test
    void theNoticeNamesNoCreativeCommonsShareAlikeSource() throws IOException {
        for (String line : notice()) {
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            assertTrue(!lower.contains("hermitdave"), line);
            assertTrue(!lower.contains("hermit dave"), line);
            assertTrue(!lower.contains("cc-by-sa"), line);
        }
    }

    @Test
    void theNoticeStatesTheTierOrderJustAboveTheClosingSentence() throws IOException {
        List<String> nonEmpty = new ArrayList<>();
        for (String line : notice()) {
            if (!line.isBlank()) {
                nonEmpty.add(line);
            }
        }
        assertEquals(LAST_LINE, nonEmpty.get(nonEmpty.size() - 1));
        assertEquals(TIER_SENTENCE, nonEmpty.get(nonEmpty.size() - 2));
    }

    @Test
    void theNoticeHoldsTheUpstreamAtkinsonAndTitzePassages() throws IOException {
        List<String> stripped = notice().stream().map(String::strip).toList();
        for (String required : List.of(
            "Copyright 2000-2018 by Kevin Atkinson",
            "Copyright 2000-2016 by Kevin Atkinson",
            "Copyright 2016 by Benjamin Titze")) {
            assertTrue(stripped.contains(required), "the notice lacks the line: " + required);
        }
    }
}
