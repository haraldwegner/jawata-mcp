package org.jawata.mcp.access;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The public door to the absolute places a tool call names. The reader of the keys stays {@link ToolPaths}, the one place that knows
 * which arguments are paths; this class holds no key list of its own and answers only what that reader answers.
 */
public final class CallPlaces {

    private CallPlaces() {
    }

    /**
     * The absolute places the call names, as {@link ToolPaths#absolutePlacesOf} reads them; a relative path names no place and is left out.
     *
     * @param arguments the call's arguments, or null
     * @return the absolute places, empty when the call names none
     */
    public static List<Path> absolute(JsonNode arguments) {
        return ToolPaths.absolutePlacesOf(arguments);
    }
}
