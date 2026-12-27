package com.example.desc;

/** The component implementation the descriptors name. */
public class Provider {

    /** Named by the component's deactivate attribute; only test code calls it. Must NOT be reported. */
    public void deactivate() {
    }

    /** Named by no descriptor; only test code calls it. Must be reported. */
    public void plainHollow() {
    }

    /** Named by a descriptor whose implementation class is Other, not Provider; only test code calls it. Must be reported. */
    public void onlyNamedElsewhere() {
    }
}
