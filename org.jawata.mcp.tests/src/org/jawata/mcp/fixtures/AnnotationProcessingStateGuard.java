package org.jawata.mcp.fixtures;

import java.util.Hashtable;
import java.util.Optional;

import org.eclipse.jdt.core.JavaCore;
import org.jawata.mcp.engine.EditorSettings;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Hands back the annotation-processing state a test may change: the two editor keys, the two system properties of the
 * same names and the whole JDT option table. It records them before each test and puts exactly those back after it;
 * no other editor key is touched.
 */
public class AnnotationProcessingStateGuard implements BeforeEachCallback, AfterEachCallback {

    private static final String PROCESSING = "jawata.annotation.processing";
    private static final String PROFILE = "jawata.formatter.profile";

    private Optional<String> processingBefore;
    private Optional<String> profileBefore;
    private String processingPropertyBefore;
    private String profilePropertyBefore;
    private Hashtable<String, String> optionsBefore;

    @Override
    public void beforeEach(ExtensionContext context) {
        processingBefore = EditorSettings.get(PROCESSING);
        profileBefore = EditorSettings.get(PROFILE);
        processingPropertyBefore = System.getProperty(PROCESSING);
        profilePropertyBefore = System.getProperty(PROFILE);
        optionsBefore = new Hashtable<>(JavaCore.getOptions());
    }

    @Override
    public void afterEach(ExtensionContext context) {
        EditorSettings.set(PROCESSING, processingBefore.orElse(null));
        EditorSettings.set(PROFILE, profileBefore.orElse(null));
        restoreProperty(PROCESSING, processingPropertyBefore);
        restoreProperty(PROFILE, profilePropertyBefore);
        JavaCore.setOptions(optionsBefore);
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
