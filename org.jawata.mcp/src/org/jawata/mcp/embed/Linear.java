package org.jawata.mcp.embed;

/** y = x·W + b for a [t, in] input, with W already transposed to [in, out]. */
public final class Linear {

    private final float[] w;
    private final float[] b;
    private final int in;
    private final int out;
    private final MatMul matMul;

    public Linear(float[] w, float[] b, int in, int out, MatMul matMul) {
        this.w = w;
        this.b = b;
        this.in = in;
        this.out = out;
        this.matMul = matMul;
    }

    public float[] apply(float[] x, int t) {
        float[] y = new float[t * out];
        matMul.multiply(x, w, y, t, in, out);
        for (int i = 0; i < t; i++) {
            int row = i * out;
            for (int o = 0; o < out; o++) {
                y[row + o] += b[o];
            }
        }
        return y;
    }
}
