package org.jawata.mcp.engine;

/**
 * Compares a row's file path text with a tail written with forward slashes, so one assertion holds on Windows and on Linux.
 */
final class RowPaths {

    private RowPaths() {
    }

    /** Reads both separators: backslashes become forward slashes before the tail is compared. */
    static boolean endsWithPath(Object filePath, String tail) {
        if (filePath == null) {
            return false;
        }
        String text = String.valueOf(filePath).replace('\\', '/');
        return text.equals(tail) || text.endsWith("/" + tail);
    }
}
