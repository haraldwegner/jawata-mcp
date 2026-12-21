package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Whether a named release tag fits the tag a release asks for (R-A2): one leading v is ignored on both sides, and a null or empty named tag
 * fits any tag.
 */
class ReleaseOrderNamedTagFitsTest {

    @Test
    @DisplayName("a null named tag fits any tag")
    void aNullNamedTagFitsAnyTag() {
        assertTrue(ReleaseOrder.namedTagFits(null, "v1.0"));
    }

    @Test
    @DisplayName("an empty named tag fits any tag")
    void anEmptyNamedTagFitsAnyTag() {
        assertTrue(ReleaseOrder.namedTagFits("", "v1.0"));
    }

    @Test
    @DisplayName("the same tag fits itself")
    void theSameTagFitsItself() {
        assertTrue(ReleaseOrder.namedTagFits("v1.0", "v1.0"));
    }

    @Test
    @DisplayName("one leading v is ignored on the named side")
    void aLeadingVIsIgnoredOnTheNamedSide() {
        assertTrue(ReleaseOrder.namedTagFits("v1.0", "1.0"));
    }

    @Test
    @DisplayName("one leading v is ignored on the tag side")
    void aLeadingVIsIgnoredOnTheTagSide() {
        assertTrue(ReleaseOrder.namedTagFits("1.0", "v1.0"));
    }

    @Test
    @DisplayName("a different version does not fit")
    void aDifferentVersionDoesNotFit() {
        assertFalse(ReleaseOrder.namedTagFits("v1.0", "v2.0"));
    }

    @Test
    @DisplayName("there is no prefix match")
    void thereIsNoPrefixMatch() {
        assertFalse(ReleaseOrder.namedTagFits("v1.0", "v1.0.1"));
    }
}
