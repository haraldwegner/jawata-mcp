package org.jawata.mcp.knowledge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sprint 21 (v2.0): a stored knowledge entry — the shared {@link SymbolFact} core plus
 * the retrieval facets the experience store indexes (recall-gap notes §4.1): curation
 * status, scope kind, operation, alias-normalized symptoms, typed links, and fault
 * ownership. The store persists {@link #toMap()} as the {@code body_json} document and
 * indexes these facets into columns / child tables for two-phase retrieval (Stage 2).
 */
public final class ExperienceEntry {

    // Curation status.
    /** The curation status of an entry not yet reviewed ({@code "candidate"}). */
    public static final String CANDIDATE = "candidate";
    /** The curation status of an entry a review accepted ({@code "accepted"}). */
    public static final String ACCEPTED = "accepted";
    /** The curation status of an entry a review rejected ({@code "rejected"}). */
    public static final String REJECTED = "rejected";
    /** The curation status of an entry replaced by a later one ({@code "superseded"}). */
    public static final String SUPERSEDED = "superseded";

    private final SymbolFact fact;
    private final String status;
    private final String scopeKind;
    private final String operation;
    private final List<String> symptoms;
    private final List<Link> links;

    private final String faultOwner;
    private final String externalSystem;
    /** Sprint 21a (item I): anchor language; null/blank = java. Non-Java anchors are
     *  opaque to JDT maintenance (never staled by a resolver that cannot see them). */
    private final String language;

    // Sprint 28c (D3) — the knowledge-spine facets. All nullable: an entry that
    // carries none of them is a legacy row, and `form` is what says so without
    // guessing. Only lessons and failure modes are REQUIRED to carry situation
    // and verdict (EntryForm); a domain fact legitimately has neither.
    /** When this entry applies, as a condition — never package geography. */
    private final String situation;
    /**
     * Sprint 28c (v15) — the DIAGNOSIS: the underlying problem this entry's
     * solution addresses, distinct from the symptoms that reveal it. One
     * symptom maps to many causes (a fast heartbeat: running, a heart attack,
     * a virus) and the solution binds to the cause, never to the symptom — so
     * a symptom-recall that returns several entries is a differential, and
     * this field is what discriminates between them. Ruled first-class on
     * 2026-08-27: "this should not be buried somewhere" — it had lived
     * unqueryably inside summary/details prose.
     */
    private final String cause;
    /** worked / failed_avoid / unproven. */
    private final String verdict;
    /** recorded / ingested / catalog / seat_run / migrated. Provenance is a FIELD, not content. */
    private final String provenanceKind;
    /** null/0 = legacy row, 1 = the 28c form. */
    private final Integer form;
    /**
     * WHEN a review happened, or null when none did (Sprint 28f Stage 6, schema v21).
     *
     * <p>It rides on the ENTRY rather than being written only by {@code setStatus},
     * because a stamp arrives two ways and both have to land: an acceptance in this
     * store, and a story file that already carries one. With only the first, a row
     * loaded from a stamped file was accepted with a NULL stamp — so the store that
     * LOADED a story exported it without one, and loading that export demoted the row.
     * A round trip that changes the row is not a round trip. Found by the C6 architect
     * watch and pinned by {@code StoryRoundTripTest}.</p>
     */
    private final java.time.Instant reviewedAt;

    /** A typed graph edge; {@code rel} ∈ {handled_by, fixed_by, detected_by, supersedes}. */
    public record Link(String rel, String target) {}

    private ExperienceEntry(Builder b) {
        this.fact = b.fact;
        this.status = b.status;
        this.scopeKind = b.scopeKind;
        this.operation = b.operation;
        this.symptoms = List.copyOf(b.symptoms);
        this.links = List.copyOf(b.links);
        this.faultOwner = b.faultOwner;
        this.externalSystem = b.externalSystem;
        this.language = b.language;
        this.situation = b.situation;
        this.cause = b.cause;
        this.verdict = b.verdict;
        this.provenanceKind = b.provenanceKind;
        this.form = b.form;
        this.reviewedAt = b.reviewedAt;
    }

    /** When a review happened, or null when nobody reviewed this. */
    public java.time.Instant reviewedAt() {
        return reviewedAt;
    }

    /**
     * Starts a builder for an entry that wraps the given fact. The builder's status
     * starts as {@link #CANDIDATE}.
     *
     * @param fact the fact the entry wraps; the builder's constructor rejects null
     * @return a new builder for the entry
     */
    public static Builder of(SymbolFact fact) {
        return new Builder(fact);
    }

    /** Convenience: a {@code candidate} entry wrapping just a fact. */
    public static ExperienceEntry candidate(SymbolFact fact) {
        return of(fact).build();
    }

    /**
     * The shared symbol fact this entry wraps.
     *
     * @return the wrapped fact
     */
    public SymbolFact fact() {
        return fact;
    }

    /**
     * The curation status of this entry, as set on its builder.
     *
     * @return the status, one of the status constants of this class
     */
    public String status() {
        return status;
    }

    /**
     * The scope kind this entry applies to.
     *
     * @return the scope kind, or null when none was set
     */
    public String scopeKind() {
        return scopeKind;
    }

    /**
     * The operation this entry concerns.
     *
     * @return the operation, or null when none was set
     */
    public String operation() {
        return operation;
    }

    /**
     * The alias-normalized symptoms this entry matches on.
     *
     * @return the symptoms, an unmodifiable copy taken at construction
     */
    public List<String> symptoms() {
        return symptoms;
    }

    // Sprint 28c (D3) — the knowledge-spine facets. Null on a legacy row.

    /**
     * When this entry applies, stated as a condition.
     *
     * @return the situation, or null on a legacy row
     */
    public String situation() {
        return situation;
    }

    /**
     * The diagnosis: the underlying problem this entry's solution addresses, as distinct
     * from the symptoms that reveal it.
     *
     * @return the cause, or null on a legacy row
     */
    public String cause() {
        return cause;
    }

    /**
     * The outcome this entry records: worked, failed_avoid or unproven.
     *
     * @return the verdict, or null on a legacy row
     */
    public String verdict() {
        return verdict;
    }

    /**
     * Where this entry came from: recorded, ingested, catalog, seat_run or migrated.
     *
     * @return the provenance kind, or null on a legacy row
     */
    public String provenanceKind() {
        return provenanceKind;
    }

    /**
     * The entry form: null or 0 for a legacy row, 1 for the Sprint 28c form.
     *
     * @return the form number, or null when none was set
     */
    public Integer form() {
        return form;
    }

    /**
     * The typed graph edges from this entry to other entries.
     *
     * @return the links, an unmodifiable copy taken at construction
     */
    public List<Link> links() {
        return links;
    }

    /**
     * The party that owns the fault this entry describes.
     *
     * @return the fault owner, or null when none was set
     */
    public String faultOwner() {
        return faultOwner;
    }

    /**
     * The external system this entry concerns.
     *
     * @return the external system, or null when none was set
     */
    public String externalSystem() {
        return externalSystem;
    }

    /**
     * The anchor language of this entry; null or blank means Java.
     *
     * @return the language, or null when none was set
     */
    public String language() {
        return language;
    }

    /** Full document = the fact's map merged with the retrieval facets. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>(fact.toMap());
        m.put("status", status);
        if (scopeKind != null && !scopeKind.isBlank()) {
            m.put("scope_kind", scopeKind);
        }
        if (operation != null && !operation.isBlank()) {
            m.put("operation", operation);
        }
        if (!symptoms.isEmpty()) {
            m.put("symptoms", symptoms);
        }
        if (!links.isEmpty()) {
            List<Map<String, Object>> ls = new ArrayList<>();
            for (Link l : links) {
                ls.add(Map.of("rel", l.rel(), "target", l.target()));
            }
            m.put("links", ls);
        }
        if (faultOwner != null && !faultOwner.isBlank()) {
            m.put("fault_owner", faultOwner);
        }
        if (externalSystem != null && !externalSystem.isBlank()) {
            m.put("external_system", externalSystem);
        }
        if (language != null && !language.isBlank()) {
            m.put("language", language);
        }
        return m;
    }

    /** Collects the fields of an entry; {@link #build()} makes the entry from them. */
    public static final class Builder {
        private final SymbolFact fact;
        private String status = CANDIDATE;
        private String scopeKind;
        private String operation;
        private List<String> symptoms = new ArrayList<>();
        private List<Link> links = new ArrayList<>();
        private String faultOwner;
        private String externalSystem;
        private String language;
        // Sprint 28c (D3) facets — see the outer class's fields.
        private String situation;
        private String cause;
        private String verdict;
        private String provenanceKind;
        private Integer form;
        private java.time.Instant reviewedAt;

        private Builder(SymbolFact fact) {
            if (fact == null) {
                throw new IllegalArgumentException("fact is required");
            }
            this.fact = fact;
        }

        /**
         * Sets the curation status. A null or blank value leaves the current status unchanged.
         *
         * @param status the status to set
         * @return this builder
         */
        public Builder status(String status) {
            if (status != null && !status.isBlank()) {
                this.status = status;
            }
            return this;
        }

        /**
         * Sets the scope kind, stored as given.
         *
         * @param scopeKind the scope kind to set, or null
         * @return this builder
         */
        public Builder scopeKind(String scopeKind) {
            this.scopeKind = scopeKind;
            return this;
        }

        /**
         * Sets the operation, stored as given.
         *
         * @param operation the operation to set, or null
         * @return this builder
         */
        public Builder operation(String operation) {
            this.operation = operation;
            return this;
        }

        /**
         * Replaces the symptoms with a copy of the given list; null is treated as empty.
         *
         * @param symptoms the symptoms to set, or null
         * @return this builder
         */
        public Builder symptoms(List<String> symptoms) {
            this.symptoms = symptoms == null ? new ArrayList<>() : new ArrayList<>(symptoms);
            return this;
        }

        /**
         * Appends one symptom to the list of symptoms.
         *
         * @param symptom the symptom to append
         * @return this builder
         */
        public Builder addSymptom(String symptom) {
            this.symptoms.add(symptom);
            return this;
        }

        /**
         * Replaces the links with a copy of the given list; null is treated as empty.
         *
         * @param links the links to set, or null
         * @return this builder
         */
        public Builder links(List<Link> links) {
            this.links = links == null ? new ArrayList<>() : new ArrayList<>(links);
            return this;
        }

        /**
         * Appends a typed link to the list of links.
         *
         * @param rel the relation of the link, such as {@code fixed_by}
         * @param target the target of the link
         * @return this builder
         */
        public Builder addLink(String rel, String target) {
            this.links.add(new Link(rel, target));
            return this;
        }

        /**
         * Sets the fault owner, stored as given.
         *
         * @param faultOwner the fault owner to set, or null
         * @return this builder
         */
        public Builder faultOwner(String faultOwner) {
            this.faultOwner = faultOwner;
            return this;
        }

        /**
         * Sets the external system, stored as given.
         *
         * @param externalSystem the external system to set, or null
         * @return this builder
         */
        public Builder externalSystem(String externalSystem) {
            this.externalSystem = externalSystem;
            return this;
        }

        /**
         * Sets the anchor language, stored as given; null or blank means Java.
         *
         * @param language the language to set, or null
         * @return this builder
         */
        public Builder language(String language) {
            this.language = language;
            return this;
        }

        // Sprint 28c (D3) — the knowledge-spine facets. Every one is optional
        // here; EntryForm decides which are REQUIRED, and it decides by type,
        // because a domain fact has no outcome and demanding one would teach
        // authors to invent verdicts.

        /**
         * Sets the diagnosis, stored as given.
         *
         * @param cause the cause to set, or null
         * @return this builder
         */
        public Builder cause(String cause) {
            this.cause = cause;
            return this;
        }

        /**
         * Sets the situation, stored as given.
         *
         * @param situation the situation to set, or null
         * @return this builder
         */
        public Builder situation(String situation) {
            this.situation = situation;
            return this;
        }

        /**
         * Sets the verdict, stored as given.
         *
         * @param verdict the verdict to set, or null
         * @return this builder
         */
        public Builder verdict(String verdict) {
            this.verdict = verdict;
            return this;
        }

        /** The date a review happened — set it ONLY from evidence one did. */
        public Builder reviewedAt(java.time.Instant reviewedAt) {
            this.reviewedAt = reviewedAt;
            return this;
        }

        /**
         * Sets the provenance kind, stored as given.
         *
         * @param provenanceKind the provenance kind to set, or null
         * @return this builder
         */
        public Builder provenanceKind(String provenanceKind) {
            this.provenanceKind = provenanceKind;
            return this;
        }

        /**
         * Sets the entry form, stored as given.
         *
         * @param form the form number to set, or null
         * @return this builder
         */
        public Builder form(Integer form) {
            this.form = form;
            return this;
        }

        /**
         * Creates the entry from the current values of this builder.
         *
         * @return the new entry
         */
        public ExperienceEntry build() {
            return new ExperienceEntry(this);
        }
    }
}
