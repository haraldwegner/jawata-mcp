package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** SelfAttention with identity projections and one head: the mask decides what position 0 sees. */
class SelfAttentionTest {

    private static SelfAttention identityAttention() {
        float[] identity = {1, 0, 0, 1};
        float[] zero = {0, 0};
        MatMul mm = new ScalarMatMul();
        return new SelfAttention(
            new Linear(identity, zero, 2, 2, mm),
            new Linear(identity, zero, 2, 2, mm),
            new Linear(identity, zero, 2, 2, mm),
            new Linear(identity, zero, 2, 2, mm),
            1, 2);
    }

    @Test
    void causalOutputAtPositionZeroIgnoresLaterPositions() {
        SelfAttention attention = identityAttention();
        float[] before = {1, 0, 0, 1, 1, 1};
        float[] after = {1, 0, 5, 7, -2, 3};   // positions 1 and 2 changed
        float[] a = attention.apply(before, 3, SelfAttention.Mask.CAUSAL);
        float[] b = attention.apply(after, 3, SelfAttention.Mask.CAUSAL);
        assertArrayEquals(new float[] {a[0], a[1]}, new float[] {b[0], b[1]}, 1e-6f);
    }

    @Test
    void bidirectionalOutputAtPositionZeroSeesLaterPositions() {
        SelfAttention attention = identityAttention();
        float[] before = {1, 0, 0, 1, 1, 1};
        float[] after = {1, 0, 5, 7, -2, 3};   // positions 1 and 2 changed
        float[] a = attention.apply(before, 3, SelfAttention.Mask.BIDIRECTIONAL);
        float[] b = attention.apply(after, 3, SelfAttention.Mask.BIDIRECTIONAL);
        boolean changed = Math.abs(a[0] - b[0]) > 1e-4f || Math.abs(a[1] - b[1]) > 1e-4f;
        assertTrue(changed, "bidirectional position 0 must change when later positions change");
    }
}
