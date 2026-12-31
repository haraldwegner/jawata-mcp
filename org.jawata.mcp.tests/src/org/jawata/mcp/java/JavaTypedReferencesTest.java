package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.lang.NavigationRefused;
import org.jawata.spi.lang.ReferenceScope;
import org.jawata.spi.lang.SymbolAddress;
import org.jawata.spi.lang.SymbolNavigation;
import org.jawata.spi.lang.SymbolRef;
import org.jawata.spi.lang.SymbolRefs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The typed references answer of Java's navigation, each check against the old answer of the same door: the map call the door
 * answers with its own response.
 */
class JavaTypedReferencesTest {

    private static final ReferenceScope NO_SCOPE = new ReferenceScope(null, null, null);

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JavaSymbolNavigation navigation(JdtServiceImpl service) {
        return new JavaSymbolNavigation(() -> service);
    }

    /** The old answer of one reference kind: the door's own response to the same keys the typed call builds. */
    private static org.jawata.mcp.models.ToolResponse oldAnswer(JdtServiceImpl service, SymbolNavigation.ReferenceKind kind,
            Map<String, Object> arguments) {
        com.fasterxml.jackson.databind.node.ObjectNode node = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(arguments);
        node.put("kind", kind.name().toLowerCase(java.util.Locale.ROOT));
        return new JavaReferencesDoor(() -> service).execute(node);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(org.jawata.mcp.models.ToolResponse answer, String key) {
        return (List<Map<String, Object>>) ((Map<String, Object>) answer.getData()).get(key);
    }

    @Test
    void referencesOfACalculatorMatchTheOldAnswer() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);
        Map<String, Object> arguments = Map.of("symbol", "com.example.Calculator");
        org.jawata.mcp.models.ToolResponse old = oldAnswer(service, SymbolNavigation.ReferenceKind.REFERENCES, arguments);

        SymbolRefs typed = navigation.references(SymbolNavigation.ReferenceKind.REFERENCES,
            new SymbolAddress.Named("com.example.Calculator"), NO_SCOPE);

