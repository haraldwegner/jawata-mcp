package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * S4 hollow fix: five members that only tests call are package-private, so the hollow-wiring gate, which tracks
 * public methods only, no longer lists them. The tests of this package reach them without a public modifier.
 */
class CppPublicSurfaceTest {

    private static Method[] named(Class<?> c, String name) {
        return Arrays.stream(c.getDeclaredMethods())
            .filter(m -> m.getName().equals(name))
            .toArray(Method[]::new);
    }

    private static void assertNotPublic(Class<?> c, String name) {
        Method[] ms = named(c, name);
        assertTrue(ms.length > 0, c.getSimpleName() + "#" + name + " must be declared");
        for (Method m : ms) {
            assertFalse(Modifier.isPublic(m.getModifiers()), c.getSimpleName() + "#" + name + " must not be public");
        }
    }

    @Test
    void majorOfClangdInstallIsNotPublic() {
        assertNotPublic(ClangdInstall.class, "major");
    }

    @Test
    void versionOfClangdInstallIsNotPublic() {
        assertNotPublic(ClangdInstall.class, "version");
    }

    @Test
    void pidOfClangdSessionIsNotPublic() {
        assertNotPublic(ClangdSession.class, "pid");
    }

    @Test
    void addNotificationListenerOfClangdSessionIsNotPublic() {
        assertNotPublic(ClangdSession.class, "addNotificationListener");
    }

    private static void assertPublic(Class<?> c, String name) {
        Method[] ms = named(c, name);
        assertTrue(ms.length > 0, c.getSimpleName() + "#" + name + " must be declared");
        for (Method m : ms) {
            assertTrue(Modifier.isPublic(m.getModifiers()), c.getSimpleName() + "#" + name + " must be public");
        }
    }

    @Test
    void deactivateOfCppProviderIsPublic() {
        assertPublic(CppProvider.class, "deactivate");
    }

    @Test
    void bindProviderOfCppLspFaceIsPublic() {
        assertPublic(CppLspFace.class, "bindProvider");
    }

    @Test
    void unbindProviderOfCppLspFaceIsPublic() {
        assertPublic(CppLspFace.class, "unbindProvider");
    }

    @Test
    void theDescriptorNamesANoArgumentDeactivateThatCppProviderDeclares() throws Exception {
        try (InputStream in = CppProvider.class.getResourceAsStream("/OSGI-INF/org.jawata.cpp.CppProvider.xml")) {
            assertNotNull(in, "the component descriptor must be on the class path");
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in);
            String name = doc.getDocumentElement().getAttribute("deactivate");
            assertFalse(name.isEmpty(), "the descriptor names a deactivate method");
            assertTrue(Arrays.stream(named(CppProvider.class, name)).anyMatch(m -> m.getParameterCount() == 0),
                "CppProvider declares " + name + " with no parameters");
        }
    }
}
