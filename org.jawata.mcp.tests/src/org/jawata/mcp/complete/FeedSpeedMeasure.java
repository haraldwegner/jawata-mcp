package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.fail;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Measures the time of one fed token and of feeding a whole context on the bundled 32-bit model. Run by the engine's
 * one-class mechanism; it changes no production code. Its statistics are its own, not a test of behaviour.
 */
class FeedSpeedMeasure {

    /** The safety limit of the whole measurement, in nanoseconds: 20 minutes. */
    private static final long LIMIT_NANOS = 20L * 60L * 1_000_000_000L;

    /** A fixed English text, repeated until it holds more ids than the longest series needs. */
    private static final String TEXT = "The quick brown fox jumps over the lazy dog while the sun sets behind the hills "
            + "and the farmers walk home along the river. ";

    private static final int CONTEXT_CAP = 1000;

    private long started;
    private long fed;
    private long nextProgress = 50;
    private Gpt2LogitSource source;

    /** The median of the values: the middle one, or the mean of the two middle ones. */
    static double median(List<Double> values) {
        List<Double> sorted = sortedNonEmpty(values);
        int n = sorted.size();
        if (n % 2 == 1) {
            return sorted.get(n / 2);
        }
        return (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    /**
     * The 95th percentile by nearest rank, or the maximum when there are fewer than 20 values.
     */
    static double slowest5pct(List<Double> values) {
        List<Double> sorted = sortedNonEmpty(values);
        int n = sorted.size();
        if (n < 20) {
            return sorted.get(n - 1);
        }
        int rank = (int) Math.ceil(0.95 * n);
        return sorted.get(rank - 1);
    }

    private static List<Double> sortedNonEmpty(List<Double> values) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("no measured values");
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted;
    }

    @Test
    void measureFeedSpeed() throws Exception {
        started = System.nanoTime();
        CompletionModel model = CompletionModel.openBundled();
        try {
            source = sourceOf(model);
            long[] ids = textIds();
            long[] seed = longestWindowSeed();
            System.out.println("window seed message ids=" + seed.length);

            // (a) the time of one fed id, on the kept state of a 40-id prefix
            List<Double> oneId = new ArrayList<>();
            long before = fed;
            feedTimed(Arrays.copyOf(ids, 40), 0);
            for (int k = 40; k < 70; k++) {
                oneId.add(feedTimed(Arrays.copyOf(ids, k + 1), k));
            }
            report("one-id", oneId, fed - before);

            // (b) the time to feed a whole context from nothing
            context("context-100", Arrays.copyOf(ids, 100), 5);
            context("context-300", Arrays.copyOf(ids, 300), 5);
            context("context-1000", Arrays.copyOf(ids, CONTEXT_CAP), 5);
            context("window-seed", seed, 5);
        } finally {
            model.close();
        }
    }

    private void context(String name, long[] ids, int repeats) {
        List<Double> times = new ArrayList<>();
        long before = fed;
        for (int r = 0; r < repeats; r++) {
            times.add(feedTimed(ids, 0));
        }
        report(name, times, fed - before);
    }

    /** Feeds from start on and returns the time in milliseconds; checks the limit and prints progress. */
    private double feedTimed(long[] ids, int start) {
        long t0 = System.nanoTime();
        source.feed(ids, start);
        long t1 = System.nanoTime();
        fed += ids.length - start;
        while (fed >= nextProgress) {
            System.out.println("progress fed=" + nextProgress + " elapsed=" + seconds() + "s");
            nextProgress += 50;
        }
        if (System.nanoTime() - started > LIMIT_NANOS) {
            System.out.println("STOPPED at the limit");
            fail("STOPPED at the limit after fed=" + fed + " ids");
        }
        return (t1 - t0) / 1_000_000.0;
    }

    private void report(String series, List<Double> times, long idsFed) {
        double median = median(times);
        int n = times.size();
        String slow = n < 20
                ? String.format("%.3f max-of-n", slowest5pct(times))
                : String.format("%.3f", slowest5pct(times));
        System.out.println(String.format("FEED %s count=%d median=%.3f slowest5pct=%s ids-fed=%d", series, n, median,
                slow, idsFed));
    }

    private double seconds() {
        return (System.nanoTime() - started) / 1_000_000_000.0;
    }

    /** The ids of the fixed text, cut to the context cap. */
    private long[] textIds() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            text.append(TEXT);
        }
        long[] ids = source.encode(text.toString());
        if (ids.length < CONTEXT_CAP) {
            fail("the fixed text has " + ids.length + " ids; " + CONTEXT_CAP + " are needed");
        }
        return Arrays.copyOf(ids, CONTEXT_CAP);
    }

    /** The longest of the three window-test messages, as the window test sends them. */
    private long[] longestWindowSeed() {
        long[] longest = new long[0];
        for (int i = 1; i <= 3; i++) {
            long[] ids = source.encode("Message " + i + ": the is in this sentence.");
            if (ids.length > longest.length) {
                longest = ids;
            }
        }
        return longest;
    }

    /** The source the bundled model was opened with, read from the model's words. */
    private static Gpt2LogitSource sourceOf(CompletionModel model) throws Exception {
        Field field = ModelWords.class.getDeclaredField("source");
        field.setAccessible(true);
        Object source = field.get(model.words());
        if (!(source instanceof Gpt2LogitSource)) {
            fail("the bundled model's source is not a Gpt2LogitSource");
        }
        return (Gpt2LogitSource) source;
    }
}
