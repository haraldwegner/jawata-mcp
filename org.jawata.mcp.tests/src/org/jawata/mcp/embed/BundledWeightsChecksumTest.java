package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.InputStream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** The build test of the bundled weights: the file inside the build is the file the pin names. */
class BundledWeightsChecksumTest {

    /** The pin of {@code model.safetensors} in the bundled weights.pins resource. */
    private static WeightsPin modelPin() {
        return WeightsPin.parseAll(CompletionWeights.bundledPins()).stream()
                .filter(p -> p.fileName().equals("model.safetensors"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("the bundled weights.pins holds no pin of model.safetensors"));
    }

    @Test
    void the_bundled_pins_resource_holds_a_pin_of_the_model_file() {
        assertEquals("model.safetensors", modelPin().fileName());
    }

    @Test
    void the_bundled_model_has_the_sha256_the_pin_names() throws Exception {
        try (InputStream in = BundledWeightsChecksumTest.class.getResourceAsStream("/complete/model.safetensors")) {
            Assumptions.assumeTrue(in != null, "weights not bundled in this build");
            String own = WeightsFixtures.sha256(in.readAllBytes());
            assertFalse(modelPin().ownSha256().isEmpty(), "the pin of the bundled model is still unfetched");
            assertEquals(modelPin().ownSha256(), own);
        }
    }
}
