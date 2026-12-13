package org.jawata.mcp;

import java.nio.file.Path;

/**
 * The root of the checkout the tests run from, for a test outside this package that reads or writes a file of the repository. It
 * answers what {@link EveryCrossBundlePackageIsImportedTest#repoRoot()} answers, found from the test bundle's own location first, so a
 * test never names one machine's folder.
 */
public final class TestRepository {

    private TestRepository() {
    }

    /** The folder that holds {@code org.jawata.core/META-INF}; an AssertionError naming the folders tried when there is none. */
    public static Path root() {
        return EveryCrossBundlePackageIsImportedTest.repoRoot();
    }
}