        List<Map<String, Object>> oldRows = rows(old, "references");
        assertEquals(oldRows.size(), typed.rows().size());
        for (int i = 0; i < oldRows.size(); i++) {
            SymbolRef row = typed.rows().get(i);
            Map<String, Object> oldRow = oldRows.get(i);
            assertEquals(oldRow.get("filePath"), row.filePath());
            assertEquals(oldRow.get("line"), row.line());
            assertEquals(oldRow.get("column"), row.column());
            assertEquals(oldRow.get("referenceKind"), row.referenceKind());
        }
        Integer oldTotal = old.getMeta().getTotalCount();
        assertEquals(oldTotal == null ? oldRows.size() : oldTotal, typed.total());
        assertEquals(((Map<String, Object>) old.getData()).get("symbol"), typed.subject().symbol());
        assertEquals(((Map<String, Object>) old.getData()).get("symbolKind"), typed.subject().symbolKind());
    }

    @Test
    void implementationsOfACalculatorMatchTheOldAnswer() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);
        org.jawata.mcp.models.ToolResponse old = oldAnswer(service, SymbolNavigation.ReferenceKind.IMPLEMENTATIONS,
            Map.of("symbol", "com.example.Calculator"));

        SymbolRefs typed = navigation.references(SymbolNavigation.ReferenceKind.IMPLEMENTATIONS,
            new SymbolAddress.Named("com.example.Calculator"), NO_SCOPE);

        List<Map<String, Object>> oldRows = rows(old, "implementations");
        assertEquals(oldRows.size(), typed.rows().size());
        for (int i = 0; i < oldRows.size(); i++) {
            SymbolRef row = typed.rows().get(i);
            Map<String, Object> oldRow = oldRows.get(i);
            assertEquals(oldRow.get("name"), row.name());
            assertEquals(oldRow.get("qualifiedName"), row.qualifiedName());
            assertEquals(oldRow.get("kind"), row.kind());
        }
        assertEquals(((Map<String, Object>) old.getData()).get("isInterface"), typed.subject().isInterface());
    }

    @Test
    void methodReferencesOfAddMatchTheOldAnswer() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);
        org.jawata.mcp.models.ToolResponse old = oldAnswer(service, SymbolNavigation.ReferenceKind.METHOD_REFERENCES,
            Map.of("symbol", "com.example.Calculator#add"));

        SymbolRefs typed = navigation.references(SymbolNavigation.ReferenceKind.METHOD_REFERENCES,
            new SymbolAddress.Named("com.example.Calculator#add"), NO_SCOPE);

        assertEquals(rows(old, "methodReferences").size(), typed.rows().size());
        assertEquals(((Map<String, Object>) old.getData()).get("methodName"), typed.subject().method());
        assertEquals(((Map<String, Object>) old.getData()).get("declaringType"), typed.subject().declaringType());
    }

    @Test
    void aMissingTypeIsRefusedWithTheOldAnswersError() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);
        org.jawata.mcp.models.ToolResponse old = oldAnswer(service, SymbolNavigation.ReferenceKind.REFERENCES,
            Map.of("symbol", "com.example.MissingType"));

        NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
            navigation.references(SymbolNavigation.ReferenceKind.REFERENCES,
                new SymbolAddress.Named("com.example.MissingType"), NO_SCOPE));

        assertEquals(old.getError().getCode(), refused.code());
        assertEquals(old.getError().getMessage(), refused.getMessage());
        assertEquals(old.getError().getHint(), refused.hint());
    }

    @Test
    void aFileNoProjectHoldsIsRefusedWithTheOldAnswersCode() throws Exception {
        JdtServiceImpl service = helper.loadProject("simple-maven");
        JavaSymbolNavigation navigation = navigation(service);
        String nothing = java.nio.file.Path.of(System.getProperty("java.io.tmpdir"), "no-project-here", "Nothing.java").toString();
        Map<String, Object> arguments = Map.of("filePath", nothing, "line", 1, "column", 1);
        org.jawata.mcp.models.ToolResponse old = oldAnswer(service, SymbolNavigation.ReferenceKind.REFERENCES, arguments);

        NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
            navigation.references(SymbolNavigation.ReferenceKind.REFERENCES,
                new SymbolAddress.At(nothing, 1, 1), NO_SCOPE));

        assertEquals(old.getError().getCode(), refused.code());
    }

    @Test
    void withNoLoadedModelTheRefusalIsProjectNotLoaded() {
        JavaSymbolNavigation navigation = new JavaSymbolNavigation(() -> null);

        NavigationRefused refused = assertThrows(NavigationRefused.class, () ->
            navigation.references(SymbolNavigation.ReferenceKind.REFERENCES,
                new SymbolAddress.Named("a.B#c"), NO_SCOPE));

        assertEquals("PROJECT_NOT_LOADED", refused.code());
    }

    private Path written(JdtServiceImpl service, String path, String body) throws Exception {
        Path file = service.getProjectRoot().resolve("src/main/java/" + path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, body);
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        return file;
    }

    @Test
    void implementationsOfAnInterfaceWithAnImplementorMatchTheOldAnswer() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        written(service, "com/example/implement/Drawable.java",
            "package com.example.implement;\n\npublic interface Drawable {\n    void draw();\n}\n");
        written(service, "com/example/implement/Circle.java",
            "package com.example.implement;\n\npublic class Circle implements Drawable {\n    public void draw() {\n    }\n}\n");
        JavaSymbolNavigation navigation = navigation(service);
        org.jawata.mcp.models.ToolResponse old = oldAnswer(service, SymbolNavigation.ReferenceKind.IMPLEMENTATIONS,
            Map.of("symbol", "com.example.implement.Drawable"));

        SymbolRefs typed = navigation.references(SymbolNavigation.ReferenceKind.IMPLEMENTATIONS,
            new SymbolAddress.Named("com.example.implement.Drawable"), NO_SCOPE);

        List<Map<String, Object>> oldRows = rows(old, "implementations");
        assertFalse(oldRows.isEmpty(), "the fixture's interface must have at least one implementor");
        assertEquals(oldRows.size(), typed.rows().size());
        for (int i = 0; i < oldRows.size(); i++) {
            SymbolRef row = typed.rows().get(i);
            Map<String, Object> oldRow = oldRows.get(i);
            assertEquals(oldRow.get("name"), row.name());
            assertEquals(oldRow.get("qualifiedName"), row.qualifiedName());
            assertEquals(oldRow.get("kind"), row.kind());
            assertEquals(oldRow.get("filePath"), row.filePath());
            assertEquals(oldRow.get("line"), row.line());
            assertEquals(oldRow.get("column"), row.column());
        }
        assertTrue(typed.subject().isInterface());
    }

    @Test
    void theDoorMovedToTheJavaPackage() throws ClassNotFoundException {
        Class.forName("org.jawata.mcp.java.JavaReferencesDoor");
        assertThrows(ClassNotFoundException.class, () -> Class.forName("org.jawata.mcp.tools.JavaReferencesDoor"));
    }
}
