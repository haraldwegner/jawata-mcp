package org.jawata.mcp.embed;

import java.nio.file.Path;

/** The load-time check of the file our fetcher wrote (check 4). */
final class WeightsFile {

    private WeightsFile() {
    }

    static SafeTensorsHeader.Table open(Path file, WeightsPin pin) throws WeightsRefused {
        String name = file.getFileName().toString();
        if (pin.ownSha256().isEmpty()) {
            throw new WeightsRefused("4", name + ": check 4 refused it: the pin holds no own sha256 to check against");
        }
        byte[] bytes;
        try {
            bytes = java.nio.file.Files.readAllBytes(file);
        } catch (java.io.IOException e) {
            throw new WeightsRefused("4", name + ": check 4 refused it: the file cannot be read: " + e.getMessage());
        }
        String sha = java.util.HexFormat.of().formatHex(WeightsFetcher.digest(bytes));
        if (!sha.equals(pin.ownSha256())) {
            throw new WeightsRefused("4", name + ": check 4 refused it: its sha256 " + sha
                    + " is not the pinned " + pin.ownSha256());
        }
        try {
            return SafeTensorsHeader.read(file);
        } catch (java.io.IOException e) {
            throw new WeightsRefused("4", name + ": check 4 refused it: " + e.getMessage());
        }
    }
}
