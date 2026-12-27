package org.jawata.mcp.embed;

/** Multi-head scaled dot-product self-attention over one sequence of t tokens. */
final class SelfAttention {

    /** BIDIRECTIONAL: every position attends to every position. CAUSAL: position i attends to j ≤ i. */
    enum Mask { BIDIRECTIONAL, CAUSAL }

    private final Linear query;
    private final Linear key;
    private final Linear value;
    private final Linear output;
    private final int heads;
    private final int headDim;
    private final int hidden;

    SelfAttention(Linear query, Linear key, Linear value, Linear output, int heads, int headDim) {
        this.query = query;
        this.key = key;
        this.value = value;
        this.output = output;
        this.heads = heads;
        this.headDim = headDim;
        this.hidden = heads * headDim;
    }

    float[] apply(float[] x, int t, Mask mask) {
        float[] q = query.apply(x, t);
        float[] k = key.apply(x, t);
        float[] v = value.apply(x, t);

        float[] ctx = new float[t * hidden];
        float scale = (float) (1.0 / Math.sqrt(headDim));
        float[] scores = new float[t];
        for (int h = 0; h < heads; h++) {
            int base = h * headDim;
            for (int i = 0; i < t; i++) {
                int reach = mask == Mask.CAUSAL ? i + 1 : t;
                float max = Float.NEGATIVE_INFINITY;
                for (int j = 0; j < reach; j++) {
                    float dot = 0f;
                    for (int d = 0; d < headDim; d++) {
                        dot += q[i * hidden + base + d] * k[j * hidden + base + d];
                    }
                    scores[j] = dot * scale;
                    if (scores[j] > max) {
                        max = scores[j];
                    }
                }
                // softmax, max-shifted for numerical stability
                float sum = 0f;
                for (int j = 0; j < reach; j++) {
                    scores[j] = (float) Math.exp(scores[j] - max);
                    sum += scores[j];
                }
                float inv = 1f / sum;
                for (int j = 0; j < reach; j++) {
                    float p = scores[j] * inv;
                    if (p == 0f) {
                        continue;
                    }
                    for (int d = 0; d < headDim; d++) {
                        ctx[i * hidden + base + d] += p * v[j * hidden + base + d];
                    }
                }
            }
        }
        return output.apply(ctx, t);
    }
}
