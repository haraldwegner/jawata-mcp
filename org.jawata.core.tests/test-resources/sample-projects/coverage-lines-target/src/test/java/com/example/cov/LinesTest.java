package com.example.cov;

import org.junit.jupiter.api.Test;

/** Deliberately asserts NOTHING: all three methods run, so every mutant that is run survives. */
public class LinesTest {

    @Test
    void executesAllThreeAndAssertsNothing() {
        Lines lines = new Lines();
        lines.plus(2, 3);
        lines.minus(5, 3);
        lines.times(2, 3);
    }
}
