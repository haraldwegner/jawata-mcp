package org.jawata.mcp.complete;

import java.util.Arrays;
import java.util.Objects;
import org.jawata.mcp.embed.Activation;
import org.jawata.mcp.embed.CompletionWeights;
import org.jawata.mcp.embed.LayerNorm;
import org.jawata.mcp.embed.Linear;
import org.jawata.mcp.embed.MatMul;
import org.jawata.mcp.embed.MatMuls;

/**
 * The distilgpt2 decoder: the next-token probabilities of a GPT-2 model read from its weights. The new ids of one feed
 * are run through the layers as one batch; the keys and values of every position are kept per layer, so a feed that
 * extends an earlier one computes only the new positions. The output is a softmax over the logits, that is
 * probabilities.
 */
public final class Gpt2LogitSource implements LogitSource {

    /** The width of one attention head. */
    private static final int HEAD_WIDTH = 64;

    /** The positions the model takes; a longer sequence is refused. */
    private static final int MAX_POSITIONS = 1024;

    /** The epsilon of every LayerNorm of GPT-2. */
    private static final float LAYER_NORM_EPSILON = 1e-5f;

    private final ByteLevelBpe tokenizer;
    /** The token-embedding matrix transposed: hidden rows of vocabulary entries, so row k holds component k of every token. */
    private final float[] wteT;
    /** The matrix backend the output projection runs on. */
    private final MatMul matMul;
    private final float[] wpe;
    private final int vocab;
    private final int hidden;
    private final int heads;
    private final Block[] blocks;
    private final LayerNorm lnF;
    private float[][] keys;
    private float[][] values;
    private float[] last;
    private long calls;
    private long outputs;

    /** The weights of one transformer block. */
    private static final class Block {
        private LayerNorm ln1;
        private LayerNorm ln2;
        private Linear qkv;
        private Linear attnProj;
        private Linear fc;
        private Linear mlpProj;
    }

    /**
     * Reads the model's dimensions and its per-layer weights from the weights object; the tokenizer is used as given.
     *
     * @param weights the weights of the model
     * @param tokenizer the byte-level tokenizer of the model
     * @throws NullPointerException when either argument is null, before anything is read
     */
    public Gpt2LogitSource(CompletionWeights weights, ByteLevelBpe tokenizer) {
        this(weights, tokenizer, MatMuls.active());
    }

    /**
     * Reads the model's dimensions and its per-layer weights from the weights object, and takes the matrix backend the
     * output projection runs on.
     *
     * @param weights the weights of the model
     * @param tokenizer the byte-level tokenizer of the model
     * @param matMul the matrix multiplication the output projection is computed with
     * @throws NullPointerException when either argument is null, before anything is read
     */
    public Gpt2LogitSource(CompletionWeights weights, ByteLevelBpe tokenizer, MatMul matMul) {
        Objects.requireNonNull(weights, "weights");
        Objects.requireNonNull(tokenizer, "tokenizer");
        this.tokenizer = tokenizer;
        float[] wte = weights.tensor("transformer.wte.weight");
        this.wpe = weights.tensor("transformer.wpe.weight");
        int[] shape = weights.shape("transformer.wte.weight");
        this.vocab = shape[0];
        this.hidden = shape[1];
        this.matMul = matMul;
        float[] transposed = new float[hidden * vocab];
        for (int i = 0; i < vocab; i++) {
            for (int k = 0; k < hidden; k++) {
                transposed[k * vocab + i] = wte[i * hidden + k];
            }
        }
        this.wteT = transposed;
        this.heads = hidden / HEAD_WIDTH;
        int layers = 0;
        while (weights.has("transformer.h." + layers + ".ln_1.weight")) {
            layers++;
        }
        this.blocks = new Block[layers];
        for (int n = 0; n < layers; n++) {
            blocks[n] = readBlock(weights, "transformer.h." + n + ".");
        }
        this.lnF = layerNorm(weights, "transformer.ln_f");
        this.keys = new float[layers][0];
        this.values = new float[layers][0];
    }

