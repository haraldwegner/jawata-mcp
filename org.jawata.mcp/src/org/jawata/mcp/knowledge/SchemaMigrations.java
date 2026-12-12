package org.jawata.mcp.knowledge;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.EngineEnvironment;
import org.jawata.mcp.engine.SettingKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sprint 21a (item B): versioned schema + ordered, additive-first migrations for the
 * experience store — replacing the v2.0.0 implicit {@code CREATE TABLE IF NOT EXISTS}
 * contract, which creates a fresh store correctly but can never evolve an existing one.
 *
 * <p>Version detection: a {@code schema_version} table wins; a pre-versioning v2.0.0
 * store (has {@code experience_entry}, no version table) is version 1; an empty database
 * is version 0. A store whose version is <em>newer</em> than {@link #LATEST} is refused
 * read-write (fail clearly, don't corrupt). A real migration (version ≥ 1) writes an H2
 * online {@code BACKUP TO} zip beside the store file first, so a failed step is
 * recoverable.</p>
 *
 * <p>Migration steps are cumulative: v1 = the v2.0.0 base schema; v2 = the Sprint-21a
 * provenance + language facets ({@code workspace_id}, {@code project_id},
 * {@code language} — backfilled {@code 'java'}, see item I); v3 = the Sprint-21b
 * {@code source_hash} (skip-unchanged loads — an unmodified memory file causes no
 * write, so repeated loads stop growing the MVStore file); v4 = the Sprint-22b jawata
 * rebrand — code anchors REWRITTEN ({@code org.goja.*} → {@code org.jawata.*} package
 * prefix AND {@code Goja*}/{@code IGoja*} → {@code Jawata*}/{@code IJawata*} class
 * segments) across {@code symbol_fqn}, {@code package_name} and FQN link targets, for
 * ALL entries — record-sourced ones exist in no file, so nothing else would ever
 * re-anchor them; superseding instead of rewriting would kill their findability.</p>
 */
final class SchemaMigrations {

    private static final Logger log = LoggerFactory.getLogger(SchemaMigrations.class);

    /** Current schema version — bump together with a new {@code migrateToVn} step. */
    static final int LATEST = 25;

    private SchemaMigrations() {
    }

    /**
     * mcp#48: the operator's explicit consent to upgrade the SHARED store, named in the
     * {@code jawata.experience.*} family the store mode and directory already use.
     *
     * <p>A property rather than a CLI flag on purpose: an unknown CLI flag passes through
     * this launcher SILENTLY by design — the argv is shared with Eclipse — so a mistyped
     * flag would read as consent-not-given, which is the safe direction, but a mistyped
     * flag intended AS consent would be indistinguishable from forgetting it. A property
     * that is absent is unambiguously absent.</p>
     */
    static final String ALLOW_UPGRADE = SettingKeys.ALLOW_SCHEMA_UPGRADE.name();

    private static boolean upgradeAllowed() {
        return Boolean.parseBoolean(EngineEnvironment.settings().get(ALLOW_UPGRADE).orElse("false"));
    }

    /**
     * Bring the connected database to {@link #LATEST}. Returns a report
     * ({@code from}/{@code to}/{@code migrated}/{@code backup}). {@code storeDir} is the
     * directory holding the store file ({@code null} for in-memory — no backup possible).
     *
     * @param fleetShared whether this is the USER-LEVEL store several residents on this
     *     machine share. mcp#48: upgrading that one is a fleet-wide event, not a side
     *     effect of starting a process, so it is refused unless explicitly allowed. An
     *     isolated store keeps migrating silently — that is where the old behaviour belongs.
     * @throws IllegalStateException when the store is from a newer resident, or when a
     *     shared store would be upgraded without {@link #ALLOW_UPGRADE} being set.
     */
    static Map<String, Object> migrate(Connection conn, Path storeDir, boolean fleetShared) throws SQLException {
        int from = detectVersion(conn);
        if (from > LATEST) {
            throw new IllegalStateException("experience store schema is v" + from
                + ", newer than this resident supports (v" + LATEST
                + ") — refusing read-write open; upgrade jawata or use the newer resident");
        }
        // mcp#48: the refusal above is what STRANDS an older resident. This is the guard on
        // the act that causes it.
        //
        // Three reasonable things line up into one bad outcome: migrate-on-open is
        // unconditional, `shared` is the DEFAULT store mode, and an unknown CLI flag passes
        // through silently by design (the argv is shared with the Eclipse launcher, so a
        // mistyped isolation flag is indistinguishable from a legitimate one). A single
        // dev-build launch therefore upgrades the fleet's store, and every already-running
        // resident refuses it at its next restart — with one INFO line as the only warning,
        // already scrolled past by the time the migration commits.
        //
        // `from >= 1` IS THE CLAUSE THAT MATTERS MOST, and the issue does not state it: a
        // brand-new store is v0 and is not an upgrade of anything, so it migrates freely and
        // a clean install still starts. It is the same condition that already guards the
        // pre-migration BACKUP below, because the two are about the same event — an
        // EXISTING store being moved forward.
        if (fleetShared && from >= 1 && from < LATEST && !upgradeAllowed()) {
            throw new IllegalStateException("experience store at " + storeDir + " is the"
                + " USER-SHARED store and would be upgraded v" + from + " -> v" + LATEST
                + ". Other residents on this machine may be using it, and every one of them"
                + " will REFUSE the store after the upgrade until it is rebuilt — a fleet-wide"
                + " event, so it is not done as a side effect of starting one process."
                + " Stop the other residents and re-run with -D" + ALLOW_UPGRADE + "=true,"
                + " or point this process at its own store (-Djawata.experience.store=workspace)."
                + " A pre-migration backup is written automatically when the upgrade does run.");
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("from", from);
        report.put("to", LATEST);
        if (from == LATEST) {
            report.put("migrated", false);
            return report;
        }
        if (from >= 1 && storeDir != null) {
            Path backup = storeDir.resolve("experience-pre-migration-v" + from + ".zip");
            try (Statement s = conn.createStatement()) {
                s.execute("BACKUP TO '" + backup.toAbsolutePath().toString().replace("'", "''") + "'");
            }
            report.put("backup", backup.toString());
            log.info("Experience store backup before migration v{} -> v{}: {}", from, LATEST, backup);
        }
        if (from < 1) {
            migrateToV1(conn);
        }
        if (from < 2) {
            migrateToV2(conn);
        }
        if (from < 3) {
            migrateToV3(conn);
        }
        if (from < 4) {
            migrateToV4(conn);
        }
        if (from < 5) {
            migrateToV5(conn);
        }
        if (from < 6) {
            migrateToV6(conn);
        }
        if (from < 7) {
            migrateToV7(conn);
        }
        if (from < 8) {
            migrateToV8(conn);
        }
        if (from < 9) {
            migrateToV9(conn);
        }
        if (from < 10) {
            migrateToV10(conn);
        }
        if (from < 11) {
            migrateToV11(conn);
        }
        if (from < 12) {
            migrateToV12(conn);
        }
        if (from < 13) {
            migrateToV13(conn);
        }
        if (from < 14) {
            migrateToV14(conn);
        }
        if (from < 15) {
            migrateToV15(conn);
        }
        if (from < 16) {
            migrateToV16(conn);
        }
        if (from < 17) {
            migrateToV17(conn);
        }
        if (from < 18) {
            migrateToV18(conn);
        }
        if (from < 19) {
            migrateToV19(conn);
        }
        if (from < 20) {
            migrateToV20(conn);
        }
        if (from < 21) {
            migrateToV21(conn);
        }
        if (from < 22) {
            migrateToV22(conn);
        }
        if (from < 23) {
            migrateToV23(conn);
        }
        if (from < 24) {
            migrateToV24(conn);
        }
        if (from < 25) {
            migrateToV25(conn);
        }
        writeVersion(conn, LATEST);
        report.put("migrated", true);
        log.info("Experience store schema migrated v{} -> v{}", from, LATEST);
        return report;
    }

    /** 0 = fresh; 1 = pre-versioning v2.0.0 schema; else the {@code schema_version} row. */
    static int detectVersion(Connection conn) throws SQLException {
        if (tableExists(conn, "SCHEMA_VERSION")) {
            try (Statement s = conn.createStatement();
                    ResultSet rs = s.executeQuery("SELECT version FROM schema_version")) {
                if (rs.next()) {
                    return rs.getInt(1);
                }
            }
            return 0;      // version table exists but empty — treat as fresh
        }
        return tableExists(conn, "EXPERIENCE_ENTRY") ? 1 : 0;
    }

    private static boolean tableExists(Connection conn, String upperName) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = ?")) {
            ps.setString(1, upperName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    /** v1 — the v2.0.0 base schema (verbatim; was {@code H2ExperienceStore.initSchema}). */
    private static void migrateToV1(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("""
                CREATE TABLE IF NOT EXISTS experience_entry (
                    id              VARCHAR(64) PRIMARY KEY,
                    type            VARCHAR(64),
                    scope_kind      VARCHAR(32),
                    symbol_fqn      VARCHAR(1024),
                    package_name    VARCHAR(512),
                    operation       VARCHAR(128),
                    status          VARCHAR(32) DEFAULT 'candidate',
                    confidence      VARCHAR(16),
                    fault_owner     VARCHAR(16),
                    external_system VARCHAR(256),
                    summary         VARCHAR(4096),
                    source_ref      VARCHAR(512),
                    body_json       CLOB,
                    created_at      TIMESTAMP,
                    updated_at      TIMESTAMP
                )""");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_source ON experience_entry(source_ref)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_type ON experience_entry(type)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_symbol ON experience_entry(symbol_fqn)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_status ON experience_entry(status)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_operation ON experience_entry(operation)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_scope_kind ON experience_entry(scope_kind)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_ext_system ON experience_entry(external_system)");
            s.execute("""
                CREATE TABLE IF NOT EXISTS experience_symptom (
                    entry_id VARCHAR(64),
                    symptom  VARCHAR(512),
                    PRIMARY KEY (entry_id, symptom)
                )""");
            s.execute("""
                CREATE TABLE IF NOT EXISTS experience_link (
                    entry_id VARCHAR(64),
                    rel      VARCHAR(32),
                    target   VARCHAR(1024),
                    PRIMARY KEY (entry_id, rel, target)
                )""");
        }
    }

    /**
     * v2 — Sprint 21a facets: provenance ({@code workspace_id}, {@code project_id} — item H
     * merge-ability) + {@code language} (item I multi-language guard; existing rows are
     * Java-era, backfilled {@code 'java'}).
     */
    private static void migrateToV2(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS workspace_id VARCHAR(256)");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS project_id VARCHAR(1024)");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS language VARCHAR(32)");
            s.execute("UPDATE experience_entry SET language = 'java' WHERE language IS NULL");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_language ON experience_entry(language)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_workspace ON experience_entry(workspace_id)");
        }
    }

    /** v3 (Sprint 21b): content hash of the ingested memory file — lets {@code load}
     *  skip unchanged sources without any write (NULL = unknown, next load rewrites once). */
    private static void migrateToV3(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS source_hash VARCHAR(64)");
        }
    }

    /**
     * v4 (Sprint 22b, the jawata rebrand): REWRITE the old product's code anchors to the
     * renamed coordinates — never supersede-without-replacement (that preserves content
     * but kills findability, and record-sourced entries have no file to re-anchor from).
     * Both halves per anchor: the package prefix {@code org.goja.} → {@code org.jawata.}
     * and the class segments {@code .IGoja} → {@code .IJawata} / {@code .Goja} →
     * {@code .Jawata}. Applies to {@code symbol_fqn}, {@code package_name} and
     * old-package {@code experience_link.target} FQNs. Foreign anchors (any other
     * codebase) never match the {@code org.goja.} guards and are untouched.
     * The migration itself must contain the OLD names — it is the code that rewrites
     * them (grep-contract exception class 3).
     */
    private static void migrateToV4(Connection conn) throws SQLException {
        String rewrite = "REPLACE(REPLACE(REPLACE(%s, 'org.goja.', 'org.jawata.'),"
            + " '.IGoja', '.IJawata'), '.Goja', '.Jawata')";
        try (Statement s = conn.createStatement()) {
            s.execute("UPDATE experience_entry SET symbol_fqn = " + rewrite.formatted("symbol_fqn")
                + " WHERE symbol_fqn LIKE 'org.goja.%'");
            s.execute("UPDATE experience_entry SET package_name = "
                + "REPLACE(package_name, 'org.goja', 'org.jawata')"
                + " WHERE package_name = 'org.goja' OR package_name LIKE 'org.goja.%'");
            s.execute("UPDATE experience_link SET target = " + rewrite.formatted("target")
                + " WHERE target LIKE 'org.goja.%'");
        }
    }

    /**
     * v5 (Sprint 26): the injector's learning layer — {@code learner_event}, the
     * continuous label stream (one row per immediate signal: a tool error, an
     * undo, a mechanical touch, a gate call, a compile-failure after a touched
     * file), session-scoped; and {@code learner_state}, each learner's
     * serialized model + rolling record. Sibling tables on the same store file
     * so learner data inherits the store's per-workspace provenance, backup and
     * privacy boundary (local only — nothing crosses).
     */
    private static void migrateToV5(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS learner_event ("
                + "id IDENTITY PRIMARY KEY, "
                + "ts TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                + "session_id VARCHAR(64), "
                + "kind VARCHAR(40) NOT NULL, "
                + "tool VARCHAR(80), "
                + "detail_json CLOB, "
                + "workspace_id VARCHAR(80), "
                + "project_id VARCHAR(80))");
            s.execute("CREATE INDEX IF NOT EXISTS idx_learner_event_kind"
                + " ON learner_event(kind)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_learner_event_session"
                + " ON learner_event(session_id)");
            s.execute("CREATE TABLE IF NOT EXISTS learner_state ("
                + "learner VARCHAR(60) PRIMARY KEY, "
                + "state_json CLOB, "
                + "updated TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        }
    }

    /**
     * v6 (Sprint 26a, D2): the experience loop's capture lane —
     * {@code tool_experience}, one row per SELECTIVE outcome-bearing event (a
     * mutate's compile result, or a tool error; a jawata-fallback is captured
     * studio-side as a {@code failure_mode} entry, not here). {@code situation} is
     * the keyword-rich key baseline retrieval matches on (Sprint 27 adds an
     * embedding column beside it). A sibling table on the same store file, so it
     * inherits the store's per-workspace provenance, backup and privacy boundary
     * (local only — nothing crosses).
     */
    private static void migrateToV6(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS tool_experience ("
                + "id IDENTITY PRIMARY KEY, "
                + "ts TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                + "session_id VARCHAR(64), "
                + "situation VARCHAR(1024), "
                + "tool VARCHAR(80) NOT NULL, "
                + "outcome VARCHAR(20) NOT NULL, "
                + "detail_json CLOB, "
                + "workspace_id VARCHAR(80), "
                + "project_id VARCHAR(80))");
            s.execute("CREATE INDEX IF NOT EXISTS idx_tool_experience_tool"
                + " ON tool_experience(tool)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_tool_experience_outcome"
                + " ON tool_experience(outcome)");
        }
    }

    /**
     * v7 (Sprint 27, D2): the semantic-recall lane — an embedding vector and the
     * identity that produced it, on BOTH the knowledge entries and the
     * {@code tool_experience} rows.
     *
     * <p>Purely additive: existing rows get NULLs, which is the honest state
     * ("not embedded yet") and is what the backfill looks for. Nothing already
     * stored is rewritten, so a v6 store keeps working exactly as before if the
     * embedder never runs.</p>
     *
     * <p>{@code embedder_identity} is stored beside every vector rather than
     * once for the database, because a store outlives model changes: vectors
     * from different identities must be distinguishable per row so the stale
     * ones can be found and re-embedded, and so a comparison across identities
     * can be REFUSED rather than silently producing a meaningless score.</p>
     */
    private static void migrateToV7(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS embedding BLOB");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS embedder_identity VARCHAR(128)");
            s.execute("CREATE INDEX IF NOT EXISTS ix_entry_embedder ON experience_entry(embedder_identity)");
            s.execute("ALTER TABLE tool_experience ADD COLUMN IF NOT EXISTS embedding BLOB");
            s.execute("ALTER TABLE tool_experience ADD COLUMN IF NOT EXISTS embedder_identity VARCHAR(128)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_tool_experience_embedder"
                + " ON tool_experience(embedder_identity)");
        }
    }

    /**
     * v3.4.1 — the quality ledger's counter table.
     *
     * <p>It was originally added INSIDE {@link #migrateToV7}, on the reasoning
     * that the ledger needed no schema epoch of its own. That reasoning was
     * wrong in a way only an existing store reveals: the ladder runs a rung
     * only when {@code from < n}, so a store ALREADY at v7 — which is every
     * store any Sprint-27 build had opened — never re-ran v7 and therefore
     * never got the table. The ledger then recorded nothing, for exactly the
     * stores that had history worth measuring.</p>
     *
     * <p>The rule this cost us: <b>additive DDL added to an already-released
     * migration reaches new databases only.</b> Changing an existing rung
     * changes what a FRESH install gets; reaching installed bases needs a new
     * rung. Always.</p>
     *
     * <p>One narrow table: a counter name and its count. Deliberately NOT an
     * event log — 27's boundary is read-only measurement, and a per-event table
     * would invite exactly the analysis Sprint 33 is meant to decide on
     * evidence rather than inherit as machinery.</p>
     */
    private static void migrateToV8(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS quality_counter ("
                + "name VARCHAR(160) PRIMARY KEY, count BIGINT NOT NULL DEFAULT 0)");
        }
    }

    /**
     * v9 — Sprint 27a D10, the retroactive admission clean (Harald's rulings:
     * "Clean for sure!", then option A after the pre-execution measurement —
     * the 11→10 calibration cost accepted; dossier-27a).
     *
     * <p>Symptom rows whose shape the derived classifier
     * ({@link AdmissionPolicy}, mirroring the committed
     * {@code embed-goldens/derive_admission.py}) marks MISPLACED — paths,
     * flags, headings, code symbols, bare ids, tag slugs, the Sprint-21c
     * keyword harvest's residue — are removed from {@code experience_symptom}.
     * Nothing is deleted from the store's knowledge: 98.3% of these items
     * occur verbatim in the entry's summary/details already (the harvest was
     * duplication by construction); the genuinely absent rest is appended to
     * the entry's details under an {@code [artifacts]} marker. Prose and
     * single plain words stay. Summaries are NOT rewritten (that is
     * authorship). Mechanism choice recorded in dossier-27a: a migration rung
     * reaches every store exactly once with no invocation to remember, and
     * the framework's pre-migration {@code BACKUP TO} zip is the ruled
     * pre-clean snapshot.</p>
     */
    private static void migrateToV9(Connection conn) throws SQLException {
        // The symptom TABLE holds alias-NORMALIZED rows (lower/trim/collapse),
        // which destroys the camelCase evidence the CODE shape needs; the
        // ORIGINAL wording lives in body_json. So: classify the ORIGINALS
        // (exact parity with the measured clean, derive_admission.py), map
        // each misplaced original to its normalized table row for deletion,
        // and rewrite body_json's own symptom list — otherwise a
        // backup-restore would reintroduce the junk the clean removed.
        com.fasterxml.jackson.databind.ObjectMapper json =
            new com.fasterxml.jackson.databind.ObjectMapper();
        record Entry(String id, String summary, String bodyJson) {
        }
        java.util.List<Entry> entries = new java.util.ArrayList<>();
        try (Statement s = conn.createStatement();
                ResultSet rs = s.executeQuery(
                    "SELECT id, summary, body_json FROM experience_entry")) {
            while (rs.next()) {
                entries.add(new Entry(rs.getString(1), rs.getString(2), rs.getString(3)));
            }
        }
        int misplacedItems = 0;
        int entriesTouched = 0;
        int dropped = 0;
        int moved = 0;
        int rowsDeleted = 0;
        for (Entry e : entries) {
            com.fasterxml.jackson.databind.node.ObjectNode body;
            try {
                body = e.bodyJson() == null || e.bodyJson().isBlank()
                    ? json.createObjectNode()
                    : (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(e.bodyJson());
            } catch (java.io.IOException | ClassCastException ex) {
                log.warn("admission clean: entry {} body_json unreadable — symptoms kept", e.id());
                continue;
            }
            if (!(body.get("symptoms") instanceof com.fasterxml.jackson.databind.node.ArrayNode originals)
                    || originals.isEmpty()) {
                continue;
            }
            java.util.List<String> kept = new java.util.ArrayList<>();
            java.util.List<String> misplaced = new java.util.ArrayList<>();
            for (com.fasterxml.jackson.databind.JsonNode n : originals) {
                String item = n.asText();
                if (AdmissionPolicy.misplaced(AdmissionPolicy.classify(item))) {
                    misplaced.add(item);
                } else {
                    kept.add(item);
                }
            }
            if (misplaced.isEmpty()) {
                continue;
            }
            entriesTouched++;
            misplacedItems += misplaced.size();
            String details = body.path("details").asText("");
            String hay = ((e.summary() == null ? "" : e.summary()) + " " + details).toLowerCase();
            java.util.List<String> absent = new java.util.ArrayList<>();
            for (String item : misplaced) {
                // EDGE backticks only (C4b audit F2): the body keeps its inner
                // backticks, so removing them from the key manufactures false
                // absents — measured 555 vs the derivation's 176 on identical
                // data. This mirrors derive_admission.py's rule exactly; the
                // accepted 11→10 cost was measured on that shape.
                String key = item.strip();
                while (key.startsWith("`")) {
                    key = key.substring(1);
                }
                while (key.endsWith("`")) {
                    key = key.substring(0, key.length() - 1);
                }
                key = key.strip().toLowerCase();
                if (!key.isEmpty() && !hay.contains(key)) {
                    absent.add(item);
                }
            }
            com.fasterxml.jackson.databind.node.ArrayNode keptArr = body.putArray("symptoms");
            kept.forEach(keptArr::add);
            if (!absent.isEmpty()) {
                body.put("details", (details + "\n[artifacts] "
                    + String.join("; ", absent)).strip());
                moved += absent.size();
            }
            dropped += misplaced.size() - absent.size();
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE experience_entry SET body_json = ? WHERE id = ?")) {
                ps.setString(1, body.toString());
                ps.setString(2, e.id());
                ps.executeUpdate();
            }
            // Collision guard (C4b audit F7b): a kept item and a misplaced one
            // can NORMALIZE to the same row ("FooBar" and "foobar" share
            // "foobar") — deleting it would take the kept item's row with it.
            java.util.Set<String> keptNormalized = new java.util.HashSet<>();
            for (String item : kept) {
                keptNormalized.add(H2ExperienceStore.normalize(item));
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM experience_symptom WHERE entry_id = ? AND symptom = ?")) {
                for (String item : misplaced) {
                    String norm = H2ExperienceStore.normalize(item);
                    if (keptNormalized.contains(norm)) {
                        continue;
                    }
                    ps.setString(1, e.id());
                    ps.setString(2, norm);
                    ps.addBatch();
                }
                for (int n : ps.executeBatch()) {
                    rowsDeleted += Math.max(0, n);
                }
            }
        }
        log.info("admission clean (v9): {} misplaced symptom item(s) on {} entr(ies) — "
            + "{} already present in the body (row removed), {} moved into details "
            + "under [artifacts]; {} normalized table row(s) deleted; prose and plain "
            + "words kept; summaries untouched",
            misplacedItems, entriesTouched, dropped, moved, rowsDeleted);
    }

    /**
     * v10 — Sprint 28c, the experience form.
     *
     * <p>An entry becomes an EXPERIENCE rather than a note: <i>situation</i> (the
     * condition under which it applies), <i>principle</i> (today's {@code summary}),
     * <i>outcome</i> ({@code verdict}: worked / failed_avoid / unproven) and
     * <i>provenance</i> as a FIELD rather than as content.</p>
     *
     * <p><b>The point of this rung is that none of it is a code address.</b> An
     * experience is identified by its own id and described by its own situation, so
     * losing a symbol, a package or an operation cannot make it unreachable — which
     * is the sprint's acceptance sentence: "Experience is experience without any
     * code!" {@code evidence_dead} exists for exactly that case: when optional code
     * provenance stops resolving, the entry is FLAGGED for a human, never retired.</p>
     *
     * <p><b>Additive and entirely nullable, deliberately.</b> A v9 store keeps
     * answering mid-rollout, an old export still imports (its absent columns read as
     * legacy), and {@code form} — null for legacy, 1 for the 28c shape — lets
     * retrieval and curation tell the two corpora apart without guessing. Nothing
     * here is rewritten by this rung; the form transform is a separate,
     * confirm-gated verb, because deriving a situation from stored prose is
     * authorship-adjacent and owes the user a reviewable report first.</p>
     *
     * <p>Heeding v8's lesson (see {@link #migrateToV8}): this is a NEW rung, not an
     * edit to a released one, so it reaches installed stores and not only fresh
     * ones.</p>
     *
     * <p>{@code situation} is VARCHAR(4096), not the 1024 first drafted, and the
     * size is measured rather than chosen: the corpus analysis measured the
     * applicability text of all 187 pattern READMEs at median 339 characters but max
     * 3,314 ({@code abstract-document}), with four modules over 1024. A column that
     * silently truncated a condition would produce entries that match the wrong
     * situations — worse than one that is a little wide.</p>
     *
     * <p><b>DIVERGENCE FROM THE ABANDONED BRANCH, stated so a table-set comparison
     * is not a surprise.</b> An earlier, unreleased v10 on the abandoned branch
     * {@code 784a43d} also created {@code experience_snippet}, {@code
     * experience_embodiment} and {@code advice_event}, and three further columns
     * ({@code verdict_version}, {@code capability}, {@code situation_scope}). None of
     * that is created here:
     * frozen snippets, embodiment links and the advice journal are out of this
     * sprint's scope, {@code verdict_version} existed only to bind a verdict to a
     * snippet version, and {@code capability} only to carry a catalogue label this
     * sprint does not assign. Shipping schema for excluded work is how dead columns
     * are born. A store that was opened by one of those unreleased builds already
     * reports version 10 and therefore SKIPS this rung entirely: it keeps the extra
     * tables as inert leftovers, and the code here never reads them.</p>
     */
    private static void migrateToV10(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS situation VARCHAR(4096)");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS verdict VARCHAR(16)");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS provenance_kind VARCHAR(32)");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS form INT");
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS evidence_dead BOOLEAN");
        }
    }

    /**
     * v11 — Sprint 28c D13, one vector per FIELD instead of one per entry.
     *
     * <p>Retrieval learns to weigh <i>where</i> a question matched. Until now an
     * entry was reduced to a single vector over situation + summary + details
     * concatenated, so a question that paraphrased an entry's SITUATION almost
     * verbatim scored no differently from one that brushed its body — the three
     * fields were averaged into each other before anything could tell them
     * apart. These three columns hold the same entry embedded per field, and
     * {@link RelevanceMerge} weighs them.</p>
     *
     * <p><b>Three columns, not a per-field row in a side table, and not an
     * identity suffix on one shared column.</b> Separate columns make the three
     * embedding spaces impossible to mix by construction rather than by
     * convention: no code path can write a summary vector where a situation
     * vector is read, because they are different columns. The design addendum
     * sketched a suffixed shared lane; that would have re-created, inside a
     * single column, exactly the mixing {@code EmbedderIdentity} exists to
     * forbid. The artifact is amended to match rather than left to disagree with
     * the code.</p>
     *
     * <p><b>The rung alone fills nothing, which is why the identity is bumped
     * with it.</b> An upgraded v10 row already carries a current-identity vector
     * in {@code embedding}, and the backfill selects on identity — so it would
     * pass over that row forever and the three lanes would stay null on every
     * existing row while only new rows got them.
     * {@code EmbedderIdentity.CURRENT_VERSION} goes to 3 in the same change,
     * which is the mechanism that already exists for "our pipeline now produces
     * different vectors for the same row", and {@code EmbeddingServiceTest} pins
     * the pair so the bump cannot be forgotten.</p>
     *
     * <p>Additive and nullable, like v10: a lane is legitimately absent when the
     * entry has no such field (a legacy row declares no situation) or when the
     * embedder was unavailable at write time. {@link RelevanceMerge} scores an
     * absent lane as zero and does not renormalise, so the absence costs the row
     * rank rather than being papered over.</p>
     */
    private static void migrateToV11(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry "
                + "ADD COLUMN IF NOT EXISTS embedding_situation VARBINARY(8192)");
            s.execute("ALTER TABLE experience_entry "
                + "ADD COLUMN IF NOT EXISTS embedding_summary VARBINARY(8192)");
            s.execute("ALTER TABLE experience_entry "
                + "ADD COLUMN IF NOT EXISTS embedding_details VARBINARY(8192)");
        }
    }

    /**
     * v12 — Sprint 28c D14, what was shown, what was chosen, and what was asked
     * for and not found.
     *
     * <p>Two tables and one column, and the split between them is the design
     * rather than tidiness.</p>
     *
     * <p><b>{@code usage_entry} is a separate table so that ranking cannot read
     * it.</b> D14's rule is that usage decides DELETION and never order — an
     * entry shown a hundred times and chosen never is a deletion candidate, not
     * a demoted one. Held as columns on {@code experience_entry} the counters
     * would sit inside {@code ALL_COLUMNS}, one careless {@code ORDER BY} away
     * from becoming a popularity ranking, and nothing would fail when that
     * happened. In their own table the mistake has to be typed as a join,
     * deliberately. Same reasoning as v11's separate vector columns: make the
     * wrong thing impossible to reach rather than merely discouraged.</p>
     *
     * <p><b>It cascades, because a count against a deleted entry is not a
     * number about anything.</b> A reseed replaces every row and mints new ids;
     * without the cascade each rebuild would leave a full set of orphaned
     * counters behind, invisible and permanent.</p>
     *
     * <p><b>{@code usage_query} deliberately does NOT cascade, and deliberately
     * is not touched by a wipe.</b> It is the demand record — the question asked
     * and whether anything was chosen — and a question that got no answer is the
     * one piece of evidence here that must OUTLIVE the corpus it failed against.
     * Repeatedly-unanswered situations are the writing backlog, and a rebuild
     * that erased them would erase precisely the instruction for what to write
     * next. So it carries no foreign key: it is about the asking, not about any
     * entry.</p>
     *
     * <p>The demand row is keyed by the nomination's own query id rather than by
     * a generated number, because the row is OPENED when candidates are shown
     * and CLOSED when the caller decides — two calls, minutes apart, that have
     * nothing in common but that id. A nomination nobody ever decides simply
     * stays open with {@code chosen} false, which is the truthful reading:
     * demand that was never converted.</p>
     *
     * <p><b>{@code origin_client} is deliberately NOT here.</b> D14 wants it, and
     * it is a property of the entry, so this rung is where it looks like it
     * belongs — but nothing writes it yet, and a column only round-trips if the
     * insert, the export projection, {@code importEntries} and {@code importFrom}
     * all carry it. This sprint has already shipped that gap three times. The
     * column arrives in the change that FILLS it, with its four carriage sites
     * and one test, rather than sitting here as half a contract waiting to be
     * silently dropped by the first backup somebody takes.
     * <b>That change is {@link #migrateToV13}</b> — Harald ruled BUILD on
     * 2026-08-26, and the condition this paragraph set is the one it meets.</p>
     */
    private static void migrateToV12(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS usage_entry ("
                + "entry_id VARCHAR(64) PRIMARY KEY, "
                + "shown BIGINT NOT NULL DEFAULT 0, "
                + "chosen BIGINT NOT NULL DEFAULT 0, "
                + "last_shown TIMESTAMP, "
                + "last_chosen TIMESTAMP, "
                + "CONSTRAINT fk_usage_entry FOREIGN KEY (entry_id) "
                + "REFERENCES experience_entry(id) ON DELETE CASCADE)");
            s.execute("CREATE TABLE IF NOT EXISTS usage_query ("
                + "query_id VARCHAR(64) PRIMARY KEY, "
                + "asked_at TIMESTAMP NOT NULL, "
                + "cue_kind VARCHAR(32), "
                + "question VARCHAR(4096) NOT NULL, "
                + "shown_count INT NOT NULL, "
                + "chosen BOOLEAN NOT NULL)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_usage_query_unanswered "
                + "ON usage_query(chosen, asked_at)");
        }
    }

    /**
     * v13 — {@code origin_client}: which client recorded this entry.
     *
     * <p>D14 wants it and {@link #migrateToV12}'s note refused to carry it
     * there, on the rule that a column only round-trips if every site spelling
     * the row shape carries it — a gap this sprint shipped three times. So the
     * column arrives HERE together with all of them: {@code ALL_COLUMNS},
     * {@code mapRow}/{@code facetsOf}, {@code exportEntries},
     * {@code importEntries} and {@code importFrom} (gated on the orphan's own
     * version), plus its writer (the EventTap stamper) and its reader
     * ({@code stats.by_origin_client}). {@code insert} deliberately does NOT
     * carry it: the stamp is applied post-insert by the tap, because the tool
     * that inserts never sees the session — an INSERT-side value could only
     * ever be a guess.</p>
     *
     * <p>The value is {@code ClientDirectory}'s CLOSED vocabulary
     * ({@code claude_code}, {@code cursor}, …, {@code unknown}) — never the raw
     * client string, so nothing a client puts in its own name can leak into the
     * store. NULL and {@code 'unknown'} are different facts and neither side
     * may collapse them: NULL means <b>nothing ever stamped this row</b>
     * (pre-v13, or a surface with no session); {@code 'unknown'} means the
     * stamper ran and the session's client was not identified.</p>
     */
    private static void migrateToV13(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry"
                + " ADD COLUMN IF NOT EXISTS origin_client VARCHAR(64)");
        }
    }

    /**
     * v14 — {@code experience_tombstone}: sources deliberately removed from THIS store.
     *
     * <p>Measured cause (2026-08-27): the studio's deploy-time auto-seed crawls the
     * default memory roots with {@code sourceUnchanged} as its only brake — and that
     * check asks the STORE. After a deliberate wipe/reseed the store is empty, so
     * every previously-removed source reads as "new" and the whole legacy corpus
     * re-enters on the next deploy (413 rows re-imported on 2026-08-26, one more on
     * 2026-08-27). Curation could not stick, on any machine, for any user.</p>
     *
     * <p>A tombstone is keyed on {@code source_ref} ALONE — no content hash — because
     * it records a decision about the SOURCE ("this file is not part of this store"),
     * not about one version of its content. A hash-keyed tombstone would silently
     * expire the moment the file was edited, re-polluting gradually. Revival is a
     * deliberate act with the same weight as the removal: a reseed of a root that
     * CONTAINS the file ingests it and clears its tombstone.</p>
     *
     * <p>Tombstones are DERIVED, machine-local state — regenerated by each store's own
     * reseed — so export/import deliberately does not carry them; the export carries
     * knowledge, and a second machine's reseed produces its own tombstones from the
     * same substrate.</p>
     */
    private static void migrateToV14(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS experience_tombstone ("
                + "source_ref VARCHAR(1024) PRIMARY KEY, "
                + "reason VARCHAR(1024), "
                + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        }
    }

    /**
     * v15 — {@code cause}: the DIAGNOSIS, first-class.
     *
     * <p>The knowledge triad is situation → complication → solution, and the
     * complication (the cause) had no column: it lived inside summary/details
     * prose, unqueryable. Ruled first-class on 2026-08-27 ("this should not be
     * buried somewhere"). The distinction it carries: a SYMPTOM is the
     * observable (a fast heartbeat), the CAUSE is the diagnosed problem behind
     * it (running / a heart attack / a virus) — one symptom, many causes, and
     * the solution binds to the cause, never to the symptom. A symptom-recall
     * returning several entries is therefore a DIFFERENTIAL, and this column
     * is what discriminates between them.</p>
     *
     * <p>Arrives with its full delivery per the v13 rule: builder + insert +
     * {@code ALL_COLUMNS} + {@code facetsOf} + export + import + orphan import
     * (version-gated) + the record verb and the md ingest as writers + the
     * recall render as reader. Population of legacy rows is EDITORIAL work —
     * mechanically splitting a cause out of summary prose would invent
     * sentences, which the form migration already refused once.</p>
     */
    private static void migrateToV15(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry"
                + " ADD COLUMN IF NOT EXISTS cause VARCHAR(2048)");
        }
    }

    private static void writeVersion(Connection conn, int version) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS schema_version (version INT NOT NULL)");
            s.execute("DELETE FROM schema_version");
            s.execute("INSERT INTO schema_version VALUES (" + version + ")");
        }
    }

    /**
     * v16 — {@code usage_query.decided_at}: WHETHER a disposition ever arrived,
     * separately from what it contained.
     *
     * <h2>The defect this closes, which the ledger's own javadoc defends</h2>
     *
     * <p>{@code chosen} is one BOOLEAN carrying a THREE-valued fact.
     * {@code nominated} opens a row with {@code chosen = FALSE};
     * {@code decided} sets {@code chosen = !ids.isEmpty()}, which is also FALSE
     * when the caller judged the candidates and kept none. So <i>never
     * answered</i> and <i>answered with none</i> are the same value, and nothing
     * downstream can tell them apart.</p>
     *
     * <p>{@code UsageLedger#decided}'s own note calls that deliberate — <i>"an
     * honest absence and an unanswered question are the same fact from the
     * backlog's point of view"</i> — and it is right about the WRITING BACKLOG,
     * where a question with nothing that applied is demand either way. It is
     * false about the DELETION LIST, which a human deletes rows from: an entry
     * shown five times and never chosen means either <i>they judged it and did
     * not take it</i> or <i>nobody was ever asked</i>, and those are opposite
     * instructions. Presenting the second as the first tells a reader nobody
     * wanted a row when nobody was consulted about it.</p>
     *
     * <h2>The backfill is deliberately one-sided, and that is the honest side</h2>
     *
     * <p>A pre-v16 row with {@code chosen = TRUE} was necessarily dispositioned —
     * only {@code decided} can set it — so it is stamped, with {@code asked_at}
     * standing in for a time the old schema never recorded. A row with
     * {@code chosen = FALSE} is exactly the ambiguous case, and it is left NULL:
     * counted as UN-OBSERVED rather than guessed either way. That under-claims
     * observation instead of over-claiming it, which is the direction the whole
     * deliverable exists to enforce — a figure may say less than the truth, never
     * more.</p>
     */
    private static void migrateToV16(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE usage_query "
                + "ADD COLUMN IF NOT EXISTS decided_at TIMESTAMP");
            // Stamped only where the old value PROVES a disposition arrived.
            s.execute("UPDATE usage_query SET decided_at = asked_at "
                + "WHERE chosen = TRUE AND decided_at IS NULL");
            s.execute("CREATE INDEX IF NOT EXISTS idx_usage_query_undecided "
                + "ON usage_query(decided_at)");
        }
    }

    /**
     * v17 — the catalogue rows an EXISTING store already holds become {@code accepted}.
     *
     * <h2>Why the seeder alone could not do it, found by the C3 architect watch</h2>
     *
     * <p>E5 changed one literal in {@code CatalogueManifest.entryFor} so a seeded pattern
     * is written {@code accepted} rather than {@code candidate}. That is correct and it
     * reaches only a store that has never been seeded.</p>
     *
     * <p>{@link CatalogueSeeder} skips a row whose content hash is unchanged
     * ({@code sourceUnchanged(ref, hash) -> continue}), and the hash is taken over the
     * MANIFEST ROW'S OWN JSON. Status is not in that JSON — it is a derivation decision
     * made in Java, downstream of the hash. So no row's hash moved, every one of the 187
     * took the skip branch, and the store the deliverable was MEASURED on (189 of 189
     * awaiting review) would have kept every one of them.</p>
     *
     * <p><b>The general shape, worth more than this instance:</b> staleness was delegated
     * to a hash over the SOURCE, while the row actually written is source PLUS decisions
     * the hash cannot see. Any future change to {@code entryFor} has the same problem, and
     * the same silence — the seeder reports the rows as unchanged, which is true of their
     * input and false of their output.</p>
     *
     * <h2>Scoped by provenance, not by source ref</h2>
     *
     * <p>{@code provenance_kind} is what marks a row as somebody else's, it is set by the
     * one reader every origin is parsed through, and it does not depend on how an origin
     * spells its addresses. A prefix match on {@code source_ref} would have to enumerate
     * the registered origins here, which is a second copy of {@code CatalogueSources}.</p>
     *
     * <p>Only {@code candidate} rows are touched: a row a human genuinely promoted or
     * rejected is theirs, and this migration is not entitled to overwrite that.</p>
     */
    private static void migrateToV17(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE experience_entry SET status = 'accepted' "
                    + "WHERE provenance_kind = ? AND status = 'candidate'")) {
            ps.setString(1, CatalogueManifest.PROVENANCE);
            int moved = ps.executeUpdate();
            if (moved > 0) {
                log.info("Catalogue: {} borrowed pattern(s) left the review queue —"
                    + " status is a work queue and they were never awaiting a ruling", moved);
            }
        }
    }

    /**
     * v18 — {@code experience_entry.lane}: which LIFECYCLE a row lives under.
     *
     * <h2>The mapping is not expressed in SQL, and that is the design</h2>
     *
     * <p>A {@code CASE WHEN type = …} in a statement string would be a SECOND copy of
     * {@link KnowledgeLane#of} — the classification this stage exists to give one owner —
     * and a copy held as text is one no compiler, rename or reference search can reach.
     * This codebase has paid for that shape repeatedly. So the rung asks the store which
     * {@code (type, provenance_kind)} pairs actually EXIST and puts each one through the
     * Java mapping every writer also calls: the migration and the insert path cannot
     * disagree, because there is only one of them.</p>
     *
     * <p>The loop is per DISTINCT pair rather than per row — bounded by the number of
     * types, not by the size of the store.</p>
     *
     * <h2>An unclassified type is left NULL and COUNTED, never defaulted</h2>
     *
     * <p>The stage's clause originally ended "the rest &rarr; experience". A catch-all makes
     * the migration's own test — <i>every row lands in exactly one lane</i> — true whatever
     * the mapping does, which is an assertion that cannot fail; this sprint has refused that
     * shape at three checkpoints. A type nobody classified is an unanswered question, so the
     * column stays NULL, the count is logged at WARN with the type names, and
     * {@code LaneMigrationTest} asserts the mapping PER TYPE so a new one turns it red.</p>
     *
     * <p>NULL rather than a thrown refusal because {@code record} accepts open-ended types:
     * throwing here would make an upgrade refuse to OPEN a database over a type someone
     * invented, which is a worse failure than a visible gap. {@code WHERE lane IS NULL} is
     * the query that finds them.</p>
     *
     * <p>Measured on the live store the day this was written: 384 rows over five types —
     * {@code reference} 190, {@code lesson} 133, {@code domain_fact} 49,
     * {@code failure_mode} 8, {@code api_contract} 4 — and the ruling that sent
     * {@code api_contract} and the one non-catalogue {@code reference} to {@code domain}
     * was taken by READING those five rows, not by defaulting them.</p>
     */
    private static void migrateToV18(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS lane VARCHAR(16)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_experience_lane "
                + "ON experience_entry(lane)");
        }
        stampLanes(conn);
    }

    private static void stampLanes(Connection conn) throws SQLException {
        List<String[]> pairs = new ArrayList<>();
        try (Statement s = conn.createStatement();
                ResultSet rs = s.executeQuery(
                    "SELECT DISTINCT type, provenance_kind FROM experience_entry")) {
            while (rs.next()) {
                pairs.add(new String[] { rs.getString(1), rs.getString(2) });
            }
        }
        Map<String, Integer> stamped = new LinkedHashMap<>();
        Set<String> unclassified = new LinkedHashSet<>();
        for (String[] pair : pairs) {
            String lane = KnowledgeLane.wireOf(pair[0], pair[1]);
            if (lane == null) {
                unclassified.add(String.valueOf(pair[0]));
                continue;
            }
            // type is non-null here: a null type is unclassified and took the branch above.
            String provenanceClause =
                pair[1] == null ? "provenance_kind IS NULL" : "provenance_kind = ?";
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE experience_entry SET lane = ? "
                        + "WHERE (lane IS NULL OR lane <> ?) AND type = ? AND " + provenanceClause)) {
                ps.setString(1, lane);
                ps.setString(2, lane);
                ps.setString(3, pair[0]);
                if (pair[1] != null) {
                    ps.setString(4, pair[1]);
                }
                stamped.merge(lane, ps.executeUpdate(), Integer::sum);
            }
        }
        if (!stamped.isEmpty()) {
            log.info("Lanes: {}", stamped);
        }
        if (!unclassified.isEmpty()) {
            log.warn("Lanes: no ruling covers type(s) {} — those rows have NO lane."
                + " They are not experiences by default; find them with"
                + " SELECT * FROM experience_entry WHERE lane IS NULL", unclassified);
        }
    }

    /**
     * v19 — {@code rule_version} and {@code retired_at}: the rule lifecycle.
     *
     * <h2>Why a rule needs two columns the other lanes do not</h2>
     *
     * <p>Every other lane's row is superseded or corrected in place. A RULE is neither: it
     * is AMENDED, which produces a new version while the old one stays readable as what the
     * rule used to say, and it is RETIRED, which is not a judgement that it was wrong.</p>
     *
     * <p><b>{@code retired_at} is deliberately not a status.</b> The status vocabulary
     * already carries {@code superseded} (a newer version replaced it) and {@code rejected}
     * (it was judged wrong), and a retired rule is NEITHER — it was right, nothing replaced
     * it, and it stopped applying. It therefore keeps its status, which is what keeps it
     * readable, and records the DATE: "this applied until…" is the fact a reader of a
     * retired rule actually wants, and a boolean would answer a poorer question.</p>
     *
     * <p><b>There is no backfill, and that is a statement rather than an omission.</b> No row
     * predating this rung is a rule — the type did not exist — so every existing row's
     * {@code rule_version} is legitimately NULL. A backfill writing 1 everywhere would claim
     * every entry in the store is a first-version rule.</p>
     */
    /**
     * v20 — {@code usage_query.surface}: WHICH surface opened a demand row.
     *
     * <p>The writing backlog is what the corpus was asked for and could not answer.
     * Grouping it by the surface that asked turns one number into an answerable question:
     * is the gap in what agents type, or in what a hook fires on?</p>
     *
     * <p><b>MEASURED BEFORE BUILDING, and it BOUNDS what this column can mean today:</b>
     * {@code UsageLedger.nominated} has exactly ONE caller — the {@code nominate} verb — so
     * only the anchorless path opens a demand row at all, and {@code recall} records nothing
     * here. The column therefore carries one value until that changes, and the sweep SAYS SO
     * rather than rendering five empty groups that would read as "nobody asked from there"
     * when the truth is "that surface never records".</p>
     *
     * <p>No backfill: a pre-v20 row's surface is genuinely unknown, and stamping today's one
     * writer across history would invent a fact about rows nobody recorded it for.</p>
     */
    private static void migrateToV20(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE usage_query ADD COLUMN IF NOT EXISTS surface VARCHAR(32)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_usage_query_surface "
                + "ON usage_query(surface)");
        }
    }

    /**
     * v21 — WHEN A REVIEW HAPPENED, which nothing recorded.
     *
     * <p>The {@code reviewed:} frontmatter stamp has existed since 28c and was read at
     * ingest, used as the reseed's gate ({@code ExperienceMaintenance:328}), and then
     * DISCARDED. So no row could say whether anybody had checked it, and the export half
     * of the story folder could not write the stamp back without inventing a date —
     * which {@code docs/story-template.md} names as forging the one field the gate
     * trusts.</p>
     *
     * <p>NULL is the honest default and it MEANS something: nobody reviewed this row.
     * Every pre-v21 row keeps it, and exports no {@code reviewed:} line — rather than a
     * backfilled timestamp that would claim a review nobody performed.</p>
     */
    private static void migrateToV21(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry "
                + "ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMP");
        }
    }

    private static void migrateToV19(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("ALTER TABLE experience_entry ADD COLUMN IF NOT EXISTS rule_version INT");
            s.execute("ALTER TABLE experience_entry "
                + "ADD COLUMN IF NOT EXISTS retired_at TIMESTAMP");
            // Read by the recall filter, which excludes a retired rule from live guidance.
            s.execute("CREATE INDEX IF NOT EXISTS idx_experience_retired "
                + "ON experience_entry(retired_at)");
        }
    }

    /**
     * v22 — {@code described_unit}: which source units have been described, and at what text.
     *
     * <p>Sprint 28f Stage 7 deliverable 3. Describing a codebase is not one act: it is a queue
     * walked over many sessions by an agent with a token budget, and the only thing that makes
     * it resumable is a record of what has already been done. Without one every run starts at
     * the first file, which is the shape that turns a bounded job into an unbounded one.</p>
     *
     * <h2>The hash is the whole point of the row, not bookkeeping beside it</h2>
     *
     * <p>A unit that has been described and then EDITED is not described any more — the jobs
     * derived from it are about text that has changed. Keying the row on the unit alone would
     * answer "done" forever; keying it on the unit AND the content hash lets the same query
     * answer both questions at once: a unit is outstanding when it has no row, or when the row
     * disagrees with the file in front of you. A changed hash therefore re-queues by
     * construction rather than by a sweep somebody has to remember to run.</p>
     *
     * <h2>Why this table is NOT called {@code catalogue_progress}</h2>
     *
     * <p>The plan names it that, and the word is already taken on this very store: five
     * {@code Catalogue*} classes, a {@code CATALOGUE_TYPE}, a {@code provenance_kind} of
     * {@code catalogue} and a {@code catalogueBlock} in the tool's own {@code stats} response
     * all mean the IMPORTED PATTERN CATALOGUE — somebody else's designs, seeded as
     * {@code reference} rows. This table is about describing OUR code. Two unrelated meanings
     * of one word on one store is the defect this sprint has already paid for twice by name,
     * and {@code stats} would have carried two catalogue sections meaning different things.
     * A DECLARED DEVIATION from the plan's naming, recorded there; the columns are the plan's
     * unchanged.</p>
     *
     * <p>No foreign key and no cascade: this records what an AGENT did, not what a row is. The
     * described jobs and areas can be deleted, re-derived or wiped, and the record of which
     * units were walked must survive that — a wipe that silently re-queued the whole workspace
     * would turn a bounded resume into a full re-run with nothing saying why.</p>
     */
    private static void migrateToV22(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS described_unit ("
                + "unit VARCHAR(1024) PRIMARY KEY, "
                + "content_hash VARCHAR(64) NOT NULL, "
                + "bundle VARCHAR(256), "
                + "done_at TIMESTAMP NOT NULL)");
            // Read by the coverage report, which groups what is described by bundle.
            s.execute("CREATE INDEX IF NOT EXISTS idx_described_unit_bundle "
                + "ON described_unit(bundle)");
        }
    }

    /**
     * v24 — the patterns lane, and the two event types a lane could not reach (Sprint 28g S22).
     *
     * <p>The catalogue's patterns were filed in the experience lane on a ruling that a borrowed
     * pattern is somebody else's experience. He ruled otherwise on 2026-10-17 — <i>"for design in
     * the patterns lane"</i> — so every row {@link KnowledgeLane#of} now answers
     * {@code patterns} for is re-stamped, and so are {@code hazard} and {@code seat_run} rows,
     * which no ruling covered and which therefore had no lane at all.</p>
     *
     * <p>It is the same stamp the lane's first migration made, run again over today's ruling:
     * one mapping owns "which lane is this row" and a second copy of it in SQL would be the
     * answer that went stale the next time the ruling moved. A row already in its lane is not
     * touched.</p>
     */
    private static void migrateToV24(Connection conn) throws SQLException {
        stampLanes(conn);
    }

    /**
     * v23 — {@code worked_package}: which packages somebody has actually been working in.
     *
     * <p>Sprint 28g D31, <i>coverage follows use</i>. The cataloguer's queue is the workspace in
     * file order, which is a route nobody's attention actually takes: the package a person opened
     * this morning and the package nobody has touched in a year are the same row to it. This
     * table is the other input — where the work has been — so the next batch can start there.</p>
     *
     * <h2>It records the USE and not the verdict, which is the whole design</h2>
     *
     * <p>The obvious column is a flag meaning "worked in and still undescribed", and it would be
     * wrong within a day: the moment somebody describes that package the flag is stale, and
     * nothing in the describing path knows to clear it. So the row holds only what was OBSERVED
     * — this package was opened, this many times, most recently then — and whether it still
     * NEEDS describing is derived at read time against the described rows, which cannot go
     * stale because it is not stored. A fact with a derived verdict beside it, rather than a
     * verdict stored as a fact.</p>
     *
     * <h2>Why a count and a timestamp rather than one or the other</h2>
     *
     * <p>They answer different questions and the queue wants both: {@code times} says how much
     * of somebody's attention a package has had, {@code last_seen} says whether that attention
     * is current. A package opened forty times last spring and a package opened twice this
     * morning are both interesting and are not the same kind of interesting, and a single column
     * would have to pick one and silently lose the other.</p>
     *
     * <p>No foreign key, for {@code described_unit}'s reason one table up: this records what a
     * PERSON did, and it must survive the store's knowledge being re-derived or wiped.</p>
     */
    private static void migrateToV23(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS worked_package ("
                + "package VARCHAR(512) PRIMARY KEY, "
                + "times BIGINT NOT NULL, "
                + "last_seen TIMESTAMP NOT NULL)");
            // The queue reads this ordered by recency, which is the only query there is.
            s.execute("CREATE INDEX IF NOT EXISTS idx_worked_package_last_seen "
                + "ON worked_package(last_seen)");
        }
    }

    /**
     * v25 (Sprint 28g S21): the transcript lane — what was said in the discussion, kept so that a
     * compaction forgets nothing.
     *
     * <p>Two tables of its own, deliberately NOT columns on {@code experience_entry}: every verb
     * that walks that table (export, import, review, prune, describe, wipe and import) would
     * otherwise need a "leave the transcript alone" filter, and the lane has to be removable as a
     * whole and never leave the machine. {@code transcript_turn} holds one compressed row per
     * turn; {@code transcript_term} maps each word of a turn to the turn, so a search is an index
     * lookup in the database and not a scan held in memory.</p>
     *
     * <p>No foreign key, and no size cap: the lane is append-only and compressed. {@code
     * (session_id, turn_key)} is unique, the key being the client's own id for the record that
     * opened the turn, so that capturing a turn twice, once at its end and again in the catch-up
     * before a compaction, stores it once. {@code turn_no} is the turn's number within its
     * session, assigned by the store in the order turns first arrive, and is what a quote's
     * pointer shows.</p>
     */
    private static void migrateToV25(Connection conn) throws SQLException {
        try (Statement s = conn.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS transcript_turn ("
                + "id IDENTITY PRIMARY KEY, "
                + "session_id VARCHAR(80) NOT NULL, "
                + "turn_key VARCHAR(120) NOT NULL, "
                + "turn_no INT NOT NULL, "
                + "ts TIMESTAMP NOT NULL, "
                + "client VARCHAR(40), "
                + "kind VARCHAR(16) NOT NULL, "
                + "chars INT NOT NULL, "
                + "body BLOB NOT NULL, "
                + "workspace_id VARCHAR(256), "
                + "UNIQUE (session_id, turn_key))");
            s.execute("CREATE INDEX IF NOT EXISTS idx_transcript_turn_ts ON transcript_turn(ts)");
            s.execute("CREATE TABLE IF NOT EXISTS transcript_term ("
                + "term VARCHAR(48) NOT NULL, "
                + "turn_id BIGINT NOT NULL, "
                + "PRIMARY KEY (term, turn_id))");
            s.execute("CREATE INDEX IF NOT EXISTS idx_transcript_term_turn "
                + "ON transcript_term(turn_id)");
            createHisTerms(s);
            addSessionName(s);
        }
    }

    /**
     * The name a program gave its own session (28hb-228), kept on the rows of the turns it came with; null where none was sent. Safe to run
     * again, and run by the transcript lane when it opens a store whose version 25 was written before this column existed: the column is
     * nullable, so a resident that does not know it still writes its rows, and the schema version stays 25 (raising it would make every
     * other resident on a shared store refuse the store, {@link #migrate}).
     */
    static void addSessionName(Statement s) throws SQLException {
        s.execute("ALTER TABLE transcript_turn ADD COLUMN IF NOT EXISTS session_name VARCHAR(200)");
    }

    /**
     * The postings of the words HE typed, apart from the postings of every word of a turn. A quote
     * attributed to him is checked against these, so the speaker is decided inside the database
     * before any cut. Safe to run again: the transcript lane creates it when it opens a store
     * whose version 25 was written before this table existed.
     */
    static void createHisTerms(Statement s) throws SQLException {
        s.execute("CREATE TABLE IF NOT EXISTS transcript_his_term ("
            + "term VARCHAR(48) NOT NULL, "
            + "turn_id BIGINT NOT NULL, "
            + "PRIMARY KEY (term, turn_id))");
        s.execute("CREATE INDEX IF NOT EXISTS idx_transcript_his_term_turn "
            + "ON transcript_his_term(turn_id)");
    }
}
