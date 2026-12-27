package org.jawata.mcp.embed;

/**
 * The build step that brings the pinned weights into the build: for each pin it takes the file from the
 * cache folder when the cached file passes the own-sha test of check 4, else fetches it with
 * {@link WeightsFetcher}, and then copies the file to the target folder.
 */
public final class FetchWeights {

    /** The system property that allows the first fetch of a file whose pin is still unfetched. */
    private static final String FIRST_FETCH = "jawata.weights.firstFetch";

    /** The folder the distilgpt2 files are fetched from: the Hugging Face address, ending in a slash. */
    private static final String SOURCE = "https://huggingface.co/distilbert/distilgpt2/resolve/main/";

    private FetchWeights() {
    }

    /**
     * Runs the step. {@code args} are the pins file, the cache folder and the target folder. For each file
     * it fetched it prints {@code PIN <file> <source sha256> <own sha256>}; a pin whose source sha is
     * {@code -} is fetched (source sha taken from the download, not checked) only when
     * {@code jawata.weights.firstFetch=true}, else {@code no pin for <file>: skipped} is printed.
     *
     * @param args the pins file, the cache folder and the target folder, in that order
     * @throws Exception when a file cannot be read, fetched or copied
     */
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("usage: FetchWeights <pins file> <cache folder> <target folder>");
        }
        java.nio.file.Path cache = java.nio.file.Path.of(args[1]);
        java.nio.file.Path target = java.nio.file.Path.of(args[2]);
        String pinsText = java.nio.file.Files.readString(java.nio.file.Path.of(args[0]));
        for (WeightsPin pin : WeightsPin.parseAll(pinsText)) {
            String name = pin.fileName();
            boolean unfetched = pin.sourceSha256().equals("-");
            if (unfetched && !Boolean.getBoolean(FIRST_FETCH)) {
                System.out.println("no pin for " + name + ": skipped");
                continue;
            }
            java.nio.file.Files.createDirectories(cache);
            java.nio.file.Path cached = cache.resolve(name);
            if (unfetched || !usable(cached, pin)) {
                String sourceSha = unfetched ? firstFetch(name, cache) : fetch(pin, cache);
                System.out.println("PIN " + name + " " + sourceSha + " " + sha256Of(cached));
            }
            java.nio.file.Files.createDirectories(target);
            java.nio.file.Files.copy(cached, target.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** True when {@code cached} exists, has the pinned own sha256, and (a .safetensors file) passes check 4. */
    private static boolean usable(java.nio.file.Path cached, WeightsPin pin) throws java.io.IOException {
        if (!java.nio.file.Files.isRegularFile(cached) || pin.ownSha256().isEmpty()
                || !sha256Of(cached).equals(pin.ownSha256())) {
            return false;
        }
        if (pin.fileName().endsWith(".safetensors")) {
            try {
                WeightsFile.open(cached, pin);
            } catch (WeightsRefused e) {
                return false;
            }
        }
        return true;
    }

    /** Fetches the pinned file into {@code cache} with checks 1 to 3 and the pin; returns the pinned source sha256. */
    private static String fetch(WeightsPin pin, java.nio.file.Path cache) throws java.io.IOException {
        WeightsFetcher.fetch(java.net.URI.create(SOURCE + pin.fileName()), pin, cache);
        return pin.sourceSha256();
    }

    /**
     * Fetches a file whose pin is unfetched: downloads it, takes its source sha256 from the download (not
     * checked against anything) and passes it through {@link WeightsFetcher} into {@code cache}.
     * Returns that source sha256.
     */
    private static String firstFetch(String name, java.nio.file.Path cache) throws java.io.IOException {
        java.nio.file.Path download = java.nio.file.Files.createTempFile(cache, "download-", ".part");
        try {
            try (java.io.InputStream in = java.net.URI.create(SOURCE + name).toURL().openStream()) {
                java.nio.file.Files.copy(in, download, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            String sourceSha = sha256Of(download);
            WeightsFetcher.fetch(download.toUri(), new WeightsPin(name, sourceSha, ""), cache);
            return sourceSha;
        } finally {
            java.nio.file.Files.deleteIfExists(download);
        }
    }

    /** The lowercase hex sha256 of the file at {@code file}. */
    private static String sha256Of(java.nio.file.Path file) throws java.io.IOException {
        return java.util.HexFormat.of().formatHex(WeightsFetcher.digest(java.nio.file.Files.readAllBytes(file)));
    }
}
