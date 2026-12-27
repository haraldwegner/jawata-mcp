package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.jawata.mcp.embed.CompletionWeights;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Pins that {@link Gpt2LogitSource#feed} takes the new ids of one feed as one batch and gives the same probabilities as
 * the token-at-a-time reference {@link Gpt2LogitSource#feedStepwise}, whatever the way the ids are split into feeds. The
 * weights and the tokenizer come from the build's weights cache; when the cache holds no model the tests are skipped,
 * never passed.
 */
class Gpt2LogitSourceBatchTest {

    private static final float TOLERANCE = 1.0e-4f;
    private static final String TEXT = "The quick brown fox jumps over the lazy dog while the engineer reads the measurement "
            + "of the feed and writes down every figure that the run prints, one line after the other, until the end of the long day.";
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
     * The first 40 ids of the test text.
     *
     * @return exactly 40 token ids
     * @throws Exception when the weights cannot be loaded
     */
    private static long[] ids40() throws Exception {
        long[] all = decoder().encode(TEXT);
        assertTrue(all.length >= 40, "the test text has " + all.length + " ids, 40 are needed");
        return Arrays.copyOf(all, 40);
    }

    /**
     * Asserts that two probability vectors are equal value by value within the tolerance.
     *
     * @param expected the reference values
     * @param actual the values under test
     */
    private static void assertSame(float[] expected, float[] actual) {
        assertEquals(expected.length, actual.length, "length");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], actual[i], TOLERANCE, "token " + i);
        }
    }

    /**
     * A feed of 40 ids as one batch gives the values the token-at-a-time feed gives on a fresh source.
     *
     * @throws Exception when the decoder cannot be loaded
     */
    @Test
    void forty_ids_as_one_batch_equal_the_stepwise_feed() throws Exception {
        long[] ids = ids40();
        assertSame(decoder().feedStepwise(ids, 0), decoder().feed(ids, 0));
    }

    /**
     * A batch of one id on a kept state equals the stepwise feed of the same two feeds.
     *
     * @throws Exception when the decoder cannot be loaded
     */
    @Test
    void a_batch_of_one_id_on_a_kept_state_equals_the_stepwise_feed() throws Exception {
        long[] ids = ids40();
        long[] first39 = Arrays.copyOf(ids, 39);
        Gpt2LogitSource reference = decoder();
        reference.feedStepwise(first39, 0);
        Gpt2LogitSource batched = decoder();
        batched.feed(first39, 0);
        assertSame(reference.feedStepwise(ids, 39), batched.feed(ids, 39));
    }

    /**
     * Feeding the 40 ids in two batches (25, then the rest) equals feeding them in one batch.
     *
     * @throws Exception when the decoder cannot be loaded
     */
    @Test
    void two_batches_equal_one_batch() throws Exception {
        long[] ids = ids40();
        Gpt2LogitSource two = decoder();
        two.feed(Arrays.copyOf(ids, 25), 0);
        float[] fromTwo = two.feed(ids, 25);
        assertSame(decoder().feed(ids, 0), fromTwo);
    }

    /**
     * The counters keep their meaning: forwardCalls counts the ids fed, outputSteps counts one output step per feed.
     *
     * @throws Exception when the decoder cannot be loaded
     */
    @Test
    void forward_calls_count_the_ids_and_output_steps_count_the_feeds() throws Exception {
        Gpt2LogitSource source = decoder();
        source.feed(ids40(), 0);
        assertEquals(40L, source.forwardCalls());
        assertEquals(1L, source.outputSteps());
    }
}
