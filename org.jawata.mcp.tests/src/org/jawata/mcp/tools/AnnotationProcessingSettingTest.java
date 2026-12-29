package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.jdt.core.JavaCore;
import org.jawata.mcp.tools.shared.HeadlessJdtConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * S10c-5 instruction 1: {@link HeadlessJdtConfig#processAnnotationsOption()} answers the JDT option value for the
 * {@code jawata.annotation.processing} setting, and the configuration puts that value into the workspace JDT options.
 */
class AnnotationProcessingSettingTest {

    private static final String SETTING = "jawata.annotation.processing";
    private static final String OPTION = "org.eclipse.jdt.core.compiler.processAnnotations";

    @org.junit.jupiter.api.extension.RegisterExtension
    org.jawata.mcp.fixtures.AnnotationProcessingStateGuard guard = new org.jawata.mcp.fixtures.AnnotationProcessingStateGuard();

    private String before;

    @BeforeEach
    void rememberSetting() {
        before = System.getProperty(SETTING);
    }

    @AfterEach
    void restoreSetting() {
        if (before == null) {
            System.clearProperty(SETTING);
        } else {
            System.setProperty(SETTING, before);
        }
        HeadlessJdtConfig.reapplyAnnotationProcessing();
    }

    /** With the setting true the processor option is enabled. */
    @Test
    @DisplayName("the setting true answers the JDT option enabled")
    void settingTrueAnswersEnabled() {
        System.setProperty(SETTING, "true");

        assertEquals("enabled", HeadlessJdtConfig.processAnnotationsOption());
    }

    /** With the setting false, or unset, the processor option is disabled. */
    @Test
    @DisplayName("the setting false or unset answers the JDT option disabled")
    void settingFalseOrUnsetAnswersDisabled() {
        System.setProperty(SETTING, "false");
        assertEquals("disabled", HeadlessJdtConfig.processAnnotationsOption());

        System.clearProperty(SETTING);
        assertEquals("disabled", HeadlessJdtConfig.processAnnotationsOption());
    }

    /**
     * After the configuration has run with the setting true, the workspace JDT option reads enabled. This covers the engine's
     * re-apply path (what the editor path does when the setting changes), since the first initialisation of a JVM is a latch
     * other tests reach first.
     */
    @Test
    @DisplayName("after configuration with the setting true the workspace option reads enabled")
    void configurationPutsEnabledIntoWorkspaceOptions() {
        System.setProperty(SETTING, "true");

        HeadlessJdtConfig.ensureInitialized();
        HeadlessJdtConfig.reapplyAnnotationProcessing();

        assertEquals("enabled", JavaCore.getOption(OPTION));
    }
}
