package org.jawata.mcp.embed;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * Tiny synthetic weight files for the weights tests. Each is made at test
 * time in a temporary folder under /tmp; no real weights are read and no
 * network is used.
 */
final class WeightsFixtures {

    /** Two tensors: {@code a} F32 of shape [2,2] (16 bytes) and {@code b} F32 of shape [3] (12 bytes). */
    static final String HEADER = "{\"a\":{\"dtype\":\"F32\",\"shape\":[2,2],\"data_offsets\":[0,16]},"
            + "\"b\":{\"dtype\":\"F32\",\"shape\":[3],\"data_offsets\":[16,28]}}";

    /** The same header with a {@code __metadata__} entry added first. */
    static final String HEADER_WITH_METADATA = "{\"__metadata__\":{\"format\":\"pt\"}," + HEADER.substring(1);

    private WeightsFixtures() {
    }

    /** A new empty temporary folder under /tmp. */
    static Path folder() throws IOException {
        return Files.createTempDirectory(Path.of("/tmp"), "weights-test-");
    }

    /** {@code n} bytes with a recognisable pattern: 1, 2, 3, ... */
    static byte[] data(int n) {
        byte[] d = new byte[n];
        for (int i = 0; i < n; i++) {
            d[i] = (byte) (i + 1);
        }
        return d;
    }

    /** A file: the 8-byte little-endian header length, the header bytes, then the data bytes. */
    static byte[] file(String header, byte[] data) {
        byte[] h = header.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + h.length + data.length)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(h.length)
                .put(h)
                .put(data)
                .array();
    }

    /** The valid two-tensor file: header {@link #HEADER} and 28 data bytes. */
    static byte[] valid() {
        return file(HEADER, data(28));
    }

    /** The valid file with a {@code __metadata__} entry and five junk bytes after the last range. */
    static byte[] withMetadataAndTrailingJunk() {
        byte[] junk = {'j', 'u', 'n', 'k', '!'};
        byte[] d = Arrays.copyOf(data(28), 33);
        System.arraycopy(junk, 0, d, 28, junk.length);
        return file(HEADER_WITH_METADATA, d);
    }

    /** A copy of {@code f} whose first eight bytes hold {@code n} as a little-endian header length. */
    static byte[] withHeaderLength(byte[] f, long n) {
        byte[] copy = f.clone();
        ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN).putLong(0, n);
        return copy;
    }

    /** Writes {@code content} as {@code name} in {@code folder} and returns the path. */
    static Path write(Path folder, String name, byte[] content) throws IOException {
        Path p = folder.resolve(name);
        Files.write(p, content);
        return p;
    }

    /** The lowercase hex sha256 of {@code bytes}. */
    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The lowercase hex sha256 of the file at {@code p}. */
    static String sha256(Path p) throws IOException {
        return sha256(Files.readAllBytes(p));
    }

    /** The pin of a file name with the given checksums. */
    static WeightsPin pin(String fileName, String sourceSha256, String ownSha256) {
        return new WeightsPin(fileName, sourceSha256, ownSha256);
    }
}
