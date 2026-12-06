package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The CI run of v4.6.29 on macOS and Windows: a claim and a file named by two forms of one path did not match. On macOS git names the
 * repository by its resolved path ({@code /private/var} for {@code /var}), on Windows a written file carries a drive letter its claim did not.
 * Here a link stands for the second name, so the same fault shows on Linux.
 */
class AClaimAndAFileCompareInOneFormTest {

    /** A folder {@code real/a} with a file in it, and a link {@code link} to {@code real}; null where links cannot be made. */
    private static Path linkedTree(Path dir) throws Exception {
        Files.createDirectories(dir.resolve("real/a"));
        Files.writeString(dir.resolve("real/a/Mine.java"), "class Mine {}\n");
        try {
            Files.createSymbolicLink(dir.resolve("link"), dir.resolve("real"));
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException notHere) {
            return null;
        }
        return dir;
    }

    @Test
    @DisplayName("v4.6.29 CI: a file written under the resolved path of a folder claimed under a link is inside the claim, and another hire's "
        + "commit leaves it to its holder")
    void aClaimUnderALinkHoldsTheResolvedFile(@TempDir Path dir) throws Exception {
        Path tree = linkedTree(dir);
        // the budgeted wording (build/expected-aborts.windows); on Windows AHireWritesOnlyInsideItsClaimsTest poses the drive-letter case
        Assumptions.assumeTrue(tree != null, "links need a privilege on Windows");
        Path resolvedFile = tree.resolve("real/a/Mine.java").toRealPath();
        String claim = tree.resolve("link/a").toAbsolutePath().toString().replace('\\', '/');

        try (HireRegistry.Registration holder = HireRegistry.shared().begin("developer", "one form holder", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("plan-one-form-holder");
            assertTrue(holder.claim(List.of(claim)).isEmpty(), "CONTROL: the claim was refused");

            Optional<String> refused = HireRegistry.shared().writeRefusal("plan-one-form-holder", List.of(resolvedFile));
            Optional<String> claimant = HireRegistry.shared().claimantOutside(resolvedFile, "plan-one-form-other");

            assertAll(
                () -> assertEquals(Optional.empty(), refused, "THE CLAIM: a write inside the claim was refused because it was named by its resolved path"),
                () -> assertTrue(claimant.isPresent() && claimant.get().contains("plan-one-form-holder"),
                    "THE CLAIM: another plan's commit did not see that the file is held: " + claimant));
        }
    }

    @Test
    @DisplayName("v4.6.29 CI: a file outside the claim is still refused when the claim is named under a link")
    void aFileOutsideIsStillRefused(@TempDir Path dir) throws Exception {
        Path tree = linkedTree(dir);
        Assumptions.assumeTrue(tree != null, "links need a privilege on Windows");
        Files.createDirectories(tree.resolve("real/b"));
        Path outside = Files.writeString(tree.resolve("real/b/Theirs.java"), "class Theirs {}\n").toRealPath();

        try (HireRegistry.Registration holder = HireRegistry.shared().begin("developer", "one form outside", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("plan-one-form-outside");
            assertTrue(holder.claim(List.of(tree.resolve("link/a").toString())).isEmpty(), "CONTROL: the claim was refused");

            assertTrue(HireRegistry.shared().writeRefusal("plan-one-form-outside", List.of(outside)).isPresent(),
                "a write outside the claim was let through");
        }
    }
}
