package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ByteLevelBpe on a small synthetic tokenizer.json written into a temporary folder. */
class ByteLevelBpeTest {

    @TempDir
    Path dir;

    static final String SP = "\u0120";
    static final String NL = "\u010A";

    static final String MERGES_AS_STRINGS = "\"" + SP + " t\",\"h e\",\"" + SP + "t he\",\"" + SP + " " + SP + "\"";
    static final String MERGES_AS_ARRAYS = "[\"" + SP + "\",\"t\"],[\"h\",\"e\"],[\"" + SP + "t\",\"he\"],[\"" + SP + "\",\"" + SP + "\"]";

    /** The GPT-2 bytes_to_unicode table: printable bytes map to themselves, the others to 256 upward. */
    static Map<Integer, Character> byteChars() {
        List<Integer> bs = new ArrayList<>();
        for (int b = '!'; b <= '~'; b++) bs.add(b);
        for (int b = 0xA1; b <= 0xAC; b++) bs.add(b);
        for (int b = 0xAE; b <= 0xFF; b++) bs.add(b);
        Map<Integer, Character> map = new LinkedHashMap<>();
        for (int b : bs) map.put(b, (char) b);
        int n = 0;
        for (int b = 0; b < 256; b++) {
            if (!map.containsKey(b)) {
                map.put(b, (char) (256 + n));
                n++;
            }
        }
        return map;
    }

    /** The vocabulary of the 256 byte characters, in byte order, plus the given extra tokens. */
    static Map<String, Integer> vocab(String... extra) {
        Map<String, Integer> vocab = new LinkedHashMap<>();
        Map<Integer, Character> chars = byteChars();
        for (int b = 0; b < 256; b++) {
            vocab.put(String.valueOf(chars.get(b)), vocab.size());
        }
        for (String token : extra) {
            vocab.put(token, vocab.size());
        }
        return vocab;
    }

    static Map<String, Integer> standardVocab() {
        return vocab(SP + "t", "he", SP + "the", SP + SP);
    }

    /** A tokenizer.json text holding the vocabulary and the merges given as JSON text. */
    static String json(Map<String, Integer> vocab, String mergesJson) {
        StringBuilder v = new StringBuilder();
        for (Map.Entry<String, Integer> e : vocab.entrySet()) {
            if (v.length() > 0) v.append(',');
            String key = e.getKey().replace("\\", "\\\\").replace("\"", "\\\"");
            v.append('"').append(key).append("\":").append(e.getValue());
        }
        return "{\"model\":{\"type\":\"BPE\",\"vocab\":{" + v + "},\"merges\":[" + mergesJson + "]},\"added_tokens\":[]}";
    }

    Path write(String name, Map<String, Integer> vocab, String mergesJson) throws IOException {
        Path file = dir.resolve(name);
        Files.writeString(file, json(vocab, mergesJson), StandardCharsets.UTF_8);
        return file;
    }

    ByteLevelBpe standard() throws IOException {
        return ByteLevelBpe.read(write("tokenizer.json", standardVocab(), MERGES_AS_STRINGS));
    }

    static long idOf(Map<String, Integer> vocab, String token) {
        return vocab.get(token);
    }

    static long[] concat(long[] a, long[] b) {
        long[] out = new long[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Test
    void encodesTheWordThroughTheMergesOfItsPieces() throws IOException {
        Map<String, Integer> v = standardVocab();
        assertArrayEquals(new long[] {idOf(v, "t"), idOf(v, "he")}, standard().encode("the"));
    }

    @Test
    void encodesASpaceAndWordAsTheOneSpaceWordToken() throws IOException {
        Map<String, Integer> v = standardVocab();
        ByteLevelBpe bpe = standard();
        assertArrayEquals(new long[] {idOf(v, SP + "the")}, bpe.encode(" the"));
        assertEquals(" the", bpe.token((int) idOf(v, SP + "the")));
    }

    @Test
    void twoSpacesBeforeAWordSplitTheFirstSpaceAlone() throws IOException {
        Map<String, Integer> v = standardVocab();
        assertArrayEquals(new long[] {idOf(v, SP), idOf(v, SP + "the")}, standard().encode("  the"));
    }

    @Test
    void aContractionSplitsAtTheApostrophe() throws IOException {
        ByteLevelBpe bpe = standard();
        assertArrayEquals(concat(bpe.encode("don"), bpe.encode("'t")), bpe.encode("don't"));
    }

    @Test
    void aNonAsciiCharacterReadsBackOnlyThroughDecodeOfItsBytes() throws IOException {
        ByteLevelBpe bpe = standard();
        long[] ids = bpe.encode("\u00e9");
        assertEquals(2, ids.length);
        assertEquals("\u00e9", bpe.decode(ids));
    }

    @Test
    void mergesGivenAsArraysReadTheSameAsMergesGivenAsStrings() throws IOException {
        ByteLevelBpe asArrays = ByteLevelBpe.read(write("arrays.json", standardVocab(), MERGES_AS_ARRAYS));
        ByteLevelBpe asStrings = standard();
        assertArrayEquals(asStrings.encode("the"), asArrays.encode("the"));
        assertArrayEquals(asStrings.encode(" the"), asArrays.encode(" the"));
    }

    @Test
    void aVocabularyWithoutANewlineTokenThrowsNamingTheFile() throws IOException {
        Map<String, Integer> v = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : standardVocab().entrySet()) {
            if (!e.getKey().equals(NL)) v.put(e.getKey(), v.size());
        }
        ByteLevelBpe bpe = ByteLevelBpe.read(write("no-newline.json", v, MERGES_AS_STRINGS));
        IllegalStateException e = assertThrows(IllegalStateException.class, bpe::newlineId);
        assertTrue(e.getMessage().contains("no-newline.json"), e.getMessage());
    }

    @Test
    void encodeOfTheEmptyTextGivesNoIds() throws IOException {
        assertEquals(0, standard().encode("").length);
    }
}
