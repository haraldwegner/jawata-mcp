package org.jawata.mcp.models;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Metadata for tool responses.
 * Includes pagination info, truncation status, and suggestions for AI.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ResponseMeta {

    private Integer totalCount;
    private Integer returnedCount;
    private Boolean truncated;
    @JsonProperty("suggestedNextTools")
    private List<String> suggestedNextTools;
    private String verbosity;
    /**
     * Sprint 22 (POST layer): a short directional nudge to the next grounded
     * step, injected centrally on every successful tool result (see
     * {@code ToolRegistry.callTool}). Distinct from {@code suggestedNextTools}
     * (tool-specific next lookups): steering names the do → change → verify
     * direction so the result the agent reads keeps it inside JAWATA rather than
     * defaulting to grep / a hand-edit.
     */
    private String steering;
    /**
     * Sprint 28i (5.4-6): what a read-only language tool searched, by language: {@code {"java": {"projects": ["a", "b"]}}}. Filled by the
     * registry from the verdict that let the call through; null (and so absent from the answer) on every answer that had none.
     */
    private java.util.Map<String, Object> searched;

    private ResponseMeta() {
        // Use builder
    }

    public Integer getTotalCount() {
        return totalCount;
    }

    public Integer getReturnedCount() {
        return returnedCount;
    }

    public Boolean getTruncated() {
        return truncated;
    }

    public String getVerbosity() {
        return verbosity;
    }

    public String getSteering() {
        return steering;
    }

    /** Package-private: central steering injection onto an already-built meta. */
    void setSteering(String steering) {
        this.steering = steering;
    }

    public java.util.Map<String, Object> getSearched() {
        return searched;
    }

    /** Package-private: the registry's stamp of what was searched, set through {@link ToolResponse#withSearched}. */
    void setSearched(java.util.Map<String, Object> searched) {
        this.searched = searched;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final ResponseMeta meta = new ResponseMeta();

        public Builder totalCount(Integer totalCount) {
            meta.totalCount = totalCount;
            return this;
        }

        public Builder returnedCount(Integer returnedCount) {
            meta.returnedCount = returnedCount;
            return this;
        }

        public Builder truncated(Boolean truncated) {
            meta.truncated = truncated;
            return this;
        }

        public Builder suggestedNextTools(List<String> suggestedNextTools) {
            meta.suggestedNextTools = suggestedNextTools;
            return this;
        }

        public Builder addSuggestedNextTool(String tool) {
            if (meta.suggestedNextTools == null) {
                meta.suggestedNextTools = new ArrayList<>();
            }
            meta.suggestedNextTools.add(tool);
            return this;
        }

        public Builder verbosity(String verbosity) {
            meta.verbosity = verbosity;
            return this;
        }

        public Builder steering(String steering) {
            meta.steering = steering;
            return this;
        }

        public ResponseMeta build() {
            return meta;
        }
    }
}
