package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.embed.CompletionWeights;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Pins the distilgpt2 decoder against Jlama's recorded answers: the golden file of twelve prompts, each with its ids and
 * its twenty best probabilities. The weights and the tokenizer come from the build's weights cache; when the cache holds
 * no model the tests are skipped, never passed.
 */
class Gpt2LogitSourceTest {

    private static final String GOLDEN = "/test-resources/complete-goldens/distilgpt2-golden.json";
    private static CompletionWeights weights;
    private static ByteLevelBpe tokenizer;

    /**
     * Loads the weights and the tokenizer on the first test that asks, from the build's weights cache.
     *
     * @throws Exception when the weights or the tokenizer cannot be read
     */
    private static synchronized void load() throws Exception {
        if (weights != null) {
            return;
        }
        Path folder = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
        Assumptions.assumeTrue(Files.isRegularFile(folder.resolve("model.safetensors")),
                "weights not found in " + folder);
        weights = CompletionWeights.open(folder, CompletionWeights.bundledPins());
        tokenizer = ByteLevelBpe.read(weights.tokenizerJson());
    }

    /**
     * A fresh decoder over the loaded weights.
     *
     * @return a decoder that has fed nothing yet
     * @throws Exception when the weights cannot be loaded
     */
    private static Gpt2LogitSource decoder() throws Exception {
        load();
        return new Gpt2LogitSource(weights, tokenizer);
    }

    /**
     * The golden file, read from the test resources on the classpath the same way the embedder parity test reads its own.
     *
     * @return the parsed golden file
     * @throws Exception when the resource cannot be read
     */
    private static JsonNode golden() throws Exception {
        try (InputStream in = Gpt2LogitSourceTest.class.getResourceAsStream(GOLDEN)) {
            assertNotNull(in, "golden answers must ship with the test resources: " + GOLDEN);
            return new ObjectMapper().readTree(in);
        }
    }

    /**
     * The golden ids of one prompt.
     *
     * @param prompt one prompt object of the golden file
     * @return its token ids, in order
     */
    private static long[] idsOf(JsonNode prompt) {
        JsonNode ids = prompt.get("ids");
        long[] out = new long[ids.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = ids.get(i).asLong();
        }
        return out;
    }

