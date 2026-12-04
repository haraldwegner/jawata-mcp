package org.jawata.mcp.knowledge;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import org.jawata.mcp.engine.SettingKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sprint 27 D2 — meaning-nearest NOMINATION over the store.
 *
 * <p>Brute-force cosine across every stored vector. At this corpus size (a few
 * thousand entries × 384 floats) that is a few milliseconds, and it is exactly
 * right: an approximate index would add a second source of "not found" that
 * nobody could distinguish from a true absence, to buy speed we do not need.</p>
 *
 * <p><b>K and the floor are VOLUME caps, never relevance decisions.</b> The
 * floor is {@link #NOMINATION_FLOOR}, derived at C0 from measured score
 * distributions rather than guessed: designated and unrelated scores OVERLAP on
 * the real corpus, so no threshold separates them and none is asked to. It sits
 * below the observed minimum of a true hit and removes only obvious noise;
 * ranking and the kind-split fit rules do the actual work. (The 0.35 that was
 * once a placeholder would have discarded a third of the true hits.)</p>
 *
 * <p>Only vectors of the CURRENT embedder identity are considered. Comparing
 * across identities would produce a number that looks like a score and means
 * nothing, so stale rows are invisible here until {@link #backfill} re-embeds
 * them.</p>
 */
public final class EmbeddingIndex {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingIndex.class);

    /** Nomination width — C0 confirmed it holds 10 of 12 calibration targets. */
    public static final int DEFAULT_K = 12;

    /** C0-derived volume cap. NOT a relevance threshold — see the class note. */
    public static final double NOMINATION_FLOOR = 0.15;

    /**
     * D5's write-path dedup line, RE-DERIVED at Stage 6 from 84 hand-labeled
     * corpus pairs ({@code dedup-labels.json}): every pair at or above it is a
     * true duplicate (measured precision 1.000), and the highest-scoring pair
     * that is NOT a duplicate sits at 0.8970 — a real margin rather than the
     * conservative guess C0 could only make from one content pair.
     *
     * <p>What this line does NOT claim: coverage. It proposes 3 of the 40
     * labeled duplicate pairs. Dedup here is deliberately high-precision and
     * low-recall, because D5 only proposes and a human confirms.</p>
     */
    public static final double DEDUP_THRESHOLD = 0.92;

    private final H2ExperienceStore store;
    private final EmbeddingService embeddings;

    /**
     * One drain at a time per store. The startup backfill and the after-write worker
     * ({@link BackgroundEmbedding}) both drain, and without this they select the same
     * unembedded rows and embed each one twice — which is exactly what happens when studio
     * reloads the story folder into a resident that has just started.
     */
    private static final java.util.Map<H2ExperienceStore, Object> DRAIN_LOCKS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** The store this index writes vectors into; the key the drain lock is held on. */
    H2ExperienceStore store() {
        return store;
    }

    /**
     * @param store      the H2 store holding the vectors (the CONCRETE one — in
     *                   production reach it through
     *                   {@link RecoveringExperienceStore#currentDelegate()})
     * @param embeddings the embedder; an unavailable one makes every query
     *                   return empty rather than fail
     */
    public EmbeddingIndex(H2ExperienceStore store, EmbeddingService embeddings) {
        this.store = store;
        this.embeddings = embeddings;
    }

    /**
     * The index for a store, or {@code null} when that store cannot carry one.
     *
     * <p><b>Why this exists (v3.4.1).</b> v3.4.0 shipped with meaning-based
     * recall present, tested and completely INERT: every production site built
     * {@link ExperienceRetrieval} through the constructor that takes no index,
     * because wiring it was the caller's job and three callers forgot. Every
     * test passed — each test wired it explicitly. The capability existed and
     * never ran.</p>
     *
     * <p>So the index is no longer something a caller must remember to supply.
     * It is derived FROM THE STORE, here, once — which means a new call site
     * cannot be born unwired, and the failure mode cannot recur by omission.</p>
     *
     * <p>Handles the production shape: the resident's store is wrapped by
     * {@link RecoveringExperienceStore}, so a bare {@code instanceof} against
     * the concrete store is false in production — the C4-F1 lesson, kept
     * fixed.</p>
     */
    public static EmbeddingIndex forStore(ExperienceStore store) {
        ExperienceStore concrete = store instanceof RecoveringExperienceStore r
            ? r.currentDelegate() : store;
        if (!(concrete instanceof H2ExperienceStore h2)) {
            return null;             // in-memory/degraded: keyword only, as designed
        }
        try {
            EmbeddingService svc = EmbeddingService.shared();
            return svc.available() ? new EmbeddingIndex(h2, svc) : null;
        } catch (RuntimeException e) {
            log.warn("meaning-based recall is UNAVAILABLE for this store ({});"
                + " recall falls back to keyword/alias matching", e.getMessage());
            return null;
        }
    }

    /** One nominated row and the score that ranked it. */
    public record Hit(String id, double score) {
    }

    /** Whether meaning nomination can answer at all. False = the keyword
     *  degrade path, which is a supported state and not an error. */
    public boolean available() {
        return embeddings.available();
    }

    /** Meaning-nearest knowledge entries for {@code cue}; empty when unavailable. */
    public List<Hit> nearestEntries(String cue, int k, double floor) {
        return nearest("experience_entry", "id", cue, k, floor, null);
    }

    /**
     * Meaning-nearest entries of the NAMED lanes only (Sprint 28g S22): rows of any other lane
     * are never scored, so a search of one lane costs that lane, and the cut to {@code k} is
     * taken over that lane's rows rather than over the whole store.
     *
     * @param knowledgeLanes wire names of the lanes to scan
     */
    public List<Hit> nearestEntries(String cue, int k, double floor,
            Collection<String> knowledgeLanes) {
        return nearest("experience_entry", "id", cue, k, floor, knowledgeLanes);
    }

    /** Meaning-nearest tool-experience rows for {@code cue}; empty when unavailable. */
    public List<Hit> nearestToolExperience(String cue, int k, double floor) {
        return nearest("tool_experience", "id", cue, k, floor, null);
    }

    /**
     * The FULL unfloored score profile for a cue over the tool-experience lane —
     * every scored id, for {@link AnalogyPolicy} to decide. Sprint 27a routes
     * the precedent advisory tier through the policy, and the policy judges the
     * whole profile, not a pre-floored top-K: pre-truncating would hide the very
     * distribution the decision is made against.
     */
    public java.util.Map<String, Double> toolExperienceProfile(String cue) {
        return StoreReadLimit.run(() -> {
            java.util.Map<String, Double> profile = new java.util.LinkedHashMap<>();
            for (Hit h : nearest("tool_experience", "id", cue,
                    Integer.MAX_VALUE, Double.NEGATIVE_INFINITY, null)) {
                profile.put(h.id(), h.score());
            }
            return profile;
        });
    }

    /** Meaning-nearest entries at the plan's volume caps ({@link #DEFAULT_K},
     *  {@link #NOMINATION_FLOOR}) — the ordinary nomination call. */
    public List<Hit> nearestEntries(String cue) {
        return nearestEntries(cue, DEFAULT_K, NOMINATION_FLOOR);
    }

    private List<Hit> nearest(String table, String idColumn, String cue, int k, double floor, Collection<String> lanes) {
        float[] q = embeddings.embed(cue);
        if (q == null) {
            return List.of();                 // unavailable or blank cue - not "nothing matched"
        }
        Vectors vectors = vectorsOf(table, idColumn);
        if (vectors == null) {
            return List.of();                 // the read failed and said so in the log
        }
        List<Hit> hits = new ArrayList<>();
        for (int i = 0; i < vectors.ids().length; i++) {
            // A row outside the named lanes is never scored: the lane is chosen before the scan.
            if (lanes != null && (vectors.lanes()[i] == null
                    || !lanes.contains(vectors.lanes()[i]))) {
                continue;
            }
            double score = EmbeddingService.cosine(q, vectors.vectors()[i]);
            if (score >= floor) {
                hits.add(new Hit(vectors.ids()[i], score));
            }
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.size() > k ? new ArrayList<>(hits.subList(0, k)) : hits;
    }

    /**
     * Embed rows that have no CURRENT-identity vector — the self-heal path.
     *
     * <p>It covers both reasons a row can lack one: it was written before
     * embedding existed (or while the embedder was down), or it carries a vector
     * from a SUPERSEDED identity, which must be recomputed rather than compared.
     * Mirrors how {@code LOADER_VERSION} re-ingests the knowledge store when the
     * loader changes.</p>
     *
     * @param max stop after this many rows, so a first run on a large store
     *            cannot stall startup; the remainder is picked up next time
     * @return how many rows were embedded
     */
    public int backfill(int max) {
        if (!embeddings.available()) {
            return 0;
        }
        // experience_entry passes body_json too, so the backfill reconstructs
        // EXACTLY the text embed-on-write used (summary + details). If the two
        // paths disagreed, the same entry would carry different vectors
        // depending on which last touched it.
        int done = backfillTable("experience_entry", "id", "summary", "body_json", max);
        done += backfillTable("tool_experience", "id", "situation", null, max - done);
        if (done > 0) {
            log.info("embedding backfill: {} row(s) brought to identity {}",
                done, embeddings.identityKey());
        }
        return done;
    }

    /** One {@link #backfill} pass inside {@link #drain}. */
    private static final int DRAIN_BATCH = 500;

    /**
     * A ceiling on {@link #drain}'s passes, so a caller can never be stalled
     * forever by a store that keeps producing work. At {@link #DRAIN_BATCH} a
     * pass, this covers a store far larger than any we ship.
     */
    private static final int MAX_DRAIN_PASSES = 1000;

    /**
     * Run {@link #backfill} to CONVERGENCE, so a row is searchable by meaning the
     * moment the write that created it returns.
     *
     * <p><b>Why a caller needs this and {@code backfill} will not do.</b>
     * {@code backfill} embeds AT MOST {@code max} rows and leaves the rest for the
     * next pass — right for startup, where stalling the boot is worse than a late
     * vector. It is wrong at the end of a WRITE: an import that returns before its
     * rows reach the meaning lane has produced rows that can be listed and exported
     * and never FOUND by asking, and nothing in the response says so.</p>
     *
     * <p><b>Measured 2026-09-12, which is why this exists.</b> The end-to-end gate
     * imported 48 rows and then recalled for them; the meaning lane held 189 rows —
     * the catalogue exactly ({@code java-design-patterns} 187 + {@code jawata-samples}
     * 2) — and answered every cue with design patterns. Under load the gate reproduced
     * it about two runs in three; run alone the lane reached 247 and the same checks
     * passed. The rows were never lost: they were in the store and outside the lane
     * that answers by meaning.</p>
     *
     * <p><b>It terminates three ways and every one of them is honest.</b> Converged
     * ({@code remainingUnembedded() == 0}); a pass that moved NOTHING while rows
     * remain; or the pass ceiling. The middle case is not defensive padding — this
     * class's own {@code remainingUnembedded} javadoc records that <i>"a null-text row
     * stays selected and is skipped each pass"</i>, so a plain
     * {@code while (remaining > 0)} loop would spin forever on a store holding one.
     * A {@code -1} remainder means the count could not be READ, which is never
     * reported as convergence.</p>
     *
     * <p>It returns only what it EMBEDDED. Whether anything is left is a separate
     * question with a separate answer — {@link #remainingUnembedded()} — because a
     * caller that needs to say "and N still pending" must not have to infer it from
     * a count of work done.</p>
     *
     * @return how many rows this call embedded
     */
    public int drain() {
        return drain(DRAIN_BATCH, () -> false);
    }

    /**
     * The ONE backfill-to-convergence loop in this product, interruptible.
     *
     * <p><b>It is parameterised rather than copied because the loop already existed.</b>
     * {@code JawataApplication.reconcileEmbeddings} ran this exact cycle for the startup
     * daemon, and a second copy here would have been the fourth instance in this sprint
     * of one job implemented twice — the shape that cost this repository five copies of a
     * type lookup and six of a nested-type search. The daemon's two extra needs, a batch
     * size and an interrupt, are PARAMETERS; they are not a different job. The daemon now
     * calls this, so a fix taught to one path cannot be missing from the other.</p>
     *
     * @param batch       rows per pass
     * @param interrupted checked before each pass; {@code true} ends the loop with a clean
     *                    partial, resumable by construction since each row is persisted as
     *                    it embeds
     * @return how many rows this call embedded
     */
    public int drain(int batch, java.util.function.BooleanSupplier interrupted) {
        Object lock = DRAIN_LOCKS.computeIfAbsent(store, s -> new Object());
        synchronized (lock) {
            return drainHoldingLock(batch, interrupted);
        }
    }

    /** {@link #drain(int, java.util.function.BooleanSupplier)}'s loop, run under its lock. */
    private int drainHoldingLock(int batch, java.util.function.BooleanSupplier interrupted) {
        if (!embeddings.available()) {
            return 0;
        }
        int embedded = 0;
        for (int pass = 0; pass < MAX_DRAIN_PASSES; pass++) {
            if (interrupted.getAsBoolean()) {
                return embedded;
            }
            long remaining = remainingUnembedded();
            if (remaining == 0) {
                return embedded;
            }
            if (remaining < 0) {
                log.warn("drain stopping: the unembedded count could not be read, so"
                    + " convergence cannot be claimed ({} row(s) embedded so far)", embedded);
                return embedded;
            }
            int done = backfill(batch);
            if (done == 0) {
                log.warn("drain stopping: {} row(s) remain and a pass embedded none, so"
                    + " they are rows the backfill skips — another pass would not end",
                    remaining);
                return embedded;
            }
            embedded += done;
            log.info("embedding drain: +{} this pass ({} total), {} remaining",
                done, embedded, remainingUnembedded());
        }
        log.warn("drain hit its pass ceiling after {} row(s); {} still unembedded",
            embedded, remainingUnembedded());
        return embedded;
    }

    private int backfillTable(String table, String idColumn, String textColumn,
                             String detailsColumn, int max) {
        if (max <= 0) {
            return 0;
        }
        // Sprint 28c D13: the composite AND the three per-field lane texts, carried
        // together from the one row read. Splitting them into a second pass would
        // re-open the disagreement documentOf's contract forbids — the composite and
        // the lanes must be computed from the same read of the same row, or an entry
        // whose summary changed between the two passes ends up with a composite
        // describing one version and a summary lane describing another.
        record Pending(String id, String text, String situation, String summary,
                       String details) {
        }
        List<Pending> pending = new ArrayList<>();
        // D3 MEASUREMENT ARM (Sprint 27a Stage 4b): -Djawata.embed.symptoms=true
        // folds the entry's symptom prose into the embedded text. The arm
        // carries its OWN identity suffix (C4b audit F3): a different text
        // composition may never write under the shipped composition's
        // identity, in either flag direction — otherwise a store touched with
        // the flag on would keep mixed vectors that self-heal can never see.
        // currentIdentity() applies the same suffix on every read and count.
        boolean withSymptoms = "experience_entry".equals(table)
            && SettingKeys.EMBED_SYMPTOMS.flag();
        String identity = currentIdentity(table);
        String symptomsSelect = withSymptoms
            ? ", (SELECT LISTAGG(s.symptom, '; ') FROM experience_symptom s"
                + " WHERE s.entry_id = " + table + "." + idColumn + ")"
            : "";
        // Sprint 28c: the situation is part of the document, so the backfill must
        // read it. Leave it out and a re-embed computes a DIFFERENT vector from
        // the one the write path computed for the same row — the disagreement
        // documentOf's own contract forbids, and the one this method's header
        // already warns about. Only experience_entry has the column;
        // tool_experience's text column IS its situation, so it is already in.
        boolean withSituation = "experience_entry".equals(table);
        String situationSelect = withSituation ? ", situation" : "";
        String select = "SELECT " + idColumn + ", " + textColumn
            + (detailsColumn == null ? "" : ", " + detailsColumn) + symptomsSelect
            + situationSelect
            + " FROM " + table
            + " WHERE embedding IS NULL OR embedder_identity IS NULL"
            + " OR embedder_identity <> ? LIMIT " + max;
        synchronized (store) {                 // see embeddedCount: the drain's close race
            try (PreparedStatement ps = store.sharedConnection().prepareStatement(select)) {
                ps.setString(1, identity);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String details = detailsColumn == null
                            ? null : detailsOf(rs.getString(3));
                        String symptoms = withSymptoms
                            ? rs.getString(detailsColumn == null ? 3 : 4) : null;
                        // BY NAME, deliberately. The reads above are positional and
                        // already carry a two-branch index calculation; appending a
                        // fifth column to that arithmetic is how the wrong column gets
                        // embedded, silently, with every test still green.
                        String situation = withSituation ? rs.getString("situation") : null;
                        String summary = rs.getString(2);
                        pending.add(new Pending(rs.getString(1),
                            symptoms == null || symptoms.isBlank()
                                ? EmbeddingService.documentOf(situation, summary, details)
                                : EmbeddingService.documentWithSymptoms(situation, summary,
                                    details, List.of(symptoms)),
                            // The lanes are experience_entry's alone: tool_experience has
                            // no summary/details of its own — its single text column IS
                            // its situation — so giving it lanes would mean embedding one
                            // field three times and calling the result three signals.
                            withSituation ? situation : null,
                            withSituation ? summary : null,
                            withSituation ? details : null));
                    }
                }
            } catch (SQLException e) {
                log.error("embedding backfill could not READ {} - rows stay keyword-reachable"
                    + " and will be retried", table, e);
                return 0;
            }
        }

        int done = 0;
        // Sprint 28c D13: the lanes are written in the SAME statement as the
        // composite and the identity. That is deliberate rather than tidy — the
        // identity is what tells the next backfill "this row is done", so a
        // separate lane update could fail after the identity was already
        // written, and the row would be skipped forever with its lanes empty.
        // One statement means the row either has all four vectors and the
        // identity, or has neither.
        StringBuilder sets = new StringBuilder("embedding = ?, embedder_identity = ?");
        if (withSituation) {
            for (EmbeddingService.Lane lane : EmbeddingService.Lane.values()) {
                sets.append(", ").append(lane.column()).append(" = ?");
            }
        }
        String update = "UPDATE " + table + " SET " + sets
            + " WHERE " + idColumn + " = ?";
        for (Pending p : pending) {
            float[] v = embeddings.embed(p.text());
            if (v == null) {
                continue;                      // blank text or a failure already logged
            }
            // Every vector is computed BEFORE the store monitor is taken (S19-12): embedding a
            // row costs up to a second per lane, and holding the monitor through it would stall
            // every writer for as long.
            List<byte[]> laneVectors = new ArrayList<>();
            if (withSituation) {
                for (EmbeddingService.Lane lane : EmbeddingService.Lane.values()) {
                    // A lane whose field is absent gets a NULL vector, not a
                    // zero one: RelevanceMerge reads "no vector" as "this row
                    // declares nothing here" and scores it zero, while a
                    // zero-filled vector would be a real point in the space
                    // that some questions land near by accident.
                    laneVectors.add(EmbeddingService.toBytes(embeddings.embed(
                        lane.documentFor(p.situation(), p.summary(), p.details()))));
                }
            }
            synchronized (store) {
                try (PreparedStatement ps = store.sharedConnection().prepareStatement(update)) {
                    ps.setBytes(1, EmbeddingService.toBytes(v));
                    ps.setString(2, identity);
                    int at = 3;
                    for (byte[] laneVector : laneVectors) {
                        ps.setBytes(at++, laneVector);
                    }
                    ps.setString(at, p.id());
                    ps.executeUpdate();
                    done++;
                } catch (SQLException e) {
                    log.error("embedding backfill could not WRITE {} row {}", table, p.id(), e);
                }
            }
        }
        return done;
    }

    /**
     * Sprint 28c D13 — per-lane cosine for one cue, in ONE table scan.
     *
     * <p>Three scans would read the same rows three times to compute three
     * numbers from the same question vector; the cue is embedded once and each
     * row's three vectors are compared against it as the row goes past.</p>
     *
     * <p>Unfloored and uncapped, like {@link #toolExperienceProfile} and for the
     * same reason: the caller ({@link RelevanceMerge}, through
     * {@code ExperienceRetrieval}) weighs the lanes against each other, and
     * pre-truncating one lane would hide from that decision exactly the
     * distribution it is made against. A row missing a lane's vector is simply
     * absent from that lane's map, which the merge scores as zero.</p>
     *
     * <p>Rejected and superseded rows are excluded here as everywhere else: a
     * note the user threw away may not come back through a new door. This lane
     * IS a new door, which is why the filter is repeated rather than assumed.</p>
     *
     * <p><b>{@code null} means the scan FAILED; empty maps mean it found
     * nothing.</b> Those are different answers and they are not given the same
     * shape. An unreadable lane returning "no rows scored" would be
     * indistinguishable from a corpus that genuinely matched nothing, and the
     * ranking that followed would be word-only while reading exactly like a
     * meaning-weighted one — the failure this codebase has paid for more than
     * once. The caller states the degradation in its own response, because
     * nobody reading an answer sees the resident's log.</p>
     * @param knowledgeLanes the wire names of the knowledge lanes to scan (Sprint 28g S22);
     *     {@code null} scans every row. Not to be confused with the three FIELD lanes of one
     *     row — situation, summary and details — that the result is keyed by.
     *
     * @return one map per lane, keyed as {@link EmbeddingService.Lane}; empty maps
     *     when the embedder is unavailable or the cue is blank (a supported degrade
     *     path), or {@code null} when the scan itself failed
     */
    public java.util.Map<EmbeddingService.Lane,java.util.Map<String,Double>> entryLaneScores(String cue, Collection<String> knowledgeLanes) {
        java.util.Map<EmbeddingService.Lane, java.util.Map<String, Double>> out =
            new java.util.EnumMap<>(EmbeddingService.Lane.class);
        for (EmbeddingService.Lane lane : EmbeddingService.Lane.values()) {
            out.put(lane, new java.util.LinkedHashMap<>());
        }
        float[] q = embeddings.embed(cue);
        if (q == null) {
            return out;
        }
        EmbeddingService.Lane[] lanes = EmbeddingService.Lane.values();
        StringBuilder cols = new StringBuilder("id");
        for (EmbeddingService.Lane lane : lanes) {
            cols.append(", ").append(lane.column());
        }
        // The knowledge lanes are chosen BEFORE the scan: only their rows are read, so a search
        // of one lane costs that lane and its scores are never ranked against another's.
        String scope = knowledgeLanes == null ? ""
            : " AND lane IN (" + String.join(",", java.util.Collections.nCopies(
                knowledgeLanes.size(), "?")) + ")";
        String sql = "SELECT " + cols + " FROM experience_entry"
            + " WHERE embedder_identity = ?"
            + " AND status NOT IN ('rejected', 'superseded')" + scope;
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(sql)) {
            ps.setString(1, currentIdentity("experience_entry"));
            int bind = 2;
            if (knowledgeLanes != null) {
                for (String wire : knowledgeLanes) {
                    ps.setString(bind++, wire);
                }
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String id = rs.getString(1);
                    for (int i = 0; i < lanes.length; i++) {
                        float[] v = EmbeddingService.fromBytes(rs.getBytes(i + 2));
                        if (v != null) {
                            out.get(lanes[i]).put(id, EmbeddingService.cosine(q, v));
                        }
                    }
                }
            }
        } catch (SQLException e) {
            log.error("per-lane nomination FAILED; this question is ranked on words alone", e);
            return null;                      // NOT empty — see the contract above
        }
        return out;
    }

    /**
     * Pull {@code details} out of a stored {@code body_json} so the backfill
     * embeds the same text the write path did. A body we cannot parse yields
     * no details rather than an exception — the summary alone still gives a
     * usable vector, and refusing to embed the row would be worse.
     */
    private static String detailsOf(String bodyJson) {
        if (bodyJson == null || bodyJson.isBlank()) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode n =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree(bodyJson);
            com.fasterxml.jackson.databind.JsonNode d = n.get("details");
            return d == null || d.isNull() ? null : d.asText();
        } catch (Exception e) {
            log.debug("unparseable body_json during backfill; embedding the summary alone");
            return null;
        }
    }

    /** The comparable vectors of one table, as read under one key. */
    private record Vectors(String key, String[] ids, float[][] vectors, String[] lanes) {
    }

    /**
     * The knowledge entries' vectors, held per store and re-read only when the entries or
     * their vectors change.
     *
     * <p>2026-09-14: every recall read every stored vector over the shared-store socket.
     * The key is the store's change stamp, the count of current-identity vectors (a vector
     * written by the background worker moves it) and the identity itself, all read BEFORE
     * the vectors — so a write during a read leaves an older key and the next call reads
     * again. The tool-experience lane has no change stamp and is read as before.</p>
     */
    private static final java.util.Map<H2ExperienceStore, Vectors> ENTRY_VECTORS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private Vectors vectorsOf(String table, String idColumn) {
        String identity = currentIdentity(table);
        String key = null;
        if ("experience_entry".equals(table)) {
            String stamp = store.changeStamp();
            long embedded = embeddedCount(table);
            if (stamp != null && embedded >= 0) {
                key = stamp + "|" + embedded + "|" + identity;
                Vectors cached = ENTRY_VECTORS.get(store);
                if (cached != null && key.equals(cached.key())) {
                    return cached;
                }
            }
        }
        // v3.4.1: the SAME status exclusion the keyword path applies
        // (H2ExperienceStore.query). A rejected entry is knowledge someone
        // looked at and refused; a superseded one has been replaced. Neither
        // may come back — and until the index was actually wired into recall,
        // nothing here filtered them, because nothing here was ever consulted.
        // The tool_experience lane carries no status column, hence the guard.
        String statusFilter = "experience_entry".equals(table)
            ? " AND status NOT IN ('rejected', 'superseded')" : "";
        // The lane rides with the vector so a scan can take only the lanes a call named. Only
        // the knowledge table has one; the tool-experience table is not a knowledge lane.
        String laneColumn = "experience_entry".equals(table) ? ", lane" : ", NULL";
        String sql = "SELECT " + idColumn + ", embedding" + laneColumn + " FROM " + table
            + " WHERE embedding IS NOT NULL AND embedder_identity = ?" + statusFilter;
        List<String> ids = new ArrayList<>();
        List<float[]> vecs = new ArrayList<>();
        List<String> laneOfRow = new ArrayList<>();
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(sql)) {
            ps.setString(1, identity);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    float[] v = EmbeddingService.fromBytes(rs.getBytes(2));
                    if (v == null) {
                        continue;
                    }
                    ids.add(rs.getString(1));
                    vecs.add(v);
                    laneOfRow.add(rs.getString(3));
                }
            }
        } catch (SQLException e) {
            log.error("semantic nomination over {} FAILED; the caller falls back to keyword"
                + " nomination for this cue", table, e);
            return null;
        }
        Vectors loaded = new Vectors(key, ids.toArray(new String[0]),
            vecs.toArray(new float[0][]), laneOfRow.toArray(new String[0]));
        if (key != null) {
            ENTRY_VECTORS.put(store, loaded);
        }
        return loaded;
    }

    /** The identity vectors are written, read and counted under. The D3
     *  measurement arm ({@code -Djawata.embed.symptoms}, experience_entry
     *  only) carries its own suffix so mixed text compositions can never
     *  share an identity, in either flag direction (C4b audit F3). */
    private String currentIdentity(String table) {
        return "experience_entry".equals(table)
            && SettingKeys.EMBED_SYMPTOMS.flag()
            ? embeddings.identityKey() + "+symptoms-arm"
            : embeddings.identityKey();
    }

    /**
     * Which of these entry ids cannot yet answer by MEANING.
     *
     * <p><b>The same predicate {@link #embeddedCount} uses</b> — a current-identity
     * vector — so the per-row mark and {@code stats.embedding.unembedded} can never
     * disagree about one row. A row vectorised by a superseded embedder counts here,
     * correctly: its vector answers in a space the cue is no longer embedded in.</p>
     *
     * <p><b>A FAILED READ RETURNS THE EMPTY SET, and that direction is deliberate.</b>
     * The two ways to be wrong are not symmetric: marking a healthy row
     * {@code [no meaning vector yet]} is a false statement printed beside an answer,
     * while missing a mark withholds a warning. This deliverable exists to stop a
     * display saying more than the evidence supports, so the failure mode is silence
     * rather than a lie on every row.</p>
     */
    public java.util.Set<String> unembeddedAmong(java.util.Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return java.util.Set.of();
        }
        java.util.Set<String> pending = new java.util.LinkedHashSet<>(ids);
        StringBuilder sql = new StringBuilder(
            "SELECT id FROM experience_entry WHERE embedder_identity = ? AND id IN (");
        for (int i = 0; i < pending.size(); i++) {
            sql.append(i == 0 ? "?" : ",?");
        }
        sql.append(')');
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(sql.toString())) {
            ps.setString(1, currentIdentity("experience_entry"));
            int i = 2;
            for (String id : pending) {
                ps.setString(i++, id);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    pending.remove(rs.getString(1));   // this one CAN answer by meaning
                }
            }
            return pending;
        } catch (SQLException e) {
            log.error("could not read which rows lack a meaning vector", e);
            return java.util.Set.of();                 // silence, never a false mark
        }
    }

    /** How many rows carry a vector of the current identity — the honest coverage number. */
    public long embeddedCount(String table) {
        // Under the store monitor, as close() is: the background drain calls this, and a close
        // between taking the connection and preparing the statement shut the session under it
        // (S19-12; H2 then wrote experience.trace.db into the store's folder).
        synchronized (store) {
            try (PreparedStatement ps = store.sharedConnection().prepareStatement(
                    "SELECT COUNT(*) FROM " + table + " WHERE embedder_identity = ?")) {
                ps.setString(1, currentIdentity(table));
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            } catch (SQLException e) {
                log.error("could not count embedded rows in {}", table, e);
                return -1L;                        // -1 is "could not look", never 0
            }
        }
    }

    /**
     * Rows still without a current-identity vector across EVERY table
     * {@link #backfill} reconciles — {@code experience_entry} AND
     * {@code tool_experience}.
     *
     * <p>Reporting only one table would let the loop print "0 remaining" while
     * the other still held unembedded rows (a null-text row stays selected and
     * is skipped each pass). Returns {@code -1} — "unknown, NOT zero" — if any
     * underlying count hit its {@code -1} sentinel, so a failed read can never
     * be mistaken for a closed delta.</p>
     */
    public long remainingUnembedded() {
        long remaining = 0;
        for (String table : new String[] {"experience_entry", "tool_experience"}) {
            long total = totalCount(table);
            long embedded = embeddedCount(table);
            if (total < 0 || embedded < 0) {
                return -1;                        // could not look — not "converged"
            }
            remaining += Math.max(0, total - embedded);
        }
        return remaining;
    }

    /** Total rows in the table, for reporting coverage as a fraction rather than a count. */
    public long totalCount(String table) {
        // NOTE: the connection is SHARED and must never be closed here - it is
        // owned by the store and closing it would break every other caller.
        // Only the Statement/ResultSet are ours to release.
        synchronized (store) {                 // see embeddedCount: the drain's close race
            try (Statement s = store.sharedConnection().createStatement();
                    ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM " + table)) {
                return rs.next() ? rs.getLong(1) : 0L;
            } catch (SQLException e) {
                log.error("could not count rows in {}", table, e);
                return -1L;
            }
        }
    }
}
