package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.embed.CompletionWeights;
import org.jawata.mcp.embed.MatMul;
import org.jawata.mcp.embed.MatMuls;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Pins the speed contract of the distilgpt2 decoder: the output step (final layer norm, output projection and softmax)
 * runs once per feed call and not once per fed token, and the output projection is one matrix multiplication of shape
 * 1 by hidden by vocabulary. The weights come from the build's weights cache; when the cache holds no model the tests
 * are skipped, never passed.
 */
class Gpt2LogitSourceSpeedTest {

    /** The vocabulary size of distilgpt2, which is the width of the output projection. */
    private static final int VOCAB = 50257;

    /** The hidden width of distilgpt2, which is the depth of the output projection. */
    private static final int HIDDEN = 768;

    /** A short token sequence of distilgpt2 ids, used by every test. */
    private static final long[] SEQUENCE = {464, 2068, 7586, 21831, 318, 257, 1332};

    private static CompletionWeights weights;
    private static ByteLevelBpe tokenizer;

    /**
     * A matrix backend that delegates every call to the scalar one and records the shape of each call.
     */
    private static final class RecordingMatMul implements MatMul {

        /** The shape of each recorded call, as m, k and n. */
        private final List<int[]> shapes = new ArrayList<>();

        /**
         * Multiplies with the scalar backend and records the shape of the call.
         *
         * @param a input, m by k
         * @param b input, k by n
         * @param c output, m by n
         * @param m the rows of a
         * @param k the columns of a and rows of b
         * @param n the columns of b
         */
        @Override
        public void multiply(float[] a, float[] b, float[] c, int m, int k, int n) {
            shapes.add(new int[] {m, k, n});
            MatMuls.scalar().multiply(a, b, c, m, k, n);
        }

        /**
         * The name of this backend.
         *
         * @return the name "recording"
         */
        @Override
        public String name() {
            return "recording";
        }
    }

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
     * The indices of the ten highest probabilities, highest first.
     *
     * @param p a probability vector over the vocabulary
     * @return the ten indices with the largest values
     */
    private static Integer[] topTen(float[] p) {
        Integer[] idx = new Integer[p.length];
        for (int i = 0; i < idx.length; i++) {
            idx[i] = i;
        }
        Arrays.sort(idx, (x, y) -> Float.compare(p[y], p[x]));
        return Arrays.copyOf(idx, 10);
    }

    /**
     * One feed of the five-token prefix from position zero: the forward calls and output steps it reports.
     *
     * @throws Exception when the weights cannot be loaded
     */
    @Test
    void aFeedOfFiveTokensRunsTheOutputStepOnce() throws Exception {
        load();
        Gpt2LogitSource decoder = new Gpt2LogitSource(weights, tokenizer);
        decoder.feed(Arrays.copyOf(SEQUENCE, 5), 0);
        assertEquals(5, decoder.forwardCalls(), "one forward call per fed token");
        assertEquals(1, decoder.outputSteps(), "the output step runs once for the feed, not once per token");
    }

    /**
     * A second feed that extends the first by two tokens: the counts grow by the new tokens and by one output step.
     *
     * @throws Exception when the weights cannot be loaded
     */
    @Test
    void aSecondFeedExtendingByTwoTokensRunsOneMoreOutputStep() throws Exception {
        load();
        Gpt2LogitSource decoder = new Gpt2LogitSource(weights, tokenizer);
        decoder.feed(Arrays.copyOf(SEQUENCE, 5), 0);
        decoder.feed(Arrays.copyOf(SEQUENCE, 7), 5);
        assertEquals(7, decoder.forwardCalls(), "five tokens, then two more");
        assertEquals(2, decoder.outputSteps(), "one output step per feed call");
    }

    /**
     * The probabilities after a five-token feed equal those after feeding one token at a time: skipping the output step
     * on the earlier tokens changes no value.
     *
     * @throws Exception when the weights cannot be loaded
     */
    @Test
    void aBatchFeedGivesTheSameTopProbabilitiesAsOneTokenAtATime() throws Exception {
        load();
        long[] prefix = Arrays.copyOf(SEQUENCE, 5);
        float[] batch = new Gpt2LogitSource(weights, tokenizer).feed(prefix, 0);
        Gpt2LogitSource stepwise = new Gpt2LogitSource(weights, tokenizer);
        float[] last = null;
        for (int i = 0; i < prefix.length; i++) {
            last = stepwise.feed(Arrays.copyOf(prefix, i + 1), i);
        }
        for (Integer index : topTen(batch)) {
            assertEquals(batch[index], last[index], 1e-6f, "probability of token " + index);
        }
    }

    /**
     * A feed of three tokens makes exactly one output projection of shape one by hidden by vocabulary, counted among
     * the recorded calls of the matrix backend.
     *
     * @throws Exception when the weights cannot be loaded
     */
    @Test
    void aFeedOfThreeTokensMakesOneOutputProjectionOfTheVocabularyWidth() throws Exception {
        load();
        RecordingMatMul recording = new RecordingMatMul();
        Gpt2LogitSource decoder = new Gpt2LogitSource(weights, tokenizer, recording);
        decoder.feed(Arrays.copyOf(SEQUENCE, 3), 0);
        List<int[]> projections = new ArrayList<>();
        for (int[] shape : recording.shapes) {
            if (shape[2] == VOCAB) {
                projections.add(shape);
            }
        }
        assertEquals(1, projections.size(), "exactly one output projection of width " + VOCAB);
        assertEquals(1, projections.get(0)[0], "m");
        assertEquals(HIDDEN, projections.get(0)[1], "k");
    }
}
