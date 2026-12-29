package org.jawata.mcp.fixtures;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Hashtable;
import java.util.Optional;

import org.eclipse.jdt.core.JavaCore;
import org.jawata.mcp.engine.EditorSettings;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The guard hands the annotation-processing state back after each test. The first test changes every piece of it and
 * the second, which runs after it in the same class, checks that it was handed back; another editor key a test sets is
 * not the guard's to touch, so it survives.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AnnotationProcessingStateGuardTest {

    private static final String PROCESSING = "jawata.annotation.processing";
    private static final String PROFILE = "jawata.formatter.profile";
    private static final String OPTION = "org.eclipse.jdt.core.compiler.processAnnotations";
    private static final String OTHER = "jawata.guard.test.other";

    @RegisterExtension
    static AnnotationProcessingStateGuard guard = new AnnotationProcessingStateGuard();

    private static Optional<String> processingBefore;
    private static Optional<String> profileBefore;
    private static String propertyBefore;
    private static Hashtable<String, String> optionsBefore;

    @BeforeAll
    static void rememberTheStateBeforeTheFirstTest() {
        processingBefore = EditorSettings.get(PROCESSING);
        profileBefore = EditorSettings.get(PROFILE);
        propertyBefore = System.getProperty(PROCESSING);
        optionsBefore = new Hashtable<>(JavaCore.getOptions());
    }

    @Test
    @Order(1)
    void changesEverythingTheGuardCovers() {
        EditorSettings.set(PROCESSING, "true");
        EditorSettings.set(PROFILE, "/guard/changed.xml");
        System.setProperty(PROCESSING, "false");
        Hashtable<String, String> changed = new Hashtable<>(JavaCore.getOptions());
        changed.put(OPTION, "enabled".equals(changed.get(OPTION)) ? "disabled" : "enabled");
        JavaCore.setOptions(changed);
        EditorSettings.set(OTHER, "kept");
    }

    @Test
    @Order(2)
    void theStateIsHandedBackAndAnotherKeyIsKept() {
        assertEquals(processingBefore, EditorSettings.get(PROCESSING), "the editor value of the processing key");
        assertEquals(profileBefore, EditorSettings.get(PROFILE), "the editor value of the profile key");
        assertEquals(propertyBefore, System.getProperty(PROCESSING), "the system property of the processing key");
        assertEquals(optionsBefore, JavaCore.getOptions(), "the JDT option table");
        assertEquals(Optional.of("kept"), EditorSettings.get(OTHER), "a value of another key must survive the guard");
        EditorSettings.set(OTHER, null);
    }
}
