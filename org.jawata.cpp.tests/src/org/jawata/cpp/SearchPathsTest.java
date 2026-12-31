package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The search path texts the C++ tests build: the joined folders carry the separator the caller gives. */
class SearchPathsTest {

    @Test
    void aSemicolonSeparatorJoinsWindowsFoldersWithSemicolons() {
        assertEquals(
                "C:\\Users\\RUNNER~1\\AppData\\Local\\Temp\\35a-tools\\ninja\\bin;C:\\Windows\\system32",
                SearchPaths.joinWith(";", List.of("C:\\Users\\RUNNER~1\\AppData\\Local\\Temp\\35a-tools\\ninja\\bin", "C:\\Windows\\system32")));
    }

    @Test
    void aColonSeparatorJoinsLinuxFoldersWithColons() {
        assertEquals("/tmp/35a-tools/ninja/bin:/usr/bin", SearchPaths.joinWith(":", List.of("/tmp/35a-tools/ninja/bin", "/usr/bin")));
    }

    @Test
    void theFolderPutInFrontOfThePathIsJoinedWithThePathSeparatorOfTheHost() {
        String text = SearchPaths.withPath("/some/stub");
        assertTrue(text.startsWith("/some/stub" + File.pathSeparator), text);
    }

    @Test
    void aTempFolderPathIsUnderTheHostsTempFolder() {
        String text = SearchPaths.tempFolder("35a-m7b");
        assertEquals(Path.of(System.getProperty("java.io.tmpdir"), "35a-m7b").toString(), text);
    }
}
