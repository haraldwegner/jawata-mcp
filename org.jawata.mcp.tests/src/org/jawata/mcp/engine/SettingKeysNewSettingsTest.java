package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * S10c-5 instruction 1: the two engine settings published to the other team are registered once each, with the defaults the evidence
 * file states ({@code jawata.formatter.profile} defaults to none, {@code jawata.annotation.processing} to false). The tests look the
 * keys up by name, so they compile before the keys are registered.
 */
class SettingKeysNewSettingsTest {

    /** The one registered key with this name; fails naming the count when the key is missing or listed twice. */
    private static SettingKey only(String name) {
        List<SettingKey> named = SettingKeys.all().stream().filter(key -> key.name().equals(name)).toList();
        assertEquals(1, named.size(), "the number of registered keys named " + name);
        return named.get(0);
    }

    /** Both published names appear in the registry exactly once. */
    @Test
    @DisplayName("both published setting names are registered exactly once")
    void bothPublishedNamesAreRegisteredOnce() {
        only("jawata.formatter.profile");
        only("jawata.annotation.processing");
    }

    /** The annotation-processing setting defaults to false, as the evidence file states. */
    @Test
    @DisplayName("the annotation-processing setting defaults to false")
    void annotationProcessingDefaultsToFalse() {
        assertEquals("false", only("jawata.annotation.processing").fallback());
    }

    /** The formatter-profile setting defaults to none, which means the built-in formatting. */
    @Test
    @DisplayName("the formatter-profile setting defaults to none, the built-in formatting")
    void formatterProfileDefaultsToNone() {
        assertEquals("none", only("jawata.formatter.profile").fallback());
    }
}