    /**
     * The indices of the n largest values, largest first.
     *
     * @param p the probabilities over the vocabulary
     * @param n how many indices to return
     * @return the n best indices
     */
    private static List<Integer> best(float[] p, int n) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < p.length; i++) {
            order.add(i);
        }
        order.sort((a, b) -> Float.compare(p[b], p[a]));
        return new ArrayList<>(order.subList(0, n));
    }

    /**
     * Every golden prompt is encoded to exactly the golden ids.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void encode_gives_the_golden_ids_for_every_prompt() throws Exception {
        Gpt2LogitSource d = decoder();
        for (JsonNode prompt : golden().get("prompts")) {
            String text = prompt.get("text").asText();
            assertArrayEquals(idsOf(prompt), d.encode(text), text);
        }
    }

    /**
     * For every golden prompt the five best ids of the decoder are the golden's five best ids in the same order, and at
     * least nine of the decoder's ten best are among the golden's ten best. The reason for the looser ten is that Jlama's
     * model folder holds F16 tensors while the engine's bundled weights are F32, so the probabilities near rank ten differ
     * by half-precision rounding.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void the_five_best_ids_are_the_golden_five_in_the_same_order() throws Exception {
        Gpt2LogitSource d = decoder();
        for (JsonNode prompt : golden().get("prompts")) {
            String text = prompt.get("text").asText();
            float[] p = d.feed(idsOf(prompt), 0);
            List<Integer> ours = best(p, 10);
            List<Integer> goldenTen = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                goldenTen.add(prompt.get("top").get(i).get("id").asInt());
            }
            for (int i = 0; i < 5; i++) {
                assertEquals(goldenTen.get(i), ours.get(i), text + " rank " + i);
            }
            long shared = ours.stream().filter(goldenTen::contains).count();
            assertTrue(shared >= 9, text + " shares " + shared + " of the golden ten");
        }
    }

    /**
     * For every golden prompt, the probability of each of the golden's twenty top ids is within 0.005 of the golden value.
     * The bound is half a percent point because Jlama's model folder holds F16 tensors while the engine's bundled weights
     * are F32, so the two differ by half-precision rounding.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void the_top_probabilities_are_within_half_a_percent_point_of_the_golden() throws Exception {
        Gpt2LogitSource d = decoder();
        for (JsonNode prompt : golden().get("prompts")) {
            float[] p = d.feed(idsOf(prompt), 0);
            for (JsonNode entry : prompt.get("top")) {
                int id = entry.get("id").asInt();
                assertEquals(entry.get("p").asDouble(), p[id], 0.005, prompt.get("text").asText() + " id " + id);
            }
        }
    }

    /**
     * The feed returns one non-negative probability per vocabulary token, and the probabilities sum to one.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void the_output_has_one_non_negative_probability_per_token_summing_to_one() throws Exception {
        Gpt2LogitSource d = decoder();
        for (JsonNode prompt : golden().get("prompts")) {
            float[] p = d.feed(idsOf(prompt), 0);
            assertEquals(d.vocabularySize(), p.length, "one value per token");
            double sum = 0;
            for (float v : p) {
                assertFalse(v < 0f, "no negative probability");
                sum += v;
            }
            assertEquals(1.0, sum, 0.0001, prompt.get("text").asText());
        }
    }

    /**
     * A longer feed that keeps the cache of an earlier feed gives the same probabilities as a fresh decoder's feed of the
     * whole sequence.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void a_longer_feed_from_the_kept_cache_equals_a_fresh_feed() throws Exception {
        long[] ids2 = decoder().encode("Hello, my name is");
        long[] ids = Arrays.copyOf(ids2, 3);
        Gpt2LogitSource kept = decoder();
        kept.feed(ids, 0);
        float[] fromKept = kept.feed(ids2, ids.length);
        float[] fresh = decoder().feed(ids2, 0);
        for (int i = 0; i < fresh.length; i++) {
            assertEquals(fresh[i], fromKept[i], 0.00001f, "token " + i);
        }
    }

    /**
     * The forward calls count the tokens fed: after a feed of ids and then of ids2 from ids.length, the count is ids2.length.
     *
     * @throws Exception when the decoder cannot be read
     */
    @Test
    void forward_calls_count_the_fed_tokens() throws Exception {
        long[] ids2 = decoder().encode("Hello, my name is");
        long[] ids = Arrays.copyOf(ids2, 3);
        Gpt2LogitSource d = decoder();
        d.feed(ids, 0);
        assertEquals(ids.length, d.forwardCalls());
        d.feed(ids2, ids.length);
        assertEquals(ids2.length, d.forwardCalls());
    }

    /**
     * A sequence of 1025 ids is refused with an IllegalArgumentException that names the limit of 1024 positions.
     *
     * @throws Exception when the decoder cannot be read
     */
    @Test
    void a_position_of_1024_or_more_is_refused() throws Exception {
        Gpt2LogitSource d = decoder();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> d.feed(new long[1025], 0));
        assertTrue(e.getMessage().contains("1024"), e.getMessage());
    }

    /**
     * The word of the best id of "This is a" is a non-empty text.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void word_of_the_best_id_is_a_non_empty_text() throws Exception {
        Gpt2LogitSource d = decoder();
        float[] p = d.feed(d.encode("This is a"), 0);
        int bestId = best(p, 1).get(0);
        assertFalse(d.word(bestId).isEmpty());
    }

    /**
     * The largest absolute difference between the decoder and the golden over the twenty top ids of all twelve prompts,
     * printed as one W4-MEASURE line; the test asserts only that it stays below 0.005.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void the_largest_difference_to_the_golden_over_all_prompts_is_printed() throws Exception {
        Gpt2LogitSource d = decoder();
        double max = 0;
        int count = 0;
        for (JsonNode prompt : golden().get("prompts")) {
            float[] p = d.feed(idsOf(prompt), 0);
            count++;
            for (JsonNode entry : prompt.get("top")) {
                int id = entry.get("id").asInt();
                max = Math.max(max, Math.abs(entry.get("p").asDouble() - p[id]));
            }
        }
        System.out.println("W4-MEASURE max-top-probability-difference-all-prompts " + max + " over " + count + " prompts");
        assertTrue(max < 0.005, "largest difference " + max);
    }

    /**
     * The constructor refuses missing weights before it reads anything, so a decoder built on nothing throws at once.
     */
    @Test
    void the_constructor_refuses_missing_weights_before_it_reads_anything() {
        assertThrows(NullPointerException.class, () -> new Gpt2LogitSource(null, null));
    }

    /**
     * One timed feed of the five-token prompt "Hello, my name is" from a fresh decoder, and the largest probability
     * difference to the golden's top twenty; both printed as W4-MEASURE lines.
     *
     * @throws Exception when the golden or the decoder cannot be read
     */
    @Test
    void the_hello_prompt_is_measured_against_the_golden() throws Exception {
        JsonNode hello = null;
        for (JsonNode prompt : golden().get("prompts")) {
            if (prompt.get("text").asText().equals("Hello, my name is")) {
                hello = prompt;
            }
        }
        assertNotNull(hello, "the golden holds the Hello prompt");
        Gpt2LogitSource d = decoder();
        long start = System.nanoTime();
        float[] p = d.feed(idsOf(hello), 0);
        double seconds = (System.nanoTime() - start) / 1e9;
        double maxDiff = 0;
        for (JsonNode entry : hello.get("top")) {
            int id = entry.get("id").asInt();
            maxDiff = Math.max(maxDiff, Math.abs(entry.get("p").asDouble() - p[id]));
        }
        System.out.println("W4-MEASURE feed-seconds " + seconds + " tokens " + idsOf(hello).length);
        System.out.println("W4-MEASURE max-top-probability-difference " + maxDiff);
    }
}
