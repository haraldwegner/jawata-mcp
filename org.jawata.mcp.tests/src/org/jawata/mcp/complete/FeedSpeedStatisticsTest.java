package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The statistics of the feed-speed measurement: the median and the slowest-5-percent figure. */
class FeedSpeedStatisticsTest {

    @Test
    void medianOfAnOddListIsTheMiddleValue() {
        assertEquals(2.0, FeedSpeedMeasure.median(List.of(3.0, 1.0, 2.0)), 1e-9);
    }

    @Test
    void medianOfAnEvenListIsTheMeanOfTheTwoMiddleValues() {
        assertEquals(2.5, FeedSpeedMeasure.median(List.of(1.0, 2.0, 3.0, 4.0)), 1e-9);
    }

    @Test
    void the95thPercentileOfA100KnownNumbersIsThe95th() {
        List<Double> values = new ArrayList<>();
        for (int i = 100; i >= 1; i--) {
            values.add((double) i);
        }
        assertEquals(95.0, FeedSpeedMeasure.slowest5pct(values), 1e-9);
    }

    @Test
    void fewerThan20NumbersGiveTheirMaximumForSlowest5pct() {
        assertEquals(5.0, FeedSpeedMeasure.slowest5pct(List.of(5.0, 1.0, 3.0)), 1e-9);
    }

    @Test
    void anEmptyListIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> FeedSpeedMeasure.median(List.of()));
    }
}