    /**
     * Reads the weights of one block.
     *
     * @param weights the weights of the model
     * @param prefix the tensor-name prefix of the block, such as transformer.h.0.
     * @return the block's layers
     */
    private Block readBlock(CompletionWeights weights, String prefix) {
        Block b = new Block();
        b.ln1 = layerNorm(weights, prefix + "ln_1");
        b.qkv = linear(weights, prefix + "attn.c_attn", hidden, 3 * hidden);
        b.attnProj = linear(weights, prefix + "attn.c_proj", hidden, hidden);
        b.ln2 = layerNorm(weights, prefix + "ln_2");
        b.fc = linear(weights, prefix + "mlp.c_fc", hidden, 4 * hidden);
        b.mlpProj = linear(weights, prefix + "mlp.c_proj", 4 * hidden, hidden);
        return b;
    }

    /**
     * A LayerNorm from the tensors of a prefix.
     *
     * @param weights the weights of the model
     * @param prefix the tensor-name prefix, without the .weight or .bias suffix
     * @return the normalisation
     */
    private static LayerNorm layerNorm(CompletionWeights weights, String prefix) {
        return new LayerNorm(weights.tensor(prefix + ".weight"), weights.tensor(prefix + ".bias"), LAYER_NORM_EPSILON);
    }

    /**
     * A Linear layer from the tensors of a prefix; the weights are stored in and out, as the layer takes them.
     *
     * @param weights the weights of the model
     * @param prefix the tensor-name prefix, without the .weight or .bias suffix
     * @param in the input width
     * @param out the output width
     * @return the layer
     */
    private static Linear linear(CompletionWeights weights, String prefix, int in, int out) {
        return new Linear(weights.tensor(prefix + ".weight"), weights.tensor(prefix + ".bias"), in, out,
                MatMuls.active());
    }

    /**
     * Encodes a text with the model's tokenizer.
     *
     * @param text the text to tokenise
     * @return the ids, in order, possibly empty
     */
    @Override
    public long[] encode(String text) {
        return tokenizer.encode(text);
    }

    /**
     * The newline token id of the tokenizer.
     *
     * @return the newline token id
     */
    @Override
    public long newlineId() {
        return tokenizer.newlineId();
    }

    /**
     * The vocabulary size of the tokenizer, which is the length of every feed result.
     *
     * @return the number of tokens in the vocabulary
     */
    @Override
    public int vocabularySize() {
        return tokenizer.vocabularySize();
    }

    /**
     * The text of one token id.
     *
     * @param id a token id in [0, vocabularySize)
     * @return the text of the token
     */
    @Override
    public String word(int id) {
        return tokenizer.decode(new long[] {id});
    }

    /**
     * Feeds the ids from start on as ONE batch and returns the probabilities after the last one: per layer each matrix
     * product runs over all new ids at once instead of once per id, and the attention of each new id sees the kept keys
     * and values and those of the earlier ids of the batch (causal). The cost per id therefore falls as the batch
     * grows; a feed of one id costs what a token-at-a-time step costs. The measured cost per id before and after is in
     * 3.6r-W4b-evidence.md. The keys and values of positions before start are kept from the previous feed. The values
     * equal those of {@link #feedStepwise} within float rounding.
     *
     * @param ids the whole id sequence of the context
     * @param start the first position that is not yet fed
     * @return the next-token probabilities after the last id fed
     * @throws IllegalArgumentException when the sequence is longer than the model's 1024 positions
     */
    @Override
    public float[] feed(long[] ids, int start) {
        checkLength(ids);
        int count = ids.length - start;
        if (count > 0) {
            float[] rows = forwardBatch(ids, start);
            calls += count;
            last = outputProbabilities(Arrays.copyOfRange(rows, (count - 1) * hidden, count * hidden));
        }
        return last.clone();
    }

    /**
     * The forward calls made so far.
     *
     * @return the count of tokens fed since the source was created
     */
    @Override
    public long forwardCalls() {
        return calls;
    }

