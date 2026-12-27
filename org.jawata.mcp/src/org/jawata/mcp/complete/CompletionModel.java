package org.jawata.mcp.complete;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.jawata.mcp.embed.CompletionWeights;

/**
 * The word-completion model, built from the bundled or a given weights folder: the words that a completion asks for come from a {@link ModelWords} over a {@link Gpt2LogitSource}.
 */
public final class CompletionModel implements AutoCloseable {

    /** The word source this model answers from; null once the model is closed. */
    private ModelWords words;

    /**
     * Creates a model over the given word source.
     *
     * @param words the word source this model answers from
     */
    public CompletionModel(ModelWords words) {
        this.words = words;
    }

    /**
     * Returns the word source of this model.
     *
     * @return the word source
     * @throws IllegalStateException when the model is closed
     */
    public ModelWords words() {
        if (words == null) {
            throw new IllegalStateException("the completion model is closed");
        }
        return words;
    }

    /**
     * Drops the reference to the word source.
     */
    @Override
    public void close() {
        words = null;
    }

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CompletionModel.class);

    /** The log line the last open of a model logged; null until a model has been opened. */
    static String lastLoadLine;

    /**
     * Returns the line the model logs when it is opened.
     *
     * @param weightBytes the size of the weights file in bytes
     * @param millis the milliseconds the opening took
     * @return the log line text
     */
    static String loadLine(long weightBytes, long millis) {
        return "completion model loaded: " + weightBytes + " bytes of weights in " + millis + " ms";
    }

    /**
     * Opens the model that a weights folder holds. It times the opening, sets {@link #lastLoadLine} to the load line of
     * the weights' size and that time, and logs that line once at INFO.
     *
     * @param folder the folder with model.safetensors, tokenizer.json and weights.pins
     * @return the opened model
     */
    public static CompletionModel open(Path folder) {
        long started = System.nanoTime();
        try {
            CompletionWeights weights = CompletionWeights.open(folder, CompletionWeights.bundledPins());
            ByteLevelBpe tokenizer = ByteLevelBpe.read(weights.tokenizerJson());
            CompletionModel model = new CompletionModel(new ModelWords(new Gpt2LogitSource(weights, tokenizer)));
            long millis = (System.nanoTime() - started) / 1_000_000L;
            lastLoadLine = loadLine(Files.size(folder.resolve("model.safetensors")), millis);
            LOG.info(lastLoadLine);
            return model;
        } catch (IOException e) {
            throw new UncheckedIOException("the completion model could not be read from " + folder, e);
        }
    }

    /**
     * Opens the model bundled with this build.
     *
     * @return the opened model
     * @throws IllegalStateException when the model is not bundled
     */
    public static CompletionModel openBundled() {
        return openBundled(CompletionModel.class.getClassLoader());
    }

    /**
     * Opens the bundled model through the given class loader: from its folder when the files are on disk, otherwise copied out of the jar into a temporary folder named for the model's hash.
     *
     * @param loader the loader that finds the complete resources
     * @return the opened model
     * @throws IllegalStateException when the resource is missing
     */
    static CompletionModel openBundled(ClassLoader loader) {
        URL model = loader.getResource("complete/model.safetensors");
        if (model == null) {
            throw new IllegalStateException("the completion model is not bundled");
        }
        try {
            if ("file".equals(model.getProtocol())) {
                Path folder = Path.of(model.toURI()).getParent();
                if (Files.isRegularFile(folder.resolve("tokenizer.json"))) {
                    return open(folder);
                }
            }
            String own = ownSha(CompletionWeights.bundledPins());
            Path folder = Path.of(System.getProperty("java.io.tmpdir"), "jawata-completion-" + own.substring(0, 12));
            try (InputStream modelBytes = loader.getResourceAsStream("complete/model.safetensors");
                 InputStream tokenizerBytes = loader.getResourceAsStream("complete/tokenizer.json")) {
                copyInto(modelBytes, tokenizerBytes, folder);
            }
            return open(folder);
        } catch (IOException | URISyntaxException e) {
            throw new UncheckedIOException(new IOException("the completion model could not be opened", e));
        }
    }

    /**
     * Copies the model and the tokenizer into a folder, skipping a file already there with the same size.
     *
     * @param model the model bytes
     * @param tokenizer the tokenizer bytes
     * @param folder the folder to copy into
     * @return the number of bytes copied
     * @throws IOException when a file cannot be written
     */
    static long copyInto(InputStream model, InputStream tokenizer, Path folder) throws IOException {
        Files.createDirectories(folder);
        long copied = copyOne(model, folder.resolve("model.safetensors"));
        return copied + copyOne(tokenizer, folder.resolve("tokenizer.json"));
    }

    /**
     * Copies one stream to one file, unless the file is already there with the stream's size.
     *
     * @param in the bytes to copy
     * @param target the file to write
     * @return the bytes copied, 0 when the file was already there
     * @throws IOException when the file cannot be written
     */
    private static long copyOne(InputStream in, Path target) throws IOException {
        long size = in.available();
        if (Files.isRegularFile(target) && Files.size(target) == size) {
            return 0;
        }
        return Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Reads the model's own sha256 from the pins text: the line {@code model.safetensors <source> <own>}.
     *
     * @param pins the pins text
     * @return the own sha256 of the model
     * @throws IOException when the pins text has no model line
     */
    private static String ownSha(String pins) throws IOException {
        for (String line : pins.split("\n")) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length >= 3 && parts[0].equals("model.safetensors")) {
                return parts[2];
            }
        }
        throw new IOException("no model.safetensors line in the pins");
    }
}
