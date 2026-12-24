package com.example.desc;

/** The reference holder: its bind and unbind methods are named by a reference element. */
public class LspFace {

    /** Named by the reference's bind attribute; only test code calls it. Must NOT be reported. */
    public void bindProvider(Provider provider) {
    }

    /** Named by the reference's unbind attribute; only test code calls it. Must NOT be reported. */
    public void unbindProvider(Provider provider) {
    }
}