    /**
     * The output steps made so far: how many times the final layer norm, the output projection and the softmax have
     * been computed, once per feed call that ends on a token.
     *
     * @return the count of output steps since the source was created
     */
    public long outputSteps() {
        return outputs;
    }

    /**
     * Runs one token at one position through all blocks and returns the hidden vector after the last block, before the
     * final layer norm. The keys and values of the position are kept per layer.
     *
     * @param id the token id
     * @param p the position of the token
     * @return the hidden vector of the token, hidden-wide
     */
    private float[] forward(long id, int p) {
        ensureCapacity(p + 1);
        float[] h = new float[hidden];
        for (int k = 0; k < hidden; k++) {
            h[k] = wteT[k * vocab + (int) id] + wpe[p * hidden + k];
        }
        for (int n = 0; n < blocks.length; n++) {
            Block b = blocks[n];
            float[] x = h.clone();
            b.ln1.applyInPlace(x, 1);
            float[] qkv = b.qkv.apply(x, 1);
            System.arraycopy(qkv, hidden, keys[n], p * hidden, hidden);
            System.arraycopy(qkv, 2 * hidden, values[n], p * hidden, hidden);
            float[] a = b.attnProj.apply(attend(qkv, n, p), 1);
            add(h, a);
            x = h.clone();
            b.ln2.applyInPlace(x, 1);
            float[] m = b.fc.apply(x, 1);
            Activation.GELU_TANH.applyInPlace(m);
            add(h, b.mlpProj.apply(m, 1));
        }
        return h;
    }

    /**
     * The output step: the final layer norm, the output projection onto the vocabulary and the softmax. It counts one
     * output step.
     *
     * @param h the hidden vector after the last block
     * @return the probabilities of the next token, one per vocabulary entry
     */
    private float[] outputProbabilities(float[] h) {
        outputs++;
        lnF.applyInPlace(h, 1);
        float[] logits = new float[vocab];
        matMul.multiply(h, wteT, logits, 1, hidden, vocab);
        return softmax(logits);
    }

    /**
     * The attention of the query at position p over the cached positions 0..p, for every head.
     *
     * @param qkv the query, key and value of the token, joined
     * @param n the layer
     * @param p the position of the token
     * @return the attention context, one hidden-wide vector
     */
    private float[] attend(float[] qkv, int n, int p) {
        float[] context = new float[hidden];
        double scale = 1.0 / Math.sqrt(HEAD_WIDTH);
        for (int hd = 0; hd < heads; hd++) {
            int off = hd * HEAD_WIDTH;
            double[] scores = new double[p + 1];
            double max = Double.NEGATIVE_INFINITY;
            for (int j = 0; j <= p; j++) {
                double s = 0;
                for (int d = 0; d < HEAD_WIDTH; d++) {
                    s += qkv[off + d] * keys[n][j * hidden + off + d];
                }
                scores[j] = s * scale;
                max = Math.max(max, scores[j]);
            }
            double total = 0;
            for (int j = 0; j <= p; j++) {
                scores[j] = Math.exp(scores[j] - max);
                total += scores[j];
            }
            for (int j = 0; j <= p; j++) {
                double w = scores[j] / total;
                for (int d = 0; d < HEAD_WIDTH; d++) {
                    context[off + d] += (float) (w * values[n][j * hidden + off + d]);
                }
            }
        }
        return context;
    }

    /**
     * Grows the per-layer key and value arrays so they hold the given number of positions.
     *
     * @param positions the positions the arrays must hold
     */
    private void ensureCapacity(int positions) {
        if (keys.length > 0 && keys[0].length >= positions * hidden) {
            return;
        }
        int current = keys.length > 0 ? keys[0].length / hidden : 0;
        int size = Math.min(MAX_POSITIONS, Math.max(positions, 2 * current)) * hidden;
        for (int n = 0; n < keys.length; n++) {
            keys[n] = Arrays.copyOf(keys[n], size);
            values[n] = Arrays.copyOf(values[n], size);
        }
    }

