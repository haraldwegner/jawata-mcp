package org.jawata.mcp.embed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Step W1b, D6: the engine jar holds the 32-bit weights with their pinned checksum and no 16-bit file or class.
 *
 * <p>The test opens the built bundle jar and reports every entry that is a 16-bit file or class: a file whose name holds
 * {@code f16}, {@code bf16} or {@code fp16}; a class whose bytes hold the half-precision conversion
 * {@code Float.float16ToFloat} (the call {@link SafeTensors#halfToFloat} compiles to); a {@code .safetensors} entry whose
 * header declares a tensor of dtype {@code F16} or {@code BF16}. A {@code .safetensors} header that cannot be read counts
 * as 16-bit too. The header is read from the entry's own stream, its first 8 bytes and its JSON header only, so the
 * 352 MB body is never read. {@code I64} tensors (the {@code position_ids} bookkeeping of the 32-bit weights) are not
 * weights and are not counted, as {@link SafeTensors#read} skips them.</p>
 */
class JarHoldsNoSixteenBitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final byte[] MARKER = "float16ToFloat".getBytes(StandardCharsets.US_ASCII);

    /** The entries of the jar that may be 16-bit, by their path inside the jar. */
    private static final Set<String> ALLOWED = Set.of(
            // MiniLM's own, on origin/main, kept by decision of the pm 2026-12-27, reported to main
            "embed/model-f16.safetensors",
            // MiniLM's own, on origin/main, kept by decision of the pm 2026-12-27, reported to main
            "org/jawata/mcp/embed/SafeTensors.class",
            // MiniLM's own, on origin/main, kept by decision of the pm 2026-12-27, reported to main
            "org/jawata/mcp/embed/MiniLmEmbedder.class");

    @Test
    void theBundledJarHoldsNoSixteenBitEntryOutsideTheAllowlist() throws IOException {
        List<String> offending = offenders(bundledJar(), ALLOWED);
        assertTrue(offending.isEmpty(), "16-bit entries in the bundle jar: " + offending);
    }

    @Test
    void aJarHoldingOnlyTheAllowlistedItemsPasses(@TempDir Path dir) throws IOException {
        Path jar = jarWith(dir, miniLmEntries());
        assertEquals(List.of(), offenders(jar, ALLOWED));
    }

    @Test
    void theSameJarWithoutTheAllowlistFailsAndNamesTheMiniLmEntries(@TempDir Path dir) throws IOException {
        Path jar = jarWith(dir, miniLmEntries());
        assertEquals(Set.of("embed/model-f16.safetensors", "org/jawata/mcp/embed/SafeTensors.class",
                "org/jawata/mcp/embed/MiniLmEmbedder.class"), new HashSet<>(offenders(jar, Set.of())));
    }

    @Test
    void aF16ResourceOutsideTheAllowlistFailsAndIsNamed(@TempDir Path dir) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>(miniLmEntries());
        entries.put("embed/planted.f16", "planted\n".getBytes(StandardCharsets.UTF_8));
        Path jar = jarWith(dir, entries);
        assertEquals(List.of("embed/planted.f16"), offenders(jar, ALLOWED));
    }

    @Test
    void theThirtyTwoBitWeightsEntryDoesNotFail(@TempDir Path dir) throws IOException {
        String header = "{\"w\":{\"dtype\":\"F32\",\"shape\":[1],\"data_offsets\":[0,4]},"
                + "\"position_ids\":{\"dtype\":\"I64\",\"shape\":[1],\"data_offsets\":[4,12]}}";
        Path jar = jarWith(dir, Map.of("complete/model.safetensors", safetensors(header, 12)));
        assertEquals(List.of(), offenders(jar, Set.of()));
    }

    /** The three allowlisted items as a jar holds them: the MiniLM weights and the two classes that read them. */
    private static Map<String, byte[]> miniLmEntries() throws IOException {
        String header = "{\"w\":{\"dtype\":\"F16\",\"shape\":[2],\"data_offsets\":[0,4]}}";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("embed/model-f16.safetensors", safetensors(header, 4));
        entries.put("org/jawata/mcp/embed/SafeTensors.class", classBytes());
        entries.put("org/jawata/mcp/embed/MiniLmEmbedder.class", classBytes());
        return entries;
    }

    private static byte[] classBytes() throws IOException {
        try (InputStream in = SafeTensors.class.getResourceAsStream("/org/jawata/mcp/embed/SafeTensors.class")) {
            Assumptions.assumeTrue(in != null, "SafeTensors.class is not on the test classpath");
            return in.readAllBytes();
        }
    }

    /** A safetensors file with the given JSON header and a body of zero bytes. */
    private static byte[] safetensors(String header, int bodyBytes) {
        byte[] head = header.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(8 + head.length + bodyBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.putLong(head.length).put(head).put(new byte[bodyBytes]);
        return buf.array();
    }

    private static Path jarWith(Path dir, Map<String, byte[]> entries) throws IOException {
        Path jar = dir.resolve("test.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }

    /** The one engine bundle jar of the built dist; the test is skipped when the dist is not built. */
    private static Path bundledJar() throws IOException {
        Path bundles = Path.of(System.getProperty("user.dir"), "build", "dist", "target", "dist", "bundles");
        Assumptions.assumeTrue(Files.isDirectory(bundles), "no built dist at " + bundles);
        try (Stream<Path> files = Files.list(bundles)) {
            List<Path> found = files.filter(p -> p.getFileName().toString().matches("org\\.jawata\\.mcp-.*\\.jar"))
                    .toList();
            Assumptions.assumeFalse(found.isEmpty(), "no engine bundle jar in " + bundles);
            assertEquals(1, found.size(), "one engine bundle jar in " + bundles + ": " + found);
            return found.get(0);
        }
    }

    /** The entries of the jar that are 16-bit and not allowed, in the order the jar holds them. */
    private static List<String> offenders(Path jar, Set<String> allowed) throws IOException {
        List<String> offending = new ArrayList<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || allowed.contains(name)) {
                    continue;
                }
                if (sixteenBitName(name) || sixteenBitClass(zip, entry) || sixteenBitWeights(zip, entry)) {
                    offending.add(name);
                }
            }
        }
        return offending;
    }

    private static boolean sixteenBitName(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("f16") || lower.contains("bf16") || lower.contains("fp16");
    }

    private static boolean sixteenBitClass(ZipFile zip, ZipEntry entry) throws IOException {
        if (!entry.getName().endsWith(".class")) {
            return false;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            return indexOf(in.readAllBytes(), MARKER) >= 0;
        }
    }

    private static boolean sixteenBitWeights(ZipFile zip, ZipEntry entry) throws IOException {
        if (!entry.getName().endsWith(".safetensors")) {
            return false;
        }
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] length = in.readNBytes(8);
            if (length.length < 8) {
                return true;
            }
            long headerLength = ByteBuffer.wrap(length).order(ByteOrder.LITTLE_ENDIAN).getLong();
            if (headerLength < 2 || headerLength > 100_000_000L) {
                return true;
            }
            JsonNode header;
            try {
                header = JSON.readTree(in.readNBytes((int) headerLength));
            } catch (IOException unreadable) {
                return true;
            }
            if (header == null || !header.isObject()) {
                return true;
            }
            var fields = header.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                if (field.getKey().equals("__metadata__")) {
                    continue;
                }
                String dtype = field.getValue().path("dtype").asText();
                if (dtype.equals("F16") || dtype.equals("BF16")) {
                    return true;
                }
            }
            return false;
        }
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
