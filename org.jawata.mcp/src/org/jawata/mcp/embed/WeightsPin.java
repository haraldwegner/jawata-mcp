package org.jawata.mcp.embed;

/**
 * One pin of the fetched weights: the file name, the sha256 of the source
 * file, and the sha256 of our own file ({@code -} or empty before the first fetch).
 */
record WeightsPin(String fileName, String sourceSha256, String ownSha256) {

    static WeightsPin parse(String line) {
        String[] fields = line.strip().split("\\s+");
        if (fields.length != 3) {
            throw new IllegalArgumentException("a pin line has three fields: <file name> <sourceSha256> <ownSha256 or ->: " + line);
        }
        return new WeightsPin(fields[0], fields[1], fields[2].equals("-") ? "" : fields[2]);
    }

    static java.util.List<WeightsPin> parseAll(String text) {
        java.util.List<WeightsPin> pins = new java.util.ArrayList<>();
        for (String line : text.split("\n")) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            pins.add(parse(t));
        }
        return pins;
    }
}
