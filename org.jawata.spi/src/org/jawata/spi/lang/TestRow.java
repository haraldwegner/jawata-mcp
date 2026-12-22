package org.jawata.spi.lang;

/**
 * One test of a run, as a language's test runtime reports it: its name, how it ended, how long it took and the tail of the output it
 * produced.
 *
 * @param name       the test's name, as the language names a test (for Java {@code pkg.Class#method})
 * @param outcome    how it ended
 * @param millis     how long it ran
 * @param outputTail the end of what it printed; empty when it printed nothing
 */
public record TestRow(String name, Outcome outcome, long millis, String outputTail) {

    /** How a test ended. */
    public enum Outcome { PASSED, FAILED, SKIPPED }
}
