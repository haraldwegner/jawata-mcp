package org.jawata.mcp.embed;

/** The engine's first fetcher: pins the weights by checksum and writes our own checked copy. */
public final class WeightsFetcher {

    private WeightsFetcher() {
    }

    public static java.nio.file.Path fetch(java.net.URI source, WeightsPin pin, java.nio.file.Path folder)
            throws java.io.IOException {
        String name = pin.fileName();
        boolean safetensors = name.endsWith(".safetensors");
        boolean json = name.endsWith(".json");
        if (!safetensors && !json) {
            throw new WeightsRefused("1", name + ": check 1 refused it: the name is neither .safetensors nor .json");
        }
        java.nio.file.Path temp = java.nio.file.Files.createTempFile(folder, "fetch-", ".part");
        try {
            String sourceSha;
            try (java.io.InputStream in = source.toURL().openStream()) {
                sourceSha = copyAndHash(in, temp);
            }
            if (!sourceSha.equals(pin.sourceSha256())) {
                throw new WeightsRefused("pin", name + ": check pin refused it: the source sha256 " + sourceSha
                        + " is not the pinned " + pin.sourceSha256());
            }
            java.nio.file.Path out = folder.resolve(name);
            String ownSha = safetensors
                    ? SafeTensorsWriter.write(temp, SafeTensorsHeader.read(temp), out)
                    : writeJson(temp, out, name);
            if (!pin.ownSha256().isEmpty() && !pin.ownSha256().equals(ownSha)) {
                java.nio.file.Files.deleteIfExists(out);
                throw new WeightsRefused("3", name + ": check 3 refused it: our own file's sha256 " + ownSha
                        + " is not the pinned " + pin.ownSha256());
            }
            return out;
        } finally {
            java.nio.file.Files.deleteIfExists(temp);
        }
    }

    /** Streams {@code in} into {@code to} and returns the lowercase hex sha256 of what was copied. */
    private static String copyAndHash(java.io.InputStream in, java.nio.file.Path to) throws java.io.IOException {
        java.security.MessageDigest md = newDigest();
        try (java.io.OutputStream out = java.nio.file.Files.newOutputStream(to)) {
            byte[] buf = new byte[1 << 16];
            int r;
            while ((r = in.read(buf)) != -1) {
                md.update(buf, 0, r);
                out.write(buf, 0, r);
            }
        }
        return java.util.HexFormat.of().formatHex(md.digest());
    }

    /** Writes the parsed JSON object of {@code temp} to {@code out}, compact with sorted keys; returns its sha256. */
    private static String writeJson(java.nio.file.Path temp, java.nio.file.Path out, String name)
            throws java.io.IOException {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        Object tree;
        try {
            tree = mapper.readValue(java.nio.file.Files.readAllBytes(temp), Object.class);
        } catch (java.io.IOException e) {
            throw new WeightsRefused("1", name + ": check 1 refused it: the content is not JSON");
        }
        if (!(tree instanceof java.util.Map)) {
            throw new WeightsRefused("1", name + ": check 1 refused it: the content is not a JSON object");
        }
        byte[] bytes = mapper.writeValueAsBytes(tree);
        java.nio.file.Files.write(out, bytes);
        return java.util.HexFormat.of().formatHex(digest(bytes));
    }

    /** The sha256 of {@code bytes}, as the checks of the fetcher and the writer compare it. */
    static byte[] digest(byte[] bytes) {
        return newDigest().digest(bytes);
    }

    private static java.security.MessageDigest newDigest() {
        try {
            return java.security.MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
