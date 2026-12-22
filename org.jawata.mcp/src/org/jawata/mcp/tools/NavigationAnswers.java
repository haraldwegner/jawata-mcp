package org.jawata.mcp.tools;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.SymbolNavigation;

/**
 * Converts between the engine's {@link ToolResponse} and the SPI's
 * {@link SymbolNavigation.NavigationAnswer}.
 */
public final class NavigationAnswers {

    private NavigationAnswers() {
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
        new com.fasterxml.jackson.databind.ObjectMapper();

    public static SymbolNavigation.NavigationAnswer of(ToolResponse response) {
        org.jawata.mcp.models.ResponseMeta m = response.getMeta();
        SymbolNavigation.NavigationAnswer.Meta meta = m == null ? null : new SymbolNavigation.NavigationAnswer.Meta(
            m.getTotalCount(), m.getReturnedCount(), m.getTruncated(), m.getSuggestedNextTools(),
            m.getVerbosity(), m.getSteering(), m.getSearched());
        org.jawata.mcp.models.ErrorInfo e = response.getError();
        SymbolNavigation.NavigationAnswer.Error error = null;
        if (e != null) {
            java.util.Map<String, Object> step = e.getNextStep() == null
                ? null : new java.util.LinkedHashMap<>(e.getNextStep().rendered());
            error = new SymbolNavigation.NavigationAnswer.Error(e.getCode(), e.getMessage(), e.getHint(),
                e.getReason(), step);
        }
        return new SymbolNavigation.NavigationAnswer(response.isSuccess(), response.getData(), meta, error);
    }

    public static ToolResponse toResponse(SymbolNavigation.NavigationAnswer answer) {
        if (answer.success()) {
            org.jawata.mcp.models.ResponseMeta rm = null;
            SymbolNavigation.NavigationAnswer.Meta m = answer.meta();
            if (m != null) {
                rm = org.jawata.mcp.models.ResponseMeta.builder()
                    .totalCount(m.totalCount())
                    .returnedCount(m.returnedCount())
                    .truncated(m.truncated())
                    .suggestedNextTools(m.suggestedNextTools())
                    .verbosity(m.verbosity())
                    .steering(m.steering())
                    .build();
            }
            ToolResponse response = ToolResponse.success(answer.data(), rm);
            if (m != null) {
                response.withSearched(m.searched());
            }
            return response;
        }
        SymbolNavigation.NavigationAnswer.Error e = answer.error();
        org.jawata.mcp.models.NextStep step = null;
        if (e.nextStep() != null) {
            java.util.Map<String, Object> map = e.nextStep();
            com.fasterxml.jackson.databind.JsonNode args = MAPPER.valueToTree(map.get("arguments"));
            step = new org.jawata.mcp.models.NextStep(
                (String) map.get("operation"),
                org.jawata.mcp.models.CodeAddress.of(args),
                (String) map.get("discriminator"),
                (java.util.List<String>) map.getOrDefault("needs", java.util.List.of()));
        }
        return ToolResponse.error(new org.jawata.mcp.models.ErrorInfo(
            e.code(), e.message(), e.hint(), e.reason(), step));
    }
}
