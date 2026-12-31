package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * ByteLevelBpe on the real GPT-2 tokenizer.json bundled in the build. Gated by an assumption: the assertions run only when
 * the bundle carries the file; otherwise the test is reported as aborted with a written reason, never as passed.
 */
class ByteLevelBpeRealFileTest {

    /** Classpath resource of the tokenizer.json the build bundles beside the model. */
    static final String RESOURCE = "/complete/tokenizer.json";

    @Test
    void theRealGpt2TokenizerHasItsVocabularyAndRoundTripsTexts() throws IOException {
        Path file = copyBundledTokenizer();
        Assumptions.assumeTrue(file != null, "weights not bundled in this build");
        try {
            ByteLevelBpe bpe = ByteLevelBpe.read(file);
            assertEquals(50257, bpe.vocabularySize());
            // From memory of GPT-2, not verified against the file: if the file gives other ids, the test reports them.
            assertArrayEquals(new long[] {15496, 995}, bpe.encode("Hello world"));
            for (String text : new String[] {"This is actually a test.", "the caf\u00e9", "x = 1 + 2;", "  two spaces", "don't stop"}) {
                assertEquals(text, bpe.decode(bpe.encode(text)));
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    /** Copies the bundled resource to a temp file, or returns null when the build does not carry it. */
    private static Path copyBundledTokenizer() throws IOException {
        try (InputStream in = ByteLevelBpeRealFileTest.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                return null;
            }
            Path file = Files.createTempFile("tokenizer", ".json");
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            return file;
        }
    }
}
