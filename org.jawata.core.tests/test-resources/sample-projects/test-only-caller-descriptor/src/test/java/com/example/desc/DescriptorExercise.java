package com.example.desc;

/** The test side: plain class, no JUnit import, no annotation, not named *Test. */
public class DescriptorExercise {

    public void callEveryFixtureMember() {
        Provider provider = new Provider();
        provider.deactivate();
        provider.plainHollow();
        provider.onlyNamedElsewhere();
        LspFace face = new LspFace();
        face.bindProvider(provider);
        face.unbindProvider(provider);
    }
}
