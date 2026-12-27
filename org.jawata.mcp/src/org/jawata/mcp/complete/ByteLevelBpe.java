package org.jawata.mcp.complete;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The GPT-2 byte-level BPE tokenizer, read from a Hugging Face tokenizer.json.
 *
 * <p>A text is cut into pieces by the GPT-2 pattern, each piece is turned into its UTF-8 bytes,
 * each byte into its printable GPT-2 character, and the characters are merged by the lowest rank
 * pair until none is left; every result is looked up in the vocabulary. Added tokens are ignored.
 * An instance is not safe for concurrent use: its piece cache is changed by {@link #encode}.</p>
 */
public final class ByteLevelBpe {

    /** The GPT-2 pre-tokenisation pattern: contractions, letter runs, digit runs, punctuation runs, spaces. */
    private static final Pattern PRE_TOKENIZE = Pattern.compile(
            "'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+");

    /** The most pieces whose merges are kept. */
    private static final int CACHE_LIMIT = 4096;

    /** The GPT-2 bytes_to_unicode table: index is the byte value, the value is its printable character. */
    private static final char[] BYTE_CHARS = byteTable();

    /** The reverse of {@link #BYTE_CHARS}: printable character to byte value. */
    private static final Map<Character, Integer> CHAR_BYTES = charBytes();

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String fileName;
    private final Map<String, Integer> vocab;
    private final Map<Integer, String> tokenById;
    private final Map<String, Integer> ranks;
    private final Map<String, List<String>> cache = new LinkedHashMap<>(16, 0.75f, true) {
        /**
         * Drops the least recently used piece once the cache is over its limit.
         *
         * @param eldest the entry that would be dropped
         * @return true when the entry is to be removed
         */
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) {
            return size() > CACHE_LIMIT;
        }
    };

    private ByteLevelBpe(String fileName, Map<String, Integer> vocab, Map<String, Integer> ranks) {
        this.fileName = fileName;
        this.vocab = vocab;
        this.ranks = ranks;
        this.tokenById = new HashMap<>();
        for (Map.Entry<String, Integer> e : vocab.entrySet()) {
            tokenById.put(e.getValue(), e.getKey());
        }
    }

    /**
     * Reads the vocabulary and the merges of a tokenizer.json. The merges may be strings "a b" or two-element
     * arrays; the rank of a merge is its position in the list.
     *
     * @param tokenizerJson the tokenizer.json file
     * @return the tokenizer
     * @throws IOException when the file cannot be read or is not JSON
     */
    public static ByteLevelBpe read(Path tokenizerJson) throws IOException {
        JsonNode root = JSON.readTree(tokenizerJson.toFile());
        JsonNode model = root.path("model");
        Map<String, Integer> vocab = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> fields = model.path("vocab").fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> e = fields.next();
            vocab.put(e.getKey(), e.getValue().asInt());
        }
        Map<String, Integer> ranks = new HashMap<>();
        JsonNode merges = model.path("merges");
        for (int rank = 0; rank < merges.size(); rank++) {
            JsonNode merge = merges.get(rank);
            String left;
            String right;
            if (merge.isArray()) {
                left = merge.get(0).asText();
                right = merge.get(1).asText();
            } else {
                String text = merge.asText();
                int space = text.indexOf(' ');
                left = text.substring(0, space);
                right = text.substring(space + 1);
            }
            ranks.putIfAbsent(pairKey(left, right), rank);
        }
        return new ByteLevelBpe(tokenizerJson.getFileName().toString(), vocab, ranks);
    }

    /**
     * Encodes a text into token ids, piece by piece, in order.
     *
     * @param text the text; empty gives no ids
     * @return the ids
     * @throws IllegalStateException when a merged piece is not in the vocabulary
     */
    public long[] encode(String text) {
        List<Long> ids = new ArrayList<>();
        Matcher m = PRE_TOKENIZE.matcher(text);
        while (m.find()) {
            for (String token : mergesOf(m.group())) {
                Integer id = vocab.get(token);
                if (id == null) {
                    throw new IllegalStateException("token not in the vocabulary of " + fileName);
                }
                ids.add((long) id);
            }
        }
        long[] out = new long[ids.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = ids.get(i);
        }
        return out;
    }

    /**
     * The text of one token: its GPT-2 characters mapped back to bytes and the bytes read as UTF-8.
     *
     * @param id the token id
     * @return the token's text
     * @throws IllegalArgumentException when no token has that id
     */
    public String token(int id) {
        String token = tokenById.get(id);
        if (token == null) {
            throw new IllegalArgumentException("no token with id " + id + " in " + fileName);
        }
        return bytesToText(List.of(token));
    }

    /**
     * The text of several token ids: their bytes are joined and read as UTF-8, so a character that
     * spans two tokens comes back whole.
     *
     * @param ids the token ids
     * @return the text
     * @throws IllegalArgumentException when an id has no token
     */
    public String decode(long[] ids) {
        List<String> tokens = new ArrayList<>();
        for (long id : ids) {
            String token = tokenById.get((int) id);
            if (token == null) {
                throw new IllegalArgumentException("no token with id " + id + " in " + fileName);
            }
            tokens.add(token);
        }
        return bytesToText(tokens);
    }

    /**
     * The number of tokens in the vocabulary.
     *
     * @return the size, added tokens not counted
     */
    public int vocabularySize() {
        return vocab.size();
    }

    /**
     * The id of the token for the single newline character.
     *
     * @return the id
     * @throws IllegalStateException when the vocabulary holds no such token; the message names the file
     */
    public long newlineId() {
        Integer id = vocab.get(String.valueOf(BYTE_CHARS['\n']));
        if (id == null) {
            throw new IllegalStateException("the vocabulary of " + fileName + " has no newline token");
        }
        return id;
    }

    /**
     * The merged tokens of one piece, cached so that a repeated piece is not merged again.
     *
     * @param piece the piece of the pre-tokenisation
     * @return the tokens, in order
     */
    private List<String> mergesOf(String piece) {
        List<String> cached = cache.get(piece);
        if (cached != null) {
            return cached;
        }
        byte[] bytes = piece.getBytes(StandardCharsets.UTF_8);
        List<String> parts = new ArrayList<>();
        for (byte b : bytes) {
            parts.add(String.valueOf(BYTE_CHARS[b & 0xFF]));
        }
        while (parts.size() > 1) {
            int best = Integer.MAX_VALUE;
            String bestLeft = null;
            String bestRight = null;
            for (int i = 0; i + 1 < parts.size(); i++) {
                Integer rank = ranks.get(pairKey(parts.get(i), parts.get(i + 1)));
                if (rank != null && rank < best) {
                    best = rank;
                    bestLeft = parts.get(i);
                    bestRight = parts.get(i + 1);
                }
            }
            if (bestLeft == null) {
                break;
            }
            List<String> merged = new ArrayList<>();
            int i = 0;
            while (i < parts.size()) {
                if (i + 1 < parts.size() && parts.get(i).equals(bestLeft) && parts.get(i + 1).equals(bestRight)) {
                    merged.add(bestLeft + bestRight);
                    i += 2;
                } else {
                    merged.add(parts.get(i));
                    i++;
                }
            }
            parts = merged;
        }
        cache.put(piece, parts);
        return parts;
    }

    /**
     * Maps tokens back to bytes and reads the bytes as UTF-8.
     *
     * @param tokens the tokens, each a string of GPT-2 characters
     * @return the text; bytes that are not valid UTF-8 become the replacement text of Java's decoder
     * @throws IllegalStateException when a character is not a GPT-2 byte character
     */
    private String bytesToText(List<String> tokens) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (String token : tokens) {
            for (int i = 0; i < token.length(); i++) {
                Integer b = CHAR_BYTES.get(token.charAt(i));
                if (b == null) {
                    throw new IllegalStateException("not a byte character of GPT-2: " + token.charAt(i));
                }
                bytes.write(b);
            }
        }
        return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * The key of a merge pair in the rank map.
     *
     * @param left the left token
     * @param right the right token
     * @return the key
     */
    private static String pairKey(String left, String right) {
        return left + "\u0001" + right;
    }

    /**
     * Builds the bytes_to_unicode table: printable bytes map to themselves, every other byte to 256 upward in order.
     *
     * @return the table, indexed by byte value
     */
    private static char[] byteTable() {
        List<Integer> printable = new ArrayList<>();
        for (int b = '!'; b <= '~'; b++) {
            printable.add(b);
        }
        for (int b = 0xA1; b <= 0xAC; b++) {
            printable.add(b);
        }
        for (int b = 0xAE; b <= 0xFF; b++) {
            printable.add(b);
        }
        char[] table = new char[256];
        boolean[] isPrintable = new boolean[256];
        for (int b : printable) {
            table[b] = (char) b;
            isPrintable[b] = true;
        }
        int next = 0;
        for (int b = 0; b < 256; b++) {
            if (!isPrintable[b]) {
                table[b] = (char) (256 + next);
                next++;
            }
        }
        return table;
    }

    /**
     * The reverse of the byte table.
     *
     * @return the map from printable character to byte value
     */
    private static Map<Character, Integer> charBytes() {
        Map<Character, Integer> map = new HashMap<>();
        for (int b = 0; b < 256; b++) {
            map.put(BYTE_CHARS[b], b);
        }
        return map;
    }
}
