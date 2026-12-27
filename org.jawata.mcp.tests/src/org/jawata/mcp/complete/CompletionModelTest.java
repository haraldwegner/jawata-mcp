package org.jawata.mcp.complete;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pins the word-completion model: what it holds, how it closes, how the bundled copy is found and copied, and that the weights folder of the build answers a completion.
 */
class CompletionModelTest {

    /**
     * A folder that is removed with the test; JUnit gives each test its own.
     */
    @TempDir
    Path temp;

    /**
     * A model built over the stand-in word source returns that same word source from words().
     *
     * @throws Exception never in practice
     */
    @Test
    void wordsReturnsTheWordSourceItWasBuiltFrom() throws Exception {
        ModelWords words = new ModelWords(new SyntheticModel(List.of("\n", ".", "alpha", "beta")));
        try (CompletionModel model = new CompletionModel(words)) {
            assertSame(words, model.words());
        }
    }

    /**
     * After close(), words() throws IllegalStateException.
     *
     * @throws Exception never in practice
     */
    @Test
    void wordsThrowsAfterClose() throws Exception {
        CompletionModel model = new CompletionModel(new ModelWords(new SyntheticModel(List.of("\n", ".", "alpha"))));
        model.close();
        assertThrows(IllegalStateException.class, model::words);
    }

    /**
     * A class loader that finds no resources makes openBundled(ClassLoader) throw IllegalStateException with the message that the model is not bundled.
     */
    @Test
    void openBundledWithoutResourceSaysNotBundled() {
        ClassLoader loader = new URLClassLoader(new URL[0], null);
        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> CompletionModel.openBundled(loader));
        assertEquals("the completion model is not bundled", thrown.getMessage());
    }

    /**
     * copyInto returns the sum of the two sizes the first time, writes the bytes given, and returns 0 when the files are already there with the same size.
     *
     * @throws IOException when the temporary folder cannot be written
     */
    @Test
    void copyIntoCopiesOnceThenSkips() throws IOException {
        byte[] model = "model-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] tokenizer = "tok".getBytes(StandardCharsets.UTF_8);

        long first = CompletionModel.copyInto(new ByteArrayInputStream(model),
                new ByteArrayInputStream(tokenizer), temp);
        assertEquals(model.length + tokenizer.length, first);
        assertEquals("model-bytes", Files.readString(temp.resolve("model.safetensors")));
        assertEquals("tok", Files.readString(temp.resolve("tokenizer.json")));

        long second = CompletionModel.copyInto(new ByteArrayInputStream(model),
                new ByteArrayInputStream(tokenizer), temp);
        assertEquals(0, second);
    }

    /**
     * open(folder) on the build's weights cache returns a model whose candidates for the prefix "ac" after "This is " are not empty; skipped when the cache is absent.
     *
     * @throws Exception when the weights or the tokenizer cannot be read
     */
    @Test
    void openOnTheBuildWeightsAnswersACompletion() throws Exception {
        Path folder = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
        Assumptions.assumeTrue(Files.isRegularFile(folder.resolve("model.safetensors")),
                "weights not found in " + folder);
        try (CompletionModel model = CompletionModel.open(folder)) {
            assertFalse(model.words().candidates("This is ", "ac", 5).isEmpty());
        }
    }
}
