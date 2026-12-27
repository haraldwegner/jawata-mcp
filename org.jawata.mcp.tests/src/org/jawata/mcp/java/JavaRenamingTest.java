package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.RenameRefused;
import org.jawata.spi.lang.SymbolAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Java's rename preparation, on a copy of the simple-maven fixture: the seam, the JDT change, the refusals. */
class JavaRenamingTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;
    private JavaRenaming renaming;
    private Path calculator;
    private Path sampleTest;

    @BeforeEach
    void setUp() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        renaming = new JavaRenaming(() -> service);
        Path project = helper.getTempDirectory().resolve("simple-maven");
        calculator = project.resolve("src/main/java/com/example/Calculator.java");
        sampleTest = project.resolve("src/test/java/com/example/SampleTest.java");
    }

    @Test
    void aJavaProviderAnswersRenaming() {
        assertTrue(new JavaProvider(() -> null).renaming(null).isPresent(),
            "Java is bound, so it answers a renaming seam");
    }

    @Test
    void renamingAMethodAtItsDeclarationReportsItsSummaryAndTheDeclaringFile() {
        Renaming.Prepared prepared = renaming.rename(new SymbolAddress.At(calculator.toString(), 25, 15), "minus");

        assertEquals("rename Method 'subtract' -> 'minus'", prepared.summary());
        assertTrue(prepared.files().stream().anyMatch(f -> f.getFileName().toString().equals("Calculator.java")),
            "the files list must contain the file that declares the method: " + prepared.files());
    }

    @Test
    void performingThePreparedChangeRenamesTheDeclarationAndACallSite() throws Exception {
        Renaming.Prepared prepared = renaming.rename(new SymbolAddress.At(calculator.toString(), 25, 15), "minus");

        prepared.change().perform(new NullProgressMonitor());

        assertTrue(Files.readString(calculator).contains("public int minus("), "the declaration must be renamed on disk");
        assertTrue(Files.readString(sampleTest).contains("calculator.minus(5, 3)"), "the call site must be renamed on disk");
    }

    @Test
    void aCollidingNameIsRefusedWithAMessageNamingBothNames() {
        RenameRefused refused = assertThrows(RenameRefused.class,
            () -> renaming.rename(new SymbolAddress.At(calculator.toString(), 25, 15), "add"));

        assertTrue(refused.getMessage().contains("subtract"), refused.getMessage());
        assertTrue(refused.getMessage().contains("add"), refused.getMessage());
    }

    @Test
    void aNamedAddressIsRefused() {
        assertThrows(RenameRefused.class, () -> renaming.rename(new SymbolAddress.Named("subtract"), "minus"));
    }

    @Test
    void prepareReturnsTheExtrasAndTheFromAnchorOfAMethod() {
        JavaRenaming.Outcome outcome = renaming.prepare(service, calculator, 25, 15, "minus");

        assertNull(outcome.refusal());
        assertNotNull(outcome.fromAnchor());
        for (String key : new String[] {"oldName", "newName", "symbolKind", "filesAffected", "totalEdits"}) {
            assertTrue(outcome.extras().containsKey(key), "extras must hold " + key + ": " + outcome.extras().keySet());
        }
    }

    @Test
    void isValidJavaIdentifierRefusesAKeywordAndADigitStartAndAcceptsARenamedName() {
        assertFalse(JavaRenaming.isValidJavaIdentifier("class"));
        assertFalse(JavaRenaming.isValidJavaIdentifier("1x"));
        assertTrue(JavaRenaming.isValidJavaIdentifier("renamed"));
    }
}