    /**
     * Adds one vector to another, in place.
     *
     * @param h the vector that receives the sum
     * @param a the vector added to it
     */
    private void add(float[] h, float[] a) {
        for (int k = 0; k < h.length; k++) {
            h[k] += a[k];
        }
    }

    /**
     * A numerically stable softmax: the maximum is subtracted before the exponential.
     *
     * @param logits the logits over the vocabulary
     * @return the probabilities, one per logit, summing to one
     */
    private static float[] softmax(float[] logits) {
        float max = Float.NEGATIVE_INFINITY;
        for (float v : logits) {
            max = Math.max(max, v);
        }
        double total = 0;
        double[] e = new double[logits.length];
        for (int i = 0; i < logits.length; i++) {
            e[i] = Math.exp(logits[i] - max);
            total += e[i];
        }
        float[] out = new float[logits.length];
        for (int i = 0; i < logits.length; i++) {
            out[i] = (float) (e[i] / total);
        }
        return out;
    }

    /**
     * The reference feed: the ids from start on, one token at a time, the way feed did before it took one batch.
     *
     * @param ids the whole id sequence of the context
     * @param start the first position that is not yet fed
     * @return the next-token probabilities after the last id fed
     */
    float[] feedStepwise(long[] ids, int start) {
        checkLength(ids);
        for (int i = start; i < ids.length; i++) {
            float[] hidden = forward(ids[i], i);
            calls++;
            if (i == ids.length - 1) {
                last = outputProbabilities(hidden);
            }
        }
        return last.clone();
    }

    /**
     * Refuses a sequence longer than the model's positions.
     *
     * @param ids the whole id sequence of the context
     * @throws IllegalArgumentException when the sequence is longer than the model's 1024 positions
     */
    private static void checkLength(long[] ids) {
        if (ids.length > MAX_POSITIONS) {
            throw new IllegalArgumentException("the sequence has " + ids.length + " tokens; the model takes at most "
                    + MAX_POSITIONS + " positions");
        }
    }

    /**
     * Runs the ids from start on through all blocks as one batch: per layer the layer norms and each matrix product
     * (qkv, attention projection, fc, mlp projection) run over all new ids at once, and the attention of the id at
     * position p sees the kept keys and values and those of the earlier ids of the batch, positions 0..p, never a
     * later one. The keys and values of every new position are kept per layer.
     *
     * @param ids the whole id sequence of the context
     * @param start the first position that is not yet fed, less than ids.length
     * @return the hidden vectors of the new ids, one hidden-wide row each, before the final layer norm
     */
    private float[] forwardBatch(long[] ids, int start) {
        int t = ids.length - start;
        ensureCapacity(ids.length);
        float[] h = new float[t * hidden];
        for (int r = 0; r < t; r++) {
            int p = start + r;
            for (int k = 0; k < hidden; k++) {
                h[r * hidden + k] = wteT[k * vocab + (int) ids[p]] + wpe[p * hidden + k];
            }
        }
        for (int n = 0; n < blocks.length; n++) {
            Block b = blocks[n];
            float[] x = h.clone();
            b.ln1.applyInPlace(x, t);
            float[] qkv = b.qkv.apply(x, t);
            for (int r = 0; r < t; r++) {
                System.arraycopy(qkv, r * 3 * hidden + hidden, keys[n], (start + r) * hidden, hidden);
                System.arraycopy(qkv, r * 3 * hidden + 2 * hidden, values[n], (start + r) * hidden, hidden);
            }
            float[] context = new float[t * hidden];
            for (int r = 0; r < t; r++) {
                float[] row = Arrays.copyOfRange(qkv, r * 3 * hidden, (r + 1) * 3 * hidden);
                System.arraycopy(attend(row, n, start + r), 0, context, r * hidden, hidden);
            }
            add(h, b.attnProj.apply(context, t));
            x = h.clone();
            b.ln2.applyInPlace(x, t);
            float[] m = b.fc.apply(x, t);
            Activation.GELU_TANH.applyInPlace(m);
            add(h, b.mlpProj.apply(m, t));
        }
        return h;
    }
}
