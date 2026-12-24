package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.lang.SymbolNavigation.SymbolHit;
import org.jawata.spi.lang.SymbolNavigation.SymbolQuery;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** The typed search answer of Java's navigation: a class and a method, each hit carrying its typed components. */
class JavaTypedSearchTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JavaSymbolNavigation navigation(JdtServiceImpl service) {
        return new JavaSymbolNavigation(() -> service);
    }

    @Test
    void searchForTheCalculatorClassGivesItsTypedComponents() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);

        List<SymbolHit> hits = navigation.search(new SymbolQuery("Calculator", "Class", 100, null));

        SymbolHit calculator = hits.stream()
            .filter(hit -> "Calculator".equals(hit.name()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no hit named Calculator among " + hits));
        assertEquals("Calculator", calculator.name());
        assertEquals("Class", calculator.kind());
        assertEquals("com.example.Calculator", calculator.qualifiedName());
        assertEquals("com.example", calculator.packageName());
        assertNotNull(calculator.filePath(), "a source hit names its file");
        assertNotNull(calculator.line(), "a source hit names its line");
    }

    @Test
    void searchForTheAddMethodGivesItsSignatureAndContainingType() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);

        List<SymbolHit> hits = navigation.search(new SymbolQuery("add", "Method", 100, null));

        assertFalse(hits.isEmpty(), "the add methods of the project are found");
        for (SymbolHit hit : hits) {
            assertTrue(hit.signature().startsWith("add("), "the signature starts with add( but was " + hit.signature());
        }
        SymbolHit calculatorAdd = hits.stream()
            .filter(hit -> "com.example.Calculator".equals(hit.containingTypeQualified()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no add hit of com.example.Calculator among " + hits));
        assertEquals("Calculator", calculatorAdd.containingType());
        assertEquals("com.example.Calculator", calculatorAdd.containingTypeQualified());
    }
}
