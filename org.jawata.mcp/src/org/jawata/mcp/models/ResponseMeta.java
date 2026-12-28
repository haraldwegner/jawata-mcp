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

    /** Starts a builder for a new response metadata record with every field still unset. */
    public static Builder builder() {
        return new Builder();
    }

    /** Collects the fields of a ResponseMeta, one setter each, and hands the record back from build(). */
    public static class Builder {
        private final ResponseMeta meta = new ResponseMeta();

        /** Sets the total number of matches, stored as given. */
        public Builder totalCount(Integer totalCount) {
            meta.totalCount = totalCount;
            return this;
        }

        /** Sets the number of matches returned, stored as given. */
        public Builder returnedCount(Integer returnedCount) {
            meta.returnedCount = returnedCount;
            return this;
        }

        /** Sets whether the result was cut short, stored as given. */
        public Builder truncated(Boolean truncated) {
            meta.truncated = truncated;
            return this;
        }

        /** Replaces the suggested next tools with the given list, kept by reference. */
        public Builder suggestedNextTools(List<String> suggestedNextTools) {
            meta.suggestedNextTools = suggestedNextTools;
            return this;
        }

        /** Appends one suggested next tool, creating the list on the first call. */
        public Builder addSuggestedNextTool(String tool) {
            if (meta.suggestedNextTools == null) {
                meta.suggestedNextTools = new ArrayList<>();
            }
            meta.suggestedNextTools.add(tool);
            return this;
        }

        /** Sets the verbosity level, stored as given. */
        public Builder verbosity(String verbosity) {
            meta.verbosity = verbosity;
            return this;
        }

        /** Sets the steering text, stored as given. */
        public Builder steering(String steering) {
            meta.steering = steering;
            return this;
        }

        /** Returns the ResponseMeta assembled so far, the same instance on every call. */
        public ResponseMeta build() {
            return meta;
        }
    }
}
