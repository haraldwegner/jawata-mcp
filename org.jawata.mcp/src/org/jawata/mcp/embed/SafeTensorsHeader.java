package org.jawata.mcp.embed;

import java.util.List;

/** Validates the header of a {@code .safetensors} file (check 2) and returns its table of tensors. */
final class SafeTensorsHeader {

    private SafeTensorsHeader() {
    }

    static Table read(java.nio.file.Path file) throws java.io.IOException {
        String name = file.getFileName().toString();
        byte[] bytes = java.nio.file.Files.readAllBytes(file);
        if (bytes.length < 8) {
            throw refusal(name, "the file is shorter than its eight bytes of header length");
        }
        long n = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).getLong(0);
        if (n < 2 || n > 100_000_000L || n > bytes.length - 8) {
            throw refusal(name, "the header length " + n + " is outside 2..100000000 or past the end of the file");
        }
        com.fasterxml.jackson.databind.JsonNode root;
        try {
            root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                    new String(bytes, 8, (int) n, java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw refusal(name, "the header is not JSON");
        }
        if (root == null || !root.isObject()) {
            throw refusal(name, "the header is not a JSON object");
        }
        long dataSize = bytes.length - 8 - n;
        java.util.List<Tensor> tensors = new java.util.ArrayList<>();
        java.util.Iterator<java.util.Map.Entry<String, com.fasterxml.jackson.databind.JsonNode>> fields = root.fields();
        while (fields.hasNext()) {
            java.util.Map.Entry<String, com.fasterxml.jackson.databind.JsonNode> field = fields.next();
            if (!field.getKey().equals("__metadata__")) {
                tensors.add(tensor(name, field.getKey(), field.getValue(), dataSize));
            }
        }
        if (tensors.isEmpty()) {
            throw refusal(name, "the header names no tensor");
        }
        tensors.sort(java.util.Comparator.comparingLong(Tensor::begin));
        long next = 0;
        for (Tensor t : tensors) {
            if (t.begin() != next) {
                throw refusal(name, "the ranges of " + t.name() + " overlap or leave a gap");
            }
            next = t.end();
        }
        return new Table(tensors, 8 + n);
    }

    private static Tensor tensor(String file, String name, com.fasterxml.jackson.databind.JsonNode t, long dataSize)
            throws java.io.IOException {
        String dtype = t.path("dtype").isTextual() ? t.get("dtype").asText() : "";
        long size;
        if (dtype.equals("F32")) {
            size = 4;
        } else if (dtype.equals("F16") || dtype.equals("BF16")) {
            size = 2;
        } else {
            throw refusal(file, name + " has dtype " + dtype + ", not F32, F16 or BF16");
        }
        com.fasterxml.jackson.databind.JsonNode shape = t.get("shape");
        if (shape == null || !shape.isArray()) {
            throw refusal(file, name + " has no shape list");
        }
        long[] dims = new long[shape.size()];
        long elements = 1;
        try {
            for (int i = 0; i < dims.length; i++) {
                com.fasterxml.jackson.databind.JsonNode d = shape.get(i);
                if (!d.isIntegralNumber() || d.asLong() < 0) {
                    throw refusal(file, name + " has a shape value that is not a non-negative integer");
                }
                dims[i] = d.asLong();
                elements = Math.multiplyExact(elements, dims[i]);
            }
        } catch (ArithmeticException e) {
            throw refusal(file, name + " has a shape too large to count");
        }
        com.fasterxml.jackson.databind.JsonNode off = t.get("data_offsets");
        if (off == null || !off.isArray() || off.size() != 2
                || !off.get(0).isIntegralNumber() || !off.get(1).isIntegralNumber()) {
            throw refusal(file, name + " has no data_offsets pair");
        }
        long begin = off.get(0).asLong();
        long end = off.get(1).asLong();
        if (begin < 0 || begin > end || end > dataSize) {
            throw refusal(file, name + " has offsets outside the data area");
        }
        if (end - begin != elements * size) {
            throw refusal(file, name + " has a shape that disagrees with its byte count");
        }
        return new Tensor(name, dtype, dims, begin, end);
    }

    static WeightsRefused refusal(String file, String reason) {
        return new WeightsRefused("2", file + ": check 2 refused it: " + reason);
    }

    /** One tensor: its name, dtype, shape and its data range, relative to the data area. */
    record Tensor(String name, String dtype, long[] shape, long begin, long end) {
    }

    /** The tensors of a file, and the absolute offset where its data area starts. */
    record Table(List<Tensor> tensors, long dataStart) {
    }
}
