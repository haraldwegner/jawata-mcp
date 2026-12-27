package org.jawata.mcp.embed;

import java.io.IOException;

/** A refusal of fetched weights: the check that failed and a message naming the file and the reason. */
class WeightsRefused extends IOException {
    private static final long serialVersionUID = 1L;

    /** The check that refused: {@code pin}, {@code 1}, {@code 2}, {@code 3} or {@code 4}. */
    final String check;

    WeightsRefused(String check, String message) {
        super(message);
        this.check = check;
    }
}
