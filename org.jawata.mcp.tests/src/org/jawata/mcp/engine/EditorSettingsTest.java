package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28l, S10c fix round 2, instruction 1: the editor's configuration values. {@link EditorSettings} holds what an editor sends for
 * the two keys it may set, answers them before the JVM property of the same name, and removes a value when the editor clears it.
 */
class EditorSettingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROFILE = "jawata.formatter.profile";
    private static final String PROCESSING = "jawata.annotation.processing";

    @org.junit.jupiter.api.extension.RegisterExtension
    org.jawata.mcp.fixtures.AnnotationProcessingStateGuard guard = new org.jawata.mcp.fixtures.AnnotationProcessingStateGuard();

    private String profileBefore;
    private String processingBefore;

    @BeforeEach
    void rememberProperties() {
        profileBefore = System.getProperty(PROFILE);
        processingBefore = System.getProperty(PROCESSING);
        EditorSettings.clear();
    }

    @AfterEach
    void restoreProperties() {
        restore(PROFILE, profileBefore);
        restore(PROCESSING, processingBefore);
    }

    private static void restore(String key, String before) {
        if (before == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, before);
        }
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** A value set is answered, and a blank value removes it. */
    @Test
    @DisplayName("set then get answers the value, and a blank value removes it")
    void setThenGetAnswersTheValueAndBlankRemoves() {
        EditorSettings.set(PROFILE, "/p/x.xml");
        assertEquals(Optional.of("/p/x.xml"), EditorSettings.get(PROFILE));

        EditorSettings.set(PROFILE, "  ");
        assertEquals(Optional.empty(), EditorSettings.get(PROFILE));
    }

    /** The nested shape stores the profile path and the annotation flag as text. */
    @Test
    @DisplayName("the nested shape stores the profile path and the annotation flag as text")
    void nestedShapeIsStored() throws Exception {
        EditorSettings.apply(json("{\"jawata\":{\"formatter\":{\"profile\":\"/p/x.xml\"},\"annotation\":{\"processing\":true}}}"));

        assertEquals(Optional.of("/p/x.xml"), EditorSettings.get(PROFILE));
        assertEquals(Optional.of("true"), EditorSettings.get(PROCESSING));
    }

    /** The flat shape stores the same two keys, a false flag as the text false. */
    @Test
    @DisplayName("the flat shape stores the profile path and a false annotation flag as text")
    void flatShapeIsStored() throws Exception {
        EditorSettings.apply(json("{\"jawata.formatter.profile\":\"/p/y.xml\",\"jawata.annotation.processing\":false}"));

        assertEquals(Optional.of("/p/y.xml"), EditorSettings.get(PROFILE));
        assertEquals(Optional.of("false"), EditorSettings.get(PROCESSING));
    }

    /** Keys the editor no longer sends are removed. */
    @Test
    @DisplayName("keys absent from a later notification are removed")
    void absentKeysAreRemoved() throws Exception {
        EditorSettings.apply(json("{\"jawata.formatter.profile\":\"/p/y.xml\",\"jawata.annotation.processing\":true}"));

        EditorSettings.apply(json("{}"));

        assertEquals(Optional.empty(), EditorSettings.get(PROFILE));
        assertEquals(Optional.empty(), EditorSettings.get(PROCESSING));
    }

    /** The setting readers see the editor's value without a restart. */
    @Test
    @DisplayName("the setting readers answer the editor's values without a restart")
    void settingReadersSeeTheEditorValues() throws Exception {
        EditorSettings.apply(json("{\"jawata\":{\"formatter\":{\"profile\":\"/p/x.xml\"},\"annotation\":{\"processing\":true}}}"));

        assertEquals(Optional.of("/p/x.xml"), SettingKeys.FORMATTER_PROFILE.value());
        assertEquals(Optional.of("true"), SettingKeys.ANNOTATION_PROCESSING.value());
    }

    /** The editor's value beats a JVM property of the same name, and once removed the property is read again. */
    @Test
    @DisplayName("the stored value beats a JVM property of the same name, and once removed the property is read again")
    void storedValueBeatsPropertyUntilRemoved() throws Exception {
        System.setProperty(PROFILE, "/from/property.xml");

        EditorSettings.apply(json("{\"jawata.formatter.profile\":\"/p/y.xml\"}"));
        assertEquals(Optional.of("/p/y.xml"), SettingKeys.FORMATTER_PROFILE.value());

        EditorSettings.apply(json("{}"));
        assertEquals(Optional.of("/from/property.xml"), SettingKeys.FORMATTER_PROFILE.value());
    }

    /** A null, missing or non-object node changes nothing and throws nothing. */
    @Test
    @DisplayName("a null, missing or text node changes nothing and throws nothing")
    void unusableNodesChangeNothing() throws Exception {
        EditorSettings.set(PROFILE, "/p/keep.xml");

        assertDoesNotThrow(() -> EditorSettings.apply(null));
        assertDoesNotThrow(() -> EditorSettings.apply(JSON.getNodeFactory().missingNode()));
        assertDoesNotThrow(() -> EditorSettings.apply(JSON.getNodeFactory().textNode("text")));

        assertEquals(Optional.of("/p/keep.xml"), EditorSettings.get(PROFILE));
    }
}
