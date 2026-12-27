package org.jawata.mcp.tools;

import org.jawata.mcp.models.ToolResponse;

/**
 * Converts between the engine's {@link ToolResponse} refusals and the SPI's
 * {@link org.jawata.spi.lang.NavigationRefused}.
 */
public final class NavigationAnswers {

    private NavigationAnswers() {
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    /** The typed refusal of an error response: its code, message, hint, reason and next step as the wire map. */
    public static org.jawata.spi.lang.NavigationRefused refusalOf(ToolResponse response) {
        org.jawata.mcp.models.ErrorInfo e = response.getError();
        java.util.Map<String, Object> step = e.getNextStep() == null
            ? null : new java.util.LinkedHashMap<>(e.getNextStep().rendered());
        return new org.jawata.spi.lang.NavigationRefused(e.getCode(), e.getMessage(), e.getHint(), e.getReason(), step);
    }

    /** The error answer of a typed refusal: the same error the map answer of a refused navigation carries. */
    public static ToolResponse toResponse(org.jawata.spi.lang.NavigationRefused refused) {
        org.jawata.mcp.models.NextStep step = null;
        if (refused.nextStep() != null) {
            java.util.Map<String, Object> map = refused.nextStep();
            com.fasterxml.jackson.databind.JsonNode args = MAPPER.valueToTree(map.get("arguments"));
            step = new org.jawata.mcp.models.NextStep(
                (String) map.get("operation"),
                org.jawata.mcp.models.CodeAddress.of(args),
                (String) map.get("discriminator"),
                (java.util.List<String>) map.getOrDefault("needs", java.util.List.of()));
        }
        return ToolResponse.error(new org.jawata.mcp.models.ErrorInfo(
            refused.code(), refused.getMessage(), refused.hint(), refused.reason(), step));
    }

}
