package org.jawata.mcp.learn;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.jawata.mcp.learn.PlanLedger.Advance;
import org.jawata.mcp.learn.PlanLedger.Entry;
import org.jawata.mcp.learn.PlanMarks.Reserved;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.ReleaseChoice;
import org.jawata.mcp.learn.ProjectRecord.ReleaseStage;
import org.jawata.mcp.learn.ProjectRecord.Removal;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.ToDo;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class PlanRecordFile {
    /** Where the entered sprint plans are kept, or null for a ledger that keeps its plans in memory only. */
    private Path planFile;

    public PlanRecordFile() {
    }

    Path getPlanFile() {
        return planFile;
    }

    void setPlanFile(Path planFile) {
        this.planFile = planFile;
    }

    /** The one file that holds the whole project record, or null while this file keeps no record. */
    private Path controlFile;

    /** The record that {@link #controlFile} holds. */
    private ProjectRecord record;

    /**
     * The format of the record's file as this engine writes it; the file says it under {@code format}. A file without that key is of format 1,
     * the shape engine 4.6.41 and the engines before it wrote, which called a sprint's six document steps {@code phases}.
     */
    static final int FORMAT = 2;

    /** Why the record's file is not written to, in words for the person; null while it is written as usual. */
    private String refusal;

    /**
     * Why no command changes the record now and nothing is written to its file: the file found was written by a newer engine, whose shape this
     * one cannot read whole, so a write would lose what it did not read.
     *
     * @return the sentence for the person, or null when nothing stands in the way
     */
    String refusal() {
        return refusal;
    }

    /**
     * Makes {@code file} the one file of {@code kept}: what it holds is restored into the record first, and from then on every change to the
     * record and every save of the ledger's plans writes it whole.
     */
    void keepRecord(ProjectRecord kept, Path file) {
        restoreRecord(kept, file);
        this.controlFile = file;
        this.record = kept;
        saveRecord(kept);
    }

    /**
     * Why {@code file} cannot be taken as a record's file, asked before a record is moved onto it: it cannot be read, or a newer jawata wrote
     * it. The file is read into a record of its own that is thrown away, so nothing of it reaches a record in use, and it is neither changed
     * nor moved aside.
     *
     * @param file the record file of the folder he names
     * @return the sentence for the person; empty when the file can be taken, and when there is no such file
     */
    static java.util.Optional<String> whyNotReadable(Path file) {
        if (!Files.isRegularFile(file)) {
            return java.util.Optional.empty();
        }
        PlanLedger ofItsOwn = new PlanLedger();
        PlanRecordFile reader = ofItsOwn.getPlanRecordFile();
        try {
            reader.read(new ProjectRecord(ofItsOwn, reader), file);
        } catch (IOException | RuntimeException unreadable) {
            String why = unreadable.getMessage() == null ? unreadable.toString() : unreadable.getMessage().lines().findFirst().orElse("");
            return java.util.Optional.of(file + " cannot be read as a project record (" + why + "). Nothing in the file is changed");
        }
        return java.util.Optional.ofNullable(reader.refusal());
    }

    /**
     * Moves the record onto {@code file}, the record file of the plans folder he names (his command {@code use_plans_folder}). When the file
     * exists it wins: what the record and its ledger hold is forgotten and the file's content is restored in its place, so what was held stays
     * behind in the file the record had. When it does not exist the record is written there as it stands. From then on {@code file} is the
     * record's one file; the file it had is not written again, neither while the new one is read nor afterwards, and the plan file of the
     * engine's own folder, when the ledger had one, is no longer written either. The caller has asked {@link #whyNotReadable} before.
     */
    void moveRecord(ProjectRecord kept, Path file) {
        this.controlFile = null;
        setPlanFile(null);
        if (Files.isRegularFile(file)) {
            synchronized (kept.ledger()) {
                kept.ledger().plans.clear();
            }
            kept.forgetWhatWasRestored();
        }
        keepRecord(kept, file);
    }

    /** Writes the record's file after a change of the record; nothing when this file keeps no record, or another one. */
    void saveRecord(ProjectRecord changed) {
        if (controlFile == null || record != changed) {
            return;
        }
        ObjectNode shape = shapeOf(changed);
        changed.holdShape(shape);
        writeRecord(shape, changed.ledger());
    }

    /**
     * The SHA-256 (hex) of the record's file as saved, without its {@code history} key and as compact json: the file cannot hold the hash of
     * itself, so a history entry carries the hash of the file as it was saved after the change, and the history is written after it. The empty
     * string when this file keeps no record or nothing was saved yet.
     */
    String hashOfSavedFile() {
        Path saved = controlFile;
        if (saved == null || !Files.isRegularFile(saved)) {
            return "";
        }
        try {
            JsonNode root = PlanLedger.JSON.readTree(Files.readAllBytes(saved));
            ((ObjectNode) root).remove("history");
            return sha256Hex(PlanLedger.JSON.writeValueAsBytes(root));
        } catch (IOException | RuntimeException unreadable) {
            PlanLedger.LOG.warn("the saved project record {} could not be hashed: {}", saved, unreadable.toString());
            return "";
        }
    }

    /** The SHA-256 of {@code content} as 64 lower-case hex characters. */
    static String sha256Hex(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every Java platform has SHA-256", impossible);
        }
    }

    /** Writes the record's file after a change of a plan, beside the sprints as the record last held them. */
    private void saveFromLedger(PlanLedger ledger) {
        if (controlFile == null || record == null) {
            return;
        }
        ObjectNode shape = record.shape();
        writeRecord(shape == null ? PlanLedger.JSON.createObjectNode() : shape, ledger);
        record.planChanged();
    }

    /**
     * Writes the sprints and the ledger's sprint plans as one document with its keys in sorted order. The ledger is locked before this file, as
     * the record locks it, so a plan's save and a record's save cannot wait for each other.
     */
    private void writeRecord(ObjectNode shape, PlanLedger ledger) {
        if (refusal != null) {
            return;
        }
        synchronized (ledger) {
            synchronized (this) {
                try {
                    ObjectNode document = shape.deepCopy();
                    putPlans(ledger, document);
                    writeAtomically(controlFile, (ObjectNode) sortedKeys(document));
                } catch (IOException | RuntimeException failed) {
                    PlanLedger.LOG.warn("the project record could not be written to {}: {}", controlFile, failed.toString());
                }
            }
        }
    }

    private static JsonNode sortedKeys(JsonNode node) {
        if (node.isObject()) {
            Map<String, JsonNode> ordered = new TreeMap<>();
            node.fields().forEachRemaining(field -> ordered.put(field.getKey(), sortedKeys(field.getValue())));
            ObjectNode sorted = PlanLedger.JSON.createObjectNode();
            ordered.forEach(sorted::set);
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode copy = PlanLedger.JSON.createArrayNode();
            node.forEach(item -> copy.add(sortedKeys(item)));
            return copy;
        }
        return node;
    }

    /** The sprints of the record as a json tree: phases, stages in order with their decisions and attached plans, release stages, removals. */
    private ObjectNode shapeOf(ProjectRecord shaped) {
        ObjectNode shape = PlanLedger.JSON.createObjectNode();
        shape.put("format", FORMAT);
        ArrayNode sprints = shape.putArray("sprints");
        for (Sprint sprint : shaped.sprints()) {
            ObjectNode stored = sprints.addObject();
            stored.put("name", sprint.name());
            stored.put("standing", sprint.standing().name());
            stored.putObject("documents").put("raw", sprint.documents().raw()).put("brainstorm", sprint.documents().brainstorm())
                .put("spec", sprint.documents().spec()).put("plan", sprint.documents().plan()).put("design", sprint.documents().design());
            stored.put("cutFrom", sprint.cutFrom());
            if (!sprint.deliverables().isEmpty()) {
                ArrayNode deliverables = stored.putArray("deliverables");
                sprint.deliverables().forEach(deliverables::add);
            }
            if (!sprint.phases().isEmpty()) {
                // "phases" is the person's word: the slices the sprint's stages are cut into. The six document steps lie under documentSteps.
                ArrayNode hisPhases = stored.putArray("phases");
                for (ProjectRecord.Phase cut : sprint.phases()) {
                    ObjectNode storedCut = hisPhases.addObject().put("name", cut.name()).put("planDocument", cut.planDocument());
                    if (cut.approved() != null) {
                        storedCut.putObject("approved").put("sha256", cut.approved().sha256()).put("at", cut.approved().at().toString());
                    }
                }
            }
            ObjectNode phases = stored.putObject("documentSteps");
            for (ProjectRecord.DocumentStep phase : ProjectRecord.DocumentStep.values()) {
                DocumentStepEntry entry = sprint.documentStep(phase);
                ObjectNode storedPhase = phases.putObject(phase.name());
                storedPhase.put("document", entry.document()).put("state", entry.state().name());
                if (entry.signed() != null) {
                    storedPhase.putObject("signed").put("sha256", entry.signed().sha256()).put("at", entry.signed().at().toString());
                }
            }
            ArrayNode stages = stored.putArray("stages");
            for (ProjectRecord.Stage stage : sprint.stages()) {
                ObjectNode storedStage = stages.addObject();
                storedStage.put("id", stage.id());
                storedStage.put("title", stage.title());
                storedStage.put("origin", stage.origin());
                storedStage.put("checkpoint", stage.checkpoint());
                storedStage.put("order", stage.order());
                if (!stage.phase().isEmpty()) {
                    storedStage.put("phase", stage.phase());
                }
                storedStage.put("releaseAdvice", stage.releaseAdvice());
                if (!stage.releaseReason().isEmpty()) {
                    storedStage.put("releaseReason", stage.releaseReason());
                }
                if (!stage.repositories().isEmpty()) {
                    ArrayNode named = storedStage.putArray("repositories");
                    stage.repositories().forEach(named::add);
                }
                stage.releaseChoice().ifPresent(choice -> storedStage.putObject("releaseChoice")
                    .put("release", choice.release()).put("at", choice.at().toString()));
                ObjectNode toDo = storedStage.putObject("toDo");
                toDo.put("marked", stage.toDo().marked());
                if (stage.toDo().at() != null) {
                    toDo.put("at", stage.toDo().at().toString());
                }
                ArrayNode plans = storedStage.putArray("plans");
                for (PlanId plan : shaped.plansUnder(sprint.name(), stage.id())) {
                    plans.add(plan.value());
                }
            }
            ArrayNode release = stored.putArray("releaseStages");
            for (ReleaseStage row : sprint.releaseStages()) {
                release.add(row.stageId());
            }
            ArrayNode removed = stored.putArray("removed");
            for (Removal removal : sprint.removed()) {
                removed.addObject().put("stageId", removal.stageId()).put("at", removal.at().toString());
            }
            ArrayNode audits = stored.putArray("audits");
            for (Audit audit : sprint.audits()) {
                ObjectNode storedAudit = audits.addObject();
                storedAudit.put("id", audit.id()).put("gate", audit.gate().name()).put("checkpoint", audit.checkpoint()).put("round", audit.round());
                storedAudit.put("verdict", audit.verdict().name()).put("baselineSha", audit.baselineSha()).put("auditedSha", audit.auditedSha());
                storedAudit.put("at", audit.at().toString());
                ObjectNode source = storedAudit.putObject("source");
                switch (audit.source()) {
                    case Audit.Hired hired -> source.put("kind", "hired").put("hireId", hired.hireId());
                    case Audit.Imported imported -> {
                        source.put("kind", "imported").put("file", imported.file()).put("fileSha", imported.fileSha());
                        if (imported.signedAt() == null) {
                            source.putNull("signedAt");
                        } else {
                            source.put("signedAt", imported.signedAt().toString());
                        }
                    }
                }
            }
            ArrayNode unread = stored.putArray("unread");
            sprint.unread().forEach(unread::add);
            ArrayNode importedSignOffs = stored.putArray("importedSignOffs");
            for (ProjectRecord.ImportedSignOff signOff : sprint.importedSignOffs()) {
                importedSignOffs.addObject().put("documentStep", signOff.step().name()).put("file", signOff.file()).put("fileSha", signOff.fileSha());
            }
            if (!sprint.overrides().isEmpty()) {
                ArrayNode overrides = stored.putArray("overrides");
                for (ProjectRecord.Override given : sprint.overrides()) {
                    overrides.addObject().put("gate", given.step().gate().name()).put("checkpoint", given.step().checkpoint()).put("version", given.version())
                        .put("at", given.at().toString()).put("how", given.how().name()).put("words", given.words());
                }
            }
        }
        List<ProjectRecord.CommandEntry> applied = shaped.history();
        if (!applied.isEmpty()) {
            ArrayNode history = shape.putArray("history");
            for (ProjectRecord.CommandEntry entry : applied) {
                ObjectNode stored = history.addObject();
                stored.put("name", entry.name());
                stored.set("arguments", entry.arguments());
                stored.put("channel", entry.channel());
                stored.put("at", entry.at().toString());
                stored.put("hash", entry.hash());
            }
        }
        // every order under the one key orders (28i R1.1 E5a): the envelope's keys, and for an order to release its detail under release;
        // what the envelope takes from the release order (subject, given, how, state) is written once, in the envelope
        List<Order> given = shaped.orders();
        if (!given.isEmpty()) {
            ArrayNode orders = shape.putArray("orders");
            for (Order order : given) {
                ObjectNode storedOrder = orders.addObject().put("id", order.id()).put("kind", order.kind().name()).put("subject", order.subject())
                    .put("given", order.given().toString()).put("how", order.how().name()).put("state", order.state().name());
                // when an order was handed to its agent is the envelope's own for every kind; an order to release without it is one he gave
                // from the page that the engine has not told its agent yet
                if (order.handedAt() != null) {
                    storedOrder.put("handedAt", order.handedAt().toString());
                }
                ReleaseOrder release = order.release();
                if (release == null) {
                    // an order for work: when it ended and why are its own
                    if (order.endedAt() != null) {
                        storedOrder.put("endedAt", order.endedAt().toString());
                    }
                    if (!order.reason().isEmpty()) {
                        storedOrder.put("reason", order.reason());
                    }
                }
                if (release != null) {
                    ObjectNode detail = storedOrder.putObject("release").put("sprint", release.sprint()).put("stage", release.stage())
                        .put("gateGreenAt", release.gateGreenAt());
                    if (release.usedAt() != null) {
                        detail.put("usedAt", release.usedAt().toString());
                    }
                    if (!release.published().isEmpty()) {
                        ArrayNode done = detail.putArray("published");
                        release.published().forEach(done::add);
                    }
                    if (!release.gateGreen().isEmpty()) {
                        ObjectNode green = detail.putObject("gateGreen");
                        release.gateGreen().forEach(green::put);
                    }
                }
            }
        }
        return shape;
    }

    /** The texts of a stored object by their field names, in order; empty when the node is no object (an old file that never held the entry). */
    private static java.util.Map<String, String> commitsOf(JsonNode object) {
        java.util.Map<String, String> commits = new java.util.LinkedHashMap<>();
        object.fields().forEachRemaining(field -> commits.put(field.getKey(), field.getValue().asText()));
        return commits;
    }

    /**
     * The audits of a stored sprint, in order; none when the node is absent or no array (an old file that never held them). A row with an unknown
     * gate, verdict or source kind fails the read strictly, as an unknown standing does: the caller's catch moves the file aside.
     */
    private static List<Audit> auditsOf(JsonNode array) {
        List<Audit> audits = new ArrayList<>();
        if (!array.isArray()) {
            return audits;
        }
        for (JsonNode row : array) {
            JsonNode source = row.path("source");
            String kind = source.path("kind").asText();
            Audit.Source held = switch (kind) {
                case "hired" -> new Audit.Hired(source.path("hireId").asText(""));
                case "imported" -> new Audit.Imported(source.path("file").asText(""), source.path("fileSha").asText(""),
                    source.path("signedAt").isTextual() ? Instant.parse(source.path("signedAt").asText()) : null);
                default -> throw new IllegalArgumentException("unknown audit source kind '" + kind + "'");
            };
            audits.add(new Audit(row.path("id").asText(""), Audit.Gate.valueOf(row.path("gate").asText()), row.path("checkpoint").asText(""),
                row.path("round").asInt(), Audit.Verdict.valueOf(row.path("verdict").asText()), row.path("baselineSha").asText(""),
                row.path("auditedSha").asText(""), Instant.parse(row.path("at").asText()), held));
        }
        return audits;
    }

    /**
     * The overrides of a stored sprint (28i R1.1 P105), in order; none when the node is absent or no array (a file with no override, which never
     * writes the key). A row with an unknown gate, an unknown how or a time that cannot be parsed fails the read strictly, as an unknown audit gate
     * does: the caller's catch moves the file aside.
     */
    private static List<ProjectRecord.Override> overridesOf(JsonNode array) {
        List<ProjectRecord.Override> overrides = new ArrayList<>();
        if (!array.isArray()) {
            return overrides;
        }
        for (JsonNode row : array) {
            overrides.add(new ProjectRecord.Override(new ProjectRecord.AuditStep(Audit.Gate.valueOf(row.path("gate").asText()), row.path("checkpoint").asText("")),
                row.path("version").asText(""), Instant.parse(row.path("at").asText()), ReleaseOrder.How.valueOf(row.path("how").asText()),
                row.path("words").asText("")));
        }
        return overrides;
    }

    /**
     * The imported sign-offs of a stored sprint, in order; none when the node is absent or no array (an old file that never held them). A row
     * with an unknown phase name fails the read strictly, as an unknown audit gate does: the caller's catch moves the file aside. A row missing
     * its file or its file sha reads that text as empty.
     */
    private static List<ProjectRecord.ImportedSignOff> importedSignOffsOf(JsonNode array) {
        List<ProjectRecord.ImportedSignOff> signOffs = new ArrayList<>();
        if (!array.isArray()) {
            return signOffs;
        }
        for (JsonNode row : array) {
            // format 2 names the step documentStep; a file of format 1 named it phase
            String step = row.has("documentStep") ? row.path("documentStep").asText() : row.path("phase").asText();
            signOffs.add(new ProjectRecord.ImportedSignOff(ProjectRecord.DocumentStep.valueOf(step), row.path("file").asText(""),
                row.path("fileSha").asText("")));
        }
        return signOffs;
    }

    /**
     * The signed version of a stored phase; null when the node is absent or no object (an older file that never held it). A signed object whose
     * {@code at} cannot be read fails the read strictly, as an unknown audit gate does: the caller's catch moves the file aside.
     */
    private static ProjectRecord.DocumentStepEntry.Signed signedOf(JsonNode object) {
        if (!object.isObject()) {
            return null;
        }
        return new ProjectRecord.DocumentStepEntry.Signed(object.path("sha256").asText(""), Instant.parse(object.path("at").asText()));
    }

    /** The texts of a stored array, in order; empty when the node is no array (an old file that never held the entry). */
    private static List<String> textsOf(JsonNode array) {
        List<String> texts = new ArrayList<>();
        for (JsonNode element : array) {
            texts.add(element.asText());
        }
        return texts;
    }

    /**
     * Puts what {@code file} holds into the record: the plans into its ledger, then the sprints with their phases, stages and decisions, then
     * the attachments of the plans. A file that cannot be restored is moved aside under the first free name of {@code .corrupt}, {@code .corrupt.2}, ... (never over an earlier
     * one), and the record starts empty: what was read before the failure is forgotten, and the record's file state says where the file was kept.
     */
    private void restoreRecord(ProjectRecord into, Path file) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            read(into, file);
        } catch (IOException | RuntimeException unrestorable) {
            into.ledger().plans.clear();
            into.forgetWhatWasRestored();
            String suffix = ".corrupt";
            for (int copy = 2; Files.exists(file.resolveSibling(file.getFileName() + suffix)); copy++) {
                suffix = ".corrupt." + copy;
            }
            Path kept = file.resolveSibling(file.getFileName() + suffix);
            String moved = file.getFileName() + " could not be read, kept as " + suffix;
            try {
                Files.move(file, kept);
            } catch (IOException | RuntimeException notMoved) {
                moved = file.getFileName() + " could not be read, not moved aside";
                PlanLedger.LOG.warn("the unrestorable project record {} could not be moved to {}: {}", file, kept, notMoved.toString());
            }
            into.holdFileState(moved);
            PlanLedger.LOG.warn("the project record {} could not be restored, so the record starts empty: {}", file, unrestorable.toString());
        }
    }

    /**
     * Reads what {@code file} holds into the record: the plans into its ledger, then the sprints with their document steps, phases, stages and
     * decisions, the attachments of the plans, the history and the orders. A file of a newer format than this engine's is not read: this file
     * object then holds the refusal and the record's file state says it. The file itself is only read, never changed and never moved.
     *
     * @throws IOException      when the file cannot be read
     * @throws RuntimeException when what it holds is not a record this engine can restore; the record may then hold a part of it
     */
    private void read(ProjectRecord into, Path file) throws IOException {
        JsonNode root = PlanLedger.JSON.readTree(Files.readAllBytes(file));
        int format = root.path("format").asInt(1);
        if (format > FORMAT) {
            refusal = file.getFileName() + " was written by a newer jawata (format " + format + ", this jawata reads up to format " + FORMAT
                + "): update jawata. Nothing in the file is changed";
            into.holdFileState(refusal);
            PlanLedger.LOG.warn("the project record {} is of format {}, newer than this engine's {}: it is not read and not written", file, format, FORMAT);
            return;
        }
        restorePlans(into.ledger(), root);
        List<String[]> attachments = new ArrayList<>();
        for (JsonNode stored : root.path("sprints")) {
            String sprintName = stored.path("name").asText();
            Sprint sprint = into.addSprint(sprintName);
            JsonNode storedDocuments = stored.path("documents");
            sprint.restoreStanding(
                stored.has("standing") ? Sprint.Standing.valueOf(stored.path("standing").asText()) : Sprint.Standing.OPEN,
                new ProjectRecord.Documents(storedDocuments.path("raw").asText(""), storedDocuments.path("brainstorm").asText(""), storedDocuments.path("spec").asText(""),
                    storedDocuments.path("plan").asText(""), storedDocuments.path("design").asText("")),
                stored.path("cutFrom").asText(""));
            for (ProjectRecord.DocumentStep phase : ProjectRecord.DocumentStep.values()) {
                // format 2 keeps the steps under documentSteps; a file of format 1 kept them under phases, as an object of the same shape
                JsonNode entry = (stored.path("documentSteps").isObject() ? stored.path("documentSteps") : stored.path("phases")).path(phase.name());
                if (entry.isObject()) {
                    boolean signed = DocumentStepState.DONE.name().equals(entry.path("state").asText());
                    sprint.setDocumentStep(phase, entry.path("document").asText(), signed ? DocumentStepState.DONE : DocumentStepState.NOT_STARTED);
                    if (signed) {
                        sprint.restoreSigned(phase, signedOf(entry.path("signed")));
                    }
                }
            }
            sprint.restoreDeliverables(textsOf(stored.path("deliverables")));
            // in a file of format 2 "phases" is a list of the person's phases; in a file of format 1 it was the object of the six document steps
            if (stored.path("phases").isArray()) {
                List<ProjectRecord.Phase> cuts = new ArrayList<>();
                for (JsonNode storedCut : stored.path("phases")) {
                    cuts.add(new ProjectRecord.Phase(storedCut.path("name").asText(), storedCut.path("planDocument").asText(""), signedOf(storedCut.path("approved"))));
                }
                sprint.restorePhases(cuts);
            }
            for (JsonNode storedStage : stored.path("stages")) {
                String id = storedStage.path("id").asText();
                String in = storedStage.path("phase").asText("");
                if (!in.isEmpty() && sprint.phaseNamed(in).isEmpty()) {
                    // strict, as an unknown audit gate is: a stage must not be dropped in silence because its phase is not in the file
                    throw new IllegalStateException("stage " + id + " of sprint " + sprintName + " names the phase " + in + ", which the sprint does not have");
                }
                sprint.addStage(id, "", storedStage.path("title").asText(), storedStage.path("origin").asText(),
                    storedStage.path("checkpoint").asText(), storedStage.path("releaseAdvice").asBoolean(), storedStage.path("releaseReason").asText(""),
                    textsOf(storedStage.path("repositories")), storedStage.path("phase").asText(""));
                JsonNode toDo = storedStage.path("toDo");
                JsonNode choice = storedStage.path("releaseChoice");
                sprint.stage(id).ifPresent(held -> held.restoreDecisions(
                    new ToDo(toDo.path("marked").asBoolean(), toDo.has("at") ? Instant.parse(toDo.path("at").asText()) : null),
                    choice.isObject() ? new ReleaseChoice(choice.path("release").asBoolean(), Instant.parse(choice.path("at").asText())) : null));
                for (JsonNode plan : storedStage.path("plans")) {
                    attachments.add(new String[] {sprintName, id, plan.asText()});
                }
            }
            for (JsonNode removal : stored.path("removed")) {
                sprint.restoreRemoval(new Removal(removal.path("stageId").asText(), Instant.parse(removal.path("at").asText())));
            }
            sprint.restoreAudits(auditsOf(stored.path("audits")));
            sprint.holdUnread(stored.path("unread").isArray() ? textsOf(stored.path("unread")) : List.of());
            sprint.holdImportedSignOffs(importedSignOffsOf(stored.path("importedSignOffs")));
            sprint.restoreOverrides(overridesOf(stored.path("overrides")));
        }
        for (String[] attachment : attachments) {
            into.attach(new PlanId(attachment[2]), attachment[0], attachment[1]);
        }
        List<ProjectRecord.CommandEntry> applied = new ArrayList<>();
        for (JsonNode stored : root.path("history")) {
            JsonNode arguments = stored.path("arguments");
            applied.add(new ProjectRecord.CommandEntry(stored.path("name").asText(),
                arguments.isObject() ? (ObjectNode) arguments : PlanLedger.JSON.createObjectNode(), stored.path("channel").asText(),
                Instant.parse(stored.path("at").asText()), stored.path("hash").asText("")));
        }
        into.restoreHistory(applied);
        List<ReleaseOrder> given = new ArrayList<>();
        for (JsonNode stored : root.path("givenOrders")) {
            given.add(new ReleaseOrder(stored.path("sprint").asText(""), stored.path("stage").asText(""), stored.path("releaseStage").asText(""),
                Instant.parse(stored.path("given").asText()), ReleaseOrder.How.valueOf(stored.path("how").asText()),
                ReleaseOrder.State.valueOf(stored.path("state").asText()), stored.path("gateGreenAt").asText(""), textsOf(stored.path("published")),
                commitsOf(stored.path("gateGreen")),
                stored.path("usedAt").asText("").isEmpty() ? null : Instant.parse(stored.path("usedAt").asText())));
        }
        JsonNode held = root.path("releaseOrder");
        if (!root.has("givenOrders") && held.isObject()) {
            given.add(new ReleaseOrder(held.path("releaseStage").asText(""), Instant.parse(held.path("given").asText()),
                ReleaseOrder.How.valueOf(held.path("how").asText()), ReleaseOrder.State.valueOf(held.path("state").asText())));
        }
        if (root.has("orders")) {
            // the one list of orders: an order to release is rebuilt from the envelope's subject, given, how and state and its detail
            List<Order> kept = new ArrayList<>();
            for (JsonNode stored : root.path("orders")) {
                JsonNode detail = stored.path("release");
                Instant handedAt = stored.path("handedAt").asText("").isEmpty() ? null : Instant.parse(stored.path("handedAt").asText());
                if (Order.Kind.valueOf(stored.path("kind").asText()) == Order.Kind.RELEASE) {
                    kept.add(new Order(stored.path("id").asText(), Order.Kind.RELEASE, null, null, null, null, handedAt, null, null,
                        new ReleaseOrder(detail.path("sprint").asText(""),
                        detail.path("stage").asText(""), stored.path("subject").asText(""), Instant.parse(stored.path("given").asText()),
                        ReleaseOrder.How.valueOf(stored.path("how").asText()), ReleaseOrder.State.valueOf(stored.path("state").asText()),
                        detail.path("gateGreenAt").asText(""), textsOf(detail.path("published")), commitsOf(detail.path("gateGreen")),
                        detail.path("usedAt").asText("").isEmpty() ? null : Instant.parse(detail.path("usedAt").asText()))));
                } else {
                    // an order for work keeps its own state, when it was handed on and ended, and why
                    kept.add(new Order(stored.path("id").asText(), Order.Kind.valueOf(stored.path("kind").asText()), stored.path("subject").asText(""),
                        ReleaseOrder.How.valueOf(stored.path("how").asText()), Order.State.valueOf(stored.path("state").asText()),
                        Instant.parse(stored.path("given").asText()),
                        handedAt,
                        stored.path("endedAt").asText("").isEmpty() ? null : Instant.parse(stored.path("endedAt").asText()),
                        stored.path("reason").asText(""), null));
                }
            }
            into.restoreOrders(kept);
        } else {
            // a file of an engine up to 4.6.41: its orders to release, which get their envelopes and ids here
            into.restoreGivenOrders(given);
        }
    }

    /**
     * Writes every entered sprint plan to the plan file, when the ledger has one: a temporary file next to it, moved over it. A write that
     * fails is logged and changes nothing in memory, so the plan stays valid.
     *
     * @param ledger the ledger whose entered sprint plans are written
     */
    void save(PlanLedger ledger) {
        saveFromLedger(ledger);
        if (getPlanFile() == null) {
            return;
        }
        try {
            ObjectNode root = PlanLedger.JSON.createObjectNode();
            putPlans(ledger, root);
            writeAtomically(getPlanFile(), root);
        } catch (IOException | RuntimeException failed) {
            PlanLedger.LOG.warn("the sprint plans could not be written to {}: {}", getPlanFile(), failed.toString());
        }
    }

    private void writeAtomically(Path target, ObjectNode root) throws IOException, JsonProcessingException {
        Path folder = target.toAbsolutePath().getParent();
        if (folder != null) {
            Files.createDirectories(folder);
        }
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temporary, PlanLedger.JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(root));
        try {
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void putPlans(PlanLedger ledger, ObjectNode root) {
        ArrayNode all = root.putArray("plans");
        List<Map.Entry<PlanId, Entry>> bySequence = new ArrayList<>(ledger.plans.entrySet());
        bySequence.sort(Comparator.comparingLong((Map.Entry<PlanId, Entry> plan) -> plan.getValue().sequence)
            .thenComparing(plan -> plan.getKey().value()));
        for (Map.Entry<PlanId, Entry> plan : bySequence) {
            Entry entry = plan.getValue();
            if (entry.marks == null) {
                continue;
            }
            ObjectNode stored = all.addObject();
            stored.put("id", plan.getKey().value());
            stored.put("name", entry.marks.name());
            stored.put("closed", entry.closed);
            stored.put("owner", entry.owner);
            stored.put("sequence", entry.sequence);
            if (!entry.stage.isEmpty()) {
                stored.put("stage", entry.stage);
            }
            stored.put("returns", entry.returns);
            stored.put("returnsAtStep", entry.returnsAtStep);
            ArrayNode steps = stored.putArray("steps");
            for (GatedStep step : entry.steps) {
                ObjectNode storedStep = steps.addObject();
                storedStep.put("title", entry.marks.titles().get(step.index()));
                storedStep.put("tool", step.tool());
                storedStep.set("arguments", step.gateArguments());
                storedStep.set("expect", step.expect());
                storedStep.put("checkpoint", entry.marks.checkpoints().contains(step.index()));
            }
            ArrayNode person = stored.putArray("person");
            for (Reserved reserved : entry.marks.reserved()) {
                person.addObject().put("title", reserved.title()).put("after", reserved.after());
            }
            ArrayNode passed = stored.putArray("passed");
            for (GateOutcome outcome : entry.passed) {
                ObjectNode storedOutcome = passed.addObject();
                storedOutcome.put("tool", outcome.tool());
                storedOutcome.set("arguments", outcome.arguments());
                storedOutcome.put("errorCount", outcome.errorCount());
                storedOutcome.put("succeeded", outcome.succeeded());
            }
        }
    }

    /**
     * Restores the sprint plans the plan file holds into {@code ledger}. Each plan's passed steps are replayed, in order, through
     * {@link PlanLedger#advance} — the check {@link PlanLedger#advanceIfGatePassed} applies — so a restored plan is only where its gates
     * took it, and a replay that is refused fails the load.
     *
     * @param ledger the ledger the stored plans are put into
     */
    void restore(PlanLedger ledger) {
        if (!Files.isRegularFile(getPlanFile())) {
            return;
        }
        JsonNode root;
        try {
            root = PlanLedger.JSON.readTree(Files.readAllBytes(getPlanFile()));
        } catch (IOException unreadable) {
            throw new IllegalStateException("the sprint plan file " + getPlanFile() + " cannot be read", unreadable);
        }
        restorePlans(ledger, root);
    }

    /**
     * Reads the plans of an old plan-ledger.json into {@code ledger} once, and leaves the file as it is: it is never written and never moved,
     * also when it cannot be read, so the old file stays what the engine before this one left.
     *
     * @param ledger the ledger the old plans are put into
     * @param old    the old plan file
     */
    void readOldLedger(PlanLedger ledger, Path old) {
        try {
            restorePlans(ledger, PlanLedger.JSON.readTree(Files.readAllBytes(old)));
        } catch (IOException | RuntimeException unreadable) {
            ledger.plans.clear();
            PlanLedger.LOG.warn("the old sprint plan file {} could not be read, so its plans are not taken over: {}", old, unreadable.toString());
        }
    }

    private void restorePlans(PlanLedger ledger, JsonNode root) {
        for (JsonNode stored : root.path("plans")) {
            List<GatedStep> chain = new ArrayList<>();
            List<String> titles = new ArrayList<>();
            List<Integer> checkpoints = new ArrayList<>();
            for (JsonNode step : stored.path("steps")) {
                if (step.path("checkpoint").asBoolean()) {
                    checkpoints.add(chain.size());
                }
                JsonNode expect = step.path("expect");
                chain.add(new GatedStep(chain.size(), step.path("tool").asText(), step.path("arguments"), expect.isObject() ? expect : null));
                titles.add(step.path("title").asText());
            }
            List<Reserved> reserved = new ArrayList<>();
            for (JsonNode person : stored.path("person")) {
                reserved.add(new Reserved(person.path("title").asText(), person.path("after").asInt()));
            }
            Entry entry = new Entry(List.copyOf(chain));
            entry.marks = new PlanMarks(stored.path("name").asText(), titles, checkpoints, reserved);
            for (JsonNode outcome : stored.path("passed")) {
                JsonNode arguments = outcome.path("arguments");
                GateOutcome replayed = new GateOutcome(outcome.path("tool").asText(), arguments.isObject() ? arguments : null,
                    outcome.path("errorCount").asLong(), outcome.path("succeeded").asBoolean());
                Advance moved = ledger.advance(replayed, entry);
                if (!moved.advanced()) {
                    throw new IllegalStateException("the sprint plan " + stored.path("id").asText() + " cannot be restored: " + moved.refusedBecause());
                }
            }
            entry.closed = stored.path("closed").asBoolean();
            JsonNode storedOwner = stored.path("owner");
            entry.owner = storedOwner.isTextual() ? storedOwner.asText() : "";
            entry.sequence = stored.path("sequence").asLong(0);
            entry.stage = stored.path("stage").asText("");
            entry.returns = stored.path("returns").asInt(0);
            entry.returnsAtStep = stored.path("returnsAtStep").asInt(-1);
            ledger.entered = Math.max(ledger.entered, entry.sequence);
            ledger.plans.put(new PlanId(stored.path("id").asText()), entry);
        }
    }
}