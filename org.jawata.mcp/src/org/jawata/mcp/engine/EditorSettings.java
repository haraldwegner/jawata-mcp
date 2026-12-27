package org.jawata.mcp.engine;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The settings an editor sends the engine with {@code workspace/didChangeConfiguration} (Sprint 28l, S10c fix round 2). An editor's value
 * for a key is held here and answered before the JVM system property or environment variable of the same name, so a setting the person
 * changes in the editor applies without a restart. Removing a value (a blank or null value, or a key the editor no longer sends) hands the
 * key back to the property or variable.
 *
 * <p>Only the keys {@code jawata.formatter.profile} and {@code jawata.annotation.processing} are taken from an editor's configuration.
 * The store is process-wide, as the engine's settings are.</p>
 */
public final class EditorSettings {

    private static final Map<String, String> VALUES = new ConcurrentHashMap<>();

    /** Where each of the two keys sits in a configuration object, for the nested shape. */
    private static final Map<String, String[]> NESTED = Map.of(
        "jawata.formatter.profile", new String[] {"jawata", "formatter", "profile"},
        "jawata.annotation.processing", new String[] {"jawata", "annotation", "processing"});

    private EditorSettings() {
    }

    /**
     * Stores the editor's value for a key. A null or blank value removes the stored value.
     *
     * @param key the setting's name
     * @param value the value the editor holds, or null or blank to remove it
     */
    public static void set(String key, String value) {
        if (value == null || value.isBlank()) {
            VALUES.remove(key);
        } else {
            VALUES.put(key, value);
        }
    }

    /**
     * The value the editor holds for a key.
     *
     * @param key the setting's name
     * @return the stored value, or empty when the editor holds none
     */
    public static Optional<String> get(String key) {
        return Optional.ofNullable(VALUES.get(key));
    }

    /** Removes every value the editor holds. */
    public static void clear() {
        VALUES.clear();
    }

    /**
     * Takes the two keys this class handles from the {@code settings} object of a configuration notification: nested
     * ({@code jawata.formatter.profile} as {@code jawata}, {@code formatter}, {@code profile}) or flat (a member named with the full key).
     * A key present with a value is stored as text; a key absent or null is removed. A null, missing or non-object node changes nothing.
     *
     * @param settings the {@code settings} node of the notification, or null
     */
    public static void apply(JsonNode settings) {
        if (settings == null || !settings.isObject()) {
            return;
        }
        for (String key : NESTED.keySet()) {
            set(key, text(flatOrNested(settings, key)));
        }
    }

    /** The node the editor sent for the key: the flat member first, else the nested one; null when neither is there. */
    private static JsonNode flatOrNested(JsonNode settings, String key) {
        JsonNode flat = settings.get(key);
        if (flat != null) {
            return flat;
        }
        JsonNode node = settings;
        for (String segment : NESTED.get(key)) {
            node = node.get(segment);
            if (node == null) {
                return null;
            }
        }
        return node;
    }

    /** The value as the text the engine reads: a boolean as true or false, a null or absent node as null. */
    private static String text(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isBoolean() ? Boolean.toString(node.booleanValue()) : node.asText();
    }
}
