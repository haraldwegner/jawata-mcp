package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class RankedWordsTiersTest {

    private static List<String> lines(String resource) throws IOException {
        List<String> out = new ArrayList<>();
        try (InputStream in = RankedWordsTiersTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, resource);
            try (BufferedReader reader =
                    new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String word = line.strip();
                    if (!word.isEmpty()) {
                        out.add(word);
                    }
                }
            }
        }
        return out;
    }

    @Test
    void everyWordOfTheDictionaryIsRankedExactlyOnce() throws IOException {
        List<String> words = lines("/complete/words.txt");
        List<String> ranked = lines("/complete/words-ranked.txt");
        assertEquals(words.size(), ranked.size(), "number of lines");
        assertEquals(new HashSet<>(words), new HashSet<>(ranked), "same set of words");
        assertEquals(ranked.size(), new HashSet<>(ranked).size(), "no word twice");
    }

    @Test
    void theFirstWordIsOfTierOne() throws IOException {
        List<String> ranked = lines("/complete/words-ranked.txt");
        assertEquals("a", ranked.get(0), "first word");
    }

    @Test
    void aSizeTenWordComesBeforeASizeThirtyFiveOnlyWord() throws IOException {
        List<String> ranked = lines("/complete/words-ranked.txt");
        int sizeTen = ranked.indexOf("misunderstanding");
        int sizeThirtyFive = ranked.indexOf("abaci");
        assertNotEquals(-1, sizeTen, "misunderstanding found");
        assertNotEquals(-1, sizeThirtyFive, "abaci found");
        assertTrue(sizeTen < sizeThirtyFive,
                "misunderstanding (smallest size 10) before abaci (smallest size 35)");
    }
}
