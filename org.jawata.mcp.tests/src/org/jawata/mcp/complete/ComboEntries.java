package org.jawata.mcp.complete;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The entries of the combination measurement: loaded from a jsonl set file with the agent answers joined in, and drawn
 * with a seed. A port of the measured EntryLoader, test side only.
 */
final class ComboEntries {

    private ComboEntries() {
    }

    /** One message, with the answer of the agent that it was written to. */
    record Entry(String text, String agent) {
    }

    /**
     * Loads the set file: each message's text is cut to its first 2,000 characters, and its agent is the answer that
     * the agent file holds for the same session and turn, or the empty string.
     */
    static List<Entry> load(Path setFile, Path agentAnswers) {
        Map<String, String> agents = new HashMap<>();
        for (String line : lines(agentAnswers)) {
            Map<String, String> o = parseObject(line);
            agents.put(key(o.get("session"), o.get("turnNo")), o.getOrDefault("agent", ""));
        }
        List<Entry> out = new ArrayList<>();
        for (String line : lines(setFile)) {
            Map<String, String> o = parseObject(line);
            String text = o.getOrDefault("text", "");
            if (text.length() > 2000) {
                text = text.substring(0, 2000);
            }
            out.add(new Entry(text, agents.getOrDefault(key(o.get("session"), o.get("turnNo")), "")));
        }
        return out;
    }

    /** The session and turn as one key, the same key for the set file and the agent file. */
    private static String key(String session, String turnNo) {
        return session + "\u0001" + turnNo;
    }

    /** The non-blank lines of a file, read as UTF-8. */
    private static List<String> lines(Path p) {
        try {
            List<String> out = new ArrayList<>();
            for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    out.add(line);
                }
            }
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Reads one flat JSON object: string values are decoded, other values are kept as their bare text. */
    private static Map<String, String> parseObject(String s) {
        Map<String, String> m = new HashMap<>();
        int[] pos = {0};
        skipWs(s, pos);
        expect(s, pos, '{');
        while (true) {
            skipWs(s, pos);
            if (s.charAt(pos[0]) == '}') {
                break;
            }
            String k = parseString(s, pos);
            skipWs(s, pos);
            expect(s, pos, ':');
            skipWs(s, pos);
            String value;
            if (s.charAt(pos[0]) == '"') {
                value = parseString(s, pos);
            } else {
                int start = pos[0];
                while (s.charAt(pos[0]) != ',' && s.charAt(pos[0]) != '}') {
                    pos[0]++;
                }
                value = s.substring(start, pos[0]).trim();
            }
            m.put(k, value);
            skipWs(s, pos);
            if (s.charAt(pos[0]) == ',') {
                pos[0]++;
                continue;
            }
            break;
        }
        return m;
    }

    /** Skips the whitespace at the position. */
    private static void skipWs(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) {
            pos[0]++;
        }
    }

    /** Consumes the character c at the position, or fails. */
    private static void expect(String s, int[] pos, char c) {
        if (s.charAt(pos[0]) != c) {
            throw new IllegalArgumentException("expected " + c + " at " + pos[0]);
        }
        pos[0]++;
    }

    /** Reads a JSON string at the position, decoding its escapes. */
    private static String parseString(String s, int[] pos) {
        expect(s, pos, '"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = s.charAt(pos[0]++);
            if (c == '"') {
                break;
            }
            if (c != '\\') {
                b.append(c);
                continue;
            }
            char e = s.charAt(pos[0]++);
            switch (e) {
                case '"', '\\', '/' -> b.append(e);
                case 'b' -> b.append('\b');
                case 'f' -> b.append('\f');
                case 'n' -> b.append('\n');
                case 'r' -> b.append('\r');
                case 't' -> b.append('\t');
                case 'u' -> {
                    b.append((char) Integer.parseInt(s.substring(pos[0], pos[0] + 4), 16));
                    pos[0] += 4;
                }
                default -> throw new IllegalArgumentException("bad escape \\" + e);
            }
        }
        return b.toString();
    }

    /** The draw of {@code k} indices below {@code size} with the seed, in draw order sorted ascending. */
    static List<Integer> draw(int size, int k, long seed) {
        int[] a = new int[size];
        for (int i = 0; i < size; i++) {
            a[i] = i;
        }
        Random r = new Random(seed);
        for (int i = 0; i < k; i++) {
            int j = i + r.nextInt(size - i);
            int t = a[i];
            a[i] = a[j];
            a[j] = t;
        }
        int[] chosen = Arrays.copyOf(a, k);
        Arrays.sort(chosen);
        List<Integer> out = new ArrayList<>();
        for (int x : chosen) {
            out.add(x);
        }
        return out;
    }

    /** The {@code k} entries at the indices that {@link #draw} gives for the size of {@code all} and the seed. */
    static List<Entry> drawn(List<Entry> all, int k, long seed) {
        List<Entry> out = new ArrayList<>();
        for (int i : draw(all.size(), k, seed)) {
            out.add(all.get(i));
        }
        return out;
    }
}
