package org.jawata.mcp.embed;

/** Per-token LayerNorm over the width, with gamma and beta, in place. */
public final class LayerNorm {

    private final float[] gamma;
    private final float[] beta;
    private final float epsilon;

    public LayerNorm(float[] gamma, float[] beta, float epsilon) {
        this.gamma = gamma;
        this.beta = beta;
        this.epsilon = epsilon;
    }

    public void applyInPlace(float[] x, int t) {
        int width = gamma.length;
        for (int i = 0; i < t; i++) {
            int row = i * width;
            float mean = 0f;
            for (int h = 0; h < width; h++) {
                mean += x[row + h];
            }
            mean /= width;
            float var = 0f;
            for (int h = 0; h < width; h++) {
                float d = x[row + h] - mean;
                var += d * d;
            }
            var /= width;                        // biased, as PyTorch computes it
            float inv = (float) (1.0 / Math.sqrt(var + epsilon));
            for (int h = 0; h < width; h++) {
                x[row + h] = (x[row + h] - mean) * inv * gamma[h] + beta[h];
            }
        }
    }
}
