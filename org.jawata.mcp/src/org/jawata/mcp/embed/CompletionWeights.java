package org.jawata.mcp.embed;

/**
 * The public face of the checked completion-model weights: a folder holding
 * {@code model.safetensors} (and {@code tokenizer.json}) whose model file has
 * passed check 4 against its pin. A decoder in another package reads tensors
 * as floats through it and never sees the file format.
 */
public final class CompletionWeights {

    /** The name of the model file inside the weights folder, and of its pin. */
    private static final String MODEL = "model.safetensors";

    private final java.nio.file.Path folder;
    private final java.nio.file.Path modelFile;
    private final long dataStart;
    private final java.util.Map<String, SafeTensorsHeader.Tensor> tensors = new java.util.HashMap<>();

    private CompletionWeights(java.nio.file.Path folder, java.nio.file.Path modelFile, SafeTensorsHeader.Table table) {
        this.folder = folder;
        this.modelFile = modelFile;
        this.dataStart = table.dataStart();
        for (SafeTensorsHeader.Tensor t : table.tensors()) {
            tensors.put(t.name(), t);
        }
    }

    /**
     * Opens {@code folder}: parses {@code pinsText} with {@link WeightsPin#parseAll}, takes the pin of
     * {@code model.safetensors} and runs check 4 on {@code folder/model.safetensors}.
     *
     * @param folder the folder that holds the model file
     * @param pinsText the text of the pins file
     * @return the weights of the model file in the folder
     * @throws WeightsRefused when check 4 refuses the file
     * @throws IllegalArgumentException when the pins text holds no pin of the model file
     * @throws java.io.IOException when the model file cannot be read
     */
    public static CompletionWeights open(java.nio.file.Path folder, String pinsText) throws java.io.IOException {
        WeightsPin pin = WeightsPin.parseAll(pinsText).stream()
                .filter(p -> p.fileName().equals(MODEL))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("the pins hold no pin of " + MODEL));
        java.nio.file.Path file = folder.resolve(MODEL);
        return new CompletionWeights(folder, file, WeightsFile.open(file, pin));
    }

    /**
     * The values of the named tensor, read from the model file by its header entry: F32 as stored,
     * F16 and BF16 converted to float.
     *
     * @param name the name of the tensor
     * @return the values of the tensor as floats
     * @throws IllegalArgumentException when the file holds no tensor of that name
     */
    public float[] tensor(String name) {
        SafeTensorsHeader.Tensor t = entry(name);
        byte[] raw = new byte[(int) (t.end() - t.begin())];
        try (java.nio.channels.FileChannel in = java.nio.channels.FileChannel.open(modelFile, java.nio.file.StandardOpenOption.READ)) {
            java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(raw);
            long position = dataStart + t.begin();
            while (buffer.hasRemaining()) {
                int r = in.read(buffer, position + buffer.position());
                if (r < 0) {
                    throw new java.io.UncheckedIOException(new java.io.EOFException(MODEL + " ends inside tensor " + name));
                }
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        java.nio.ByteBuffer bytes = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int width = t.dtype().equals("F32") ? 4 : 2;
        float[] values = new float[raw.length / width];
        for (int i = 0; i < values.length; i++) {
            values[i] = switch (t.dtype()) {
                case "F32" -> bytes.getFloat(i * 4);
                case "F16" -> halfToFloat(bytes.getShort(i * 2));
                default -> Float.intBitsToFloat((bytes.getShort(i * 2) & 0xFFFF) << 16);
            };
        }
        return values;
    }

    /**
     * The shape of the named tensor as the header states it.
     *
     * @param name the name of the tensor
     * @return the dimensions of the tensor, as the header states them
     * @throws IllegalArgumentException when the file holds no tensor of that name
     */
    public int[] shape(String name) {
        long[] dims = entry(name).shape();
        int[] shape = new int[dims.length];
        for (int i = 0; i < dims.length; i++) {
            shape[i] = (int) dims[i];
        }
        return shape;
    }

    /**
     * True when the model file's header holds a tensor of that name.
     *
     * @param name the name of the tensor
     * @return true when the header holds a tensor of that name
     */
    public boolean has(String name) {
        return tensors.containsKey(name);
    }

    /**
     * The path of {@code tokenizer.json} in the weights folder.
     *
     * @return the path of the tokenizer file in the folder
     * @throws IllegalStateException when the folder holds no such file
     */
    public java.nio.file.Path tokenizerJson() {
        java.nio.file.Path file = folder.resolve("tokenizer.json");
        if (!java.nio.file.Files.isRegularFile(file)) {
            throw new IllegalStateException("tokenizer.json is not in " + folder);
        }
        return file;
    }

    /**
     * The text of the class-path resource {@code /complete/weights.pins}, the pins this build was made with.
     *
     * @return the text of the bundled pins resource
     * @throws IllegalStateException when the resource is not on the class path
     */
    public static String bundledPins() {
        try (java.io.InputStream in = CompletionWeights.class.getResourceAsStream("/complete/weights.pins")) {
            if (in == null) {
                throw new IllegalStateException("the resource /complete/weights.pins is not on the class path");
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The entry of the named tensor, or an IllegalArgumentException naming it. */
    private SafeTensorsHeader.Tensor entry(String name) {
        SafeTensorsHeader.Tensor t = tensors.get(name);
        if (t == null) {
            throw new IllegalArgumentException("no tensor named '" + name + "' in " + MODEL);
        }
        return t;
    }

    /** Converts the 16 bits of an IEEE half-precision number to float (zero, subnormal, normal, infinity and NaN). */
    private static float halfToFloat(short half) {
        int bits = half & 0xFFFF;
        int sign = (bits >>> 15) << 31;
        int exponent = (bits >>> 10) & 0x1F;
        int mantissa = bits & 0x3FF;
        if (exponent == 0) {
            float magnitude = mantissa * (float) Math.scalb(1.0, -24);
            return sign == 0 ? magnitude : -magnitude;
        }
        if (exponent == 31) {
            return Float.intBitsToFloat(sign | 0x7F800000 | (mantissa << 13));
        }
        return Float.intBitsToFloat(sign | ((exponent + 112) << 23) | (mantissa << 13));
    }
}
