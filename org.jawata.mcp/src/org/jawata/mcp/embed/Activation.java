package org.jawata.mcp.embed;

/** Activation functions applied in place. */
public enum Activation {
    /** Exact GELU, the erf form. */
    GELU,
    /** The tanh approximation of GELU (gelu_new of GPT-2). */
    GELU_TANH;

    /**
     * Applies this activation to every value, in place. For {@link #GELU} that is the exact form
     * {@code x·0.5·(1 + erf(x/√2))} the checkpoint declares (hidden_act "gelu"); for {@link #GELU_TANH}
     * it is the tanh form {@code x·0.5·(1 + tanh(√(2/π)·(x + 0.044715·x³)))}.
     */
    public void applyInPlace(float[] x) {
        for (int i = 0; i < x.length; i++) {
            double v = x[i];
            if (this == GELU_TANH) {
                x[i] = (float) (0.5 * v * (1.0 + Math.tanh(Math.sqrt(2.0 / Math.PI) * (v + 0.044715 * v * v * v))));
            } else {
                x[i] = (float) (0.5 * v * (1.0 + erf(v / Math.sqrt(2.0))));
            }
        }
    }

    /** Abramowitz and Stegun 7.1.26 — max absolute error 1.5e-7, below fp32 epsilon. */
    private static double erf(double x) {
        double sign = Math.signum(x);
        double a = Math.abs(x);
        double t = 1.0 / (1.0 + 0.3275911 * a);
        double y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t
            - 0.284496736) * t + 0.254829592) * t * Math.exp(-a * a);
        return sign * y;
    }
}
