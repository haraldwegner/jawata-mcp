package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * ByteLevelBpe on the real GPT-2 tokenizer.json. Gated: the assertions run only when the file exists;
 * otherwise the test prints that it was skipped and passes.
 */
class ByteLevelBpeRealFileTest {

    /** The tokenizer.json fetched for the real model, when it has been fetched. */
    static final Path FILE = Path.of("/tmp/28i-s3-model-weights/tokenizer.json");

    @Test
    void theRealGpt2TokenizerHasItsVocabularyAndRoundTripsTexts() throws IOException {
        if (!Files.exists(FILE)) {
            System.out.println("SKIPPED: " + FILE + " does not exist, the real-file assertions did not run");
            return;
        }
        ByteLevelBpe bpe = ByteLevelBpe.read(FILE);
        assertEquals(50257, bpe.vocabularySize());
        // From memory of GPT-2, not verified against the file: if the file gives other ids, the test reports them.
        assertArrayEquals(new long[] {15496, 995}, bpe.encode("Hello world"));
        for (String text : new String[] {"This is actually a test.", "the caf\u00e9", "x = 1 + 2;", "  two spaces", "don't stop"}) {
            assertEquals(text, bpe.decode(bpe.encode(text)));
        }
    }
}
