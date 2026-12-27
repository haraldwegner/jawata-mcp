package org.jawata.mcp.embed;

/** Writes our own {@code .safetensors} file from a checked table. */
final class SafeTensorsWriter {

    private SafeTensorsWriter() {
    }

    static String write(java.nio.file.Path source, SafeTensorsHeader.Table table, java.nio.file.Path target)
            throws java.io.IOException {
        java.util.List<SafeTensorsHeader.Tensor> sorted = new java.util.ArrayList<>(table.tensors());
        sorted.sort(java.util.Comparator.comparing(SafeTensorsHeader.Tensor::name));
        java.util.Map<String, Object> header = new java.util.LinkedHashMap<>();
        long begin = 0;
        for (SafeTensorsHeader.Tensor t : sorted) {
            long len = t.end() - t.begin();
            java.util.Map<String, Object> entry = new java.util.LinkedHashMap<>();
            entry.put("dtype", t.dtype());
            entry.put("shape", t.shape());
            entry.put("data_offsets", java.util.List.of(begin, begin + len));
            header.put(t.name(), entry);
            begin += len;
        }
        byte[] json = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsBytes(header);
        int padded = (json.length + 7) / 8 * 8;
        byte[] headerBytes = java.util.Arrays.copyOf(json, padded);
        java.util.Arrays.fill(headerBytes, json.length, padded, (byte) ' ');
        byte[] all = java.nio.file.Files.readAllBytes(source);
        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(8 + padded + (int) begin)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putLong(padded)
                .put(headerBytes);
        for (SafeTensorsHeader.Tensor t : sorted) {
            buf.put(all, (int) (table.dataStart() + t.begin()), (int) (t.end() - t.begin()));
        }
        byte[] out = buf.array();
        java.nio.file.Files.write(target, out);
        return java.util.HexFormat.of().formatHex(
                WeightsFetcher.digest(out));
    }
}
