package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/** Linear: y = x·W + b with W stored as [in, out]. */
class LinearTest {

    @Test
    void appliesWeightThenBiasRowByRow() {
        // W is [in=2, out=3]: row 0 = (1,2,3), row 1 = (4,5,6)
        float[] w = {1, 2, 3, 4, 5, 6};
        float[] b = {10, 20, 30};
        Linear linear = new Linear(w, b, 2, 3, new ScalarMatMul());
        // two tokens: (1,0) and (0,1)
        float[] x = {1, 0, 0, 1};
        float[] y = linear.apply(x, 2);
        assertArrayEquals(new float[] {11, 22, 33, 14, 25, 36}, y, 1e-6f);
    }
}
