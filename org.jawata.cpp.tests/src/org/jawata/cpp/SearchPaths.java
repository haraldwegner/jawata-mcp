package org.jawata.cpp;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

/**
 * Builds the search path texts and temp-folder paths the C++ tests hand to a process, so that the separator and the temp folder
 * are the host's, not a literal of Linux.
 */
final class SearchPaths {

    private SearchPaths() {
    }

    /** The folders joined with the given separator, in the order given. */
    static String joinWith(String separator, List<String> folders) {
        return String.join(separator, folders);
    }

    /** The folder put in front of the PATH of this JVM, joined with the host's path separator. */
    static String withPath(String folder) {
        return joinWith(File.pathSeparator, List.of(folder, System.getenv("PATH")));
    }

    /** A path under the host's temp folder, given by its parts (java.io.tmpdir). */
    static String tempFolder(String... parts) {
        return Path.of(System.getProperty("java.io.tmpdir"), parts).toString();
    }
}
