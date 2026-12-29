package org.jawata.mcp.execution;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.SeatBrains.Store;
import org.jawata.spi.host.EngineSettings;

/**
 * The engine's door to the seats for a host's settings screen (Sprint 28k, Amendment 3, D15). The seat files are read and never written: on or
 * off, the brain and the place in the workflow are the three settings of {@link SettingKeys}, laid over what the files say. A proposed
 * change is judged by the engine's own {@link SeatTree}, so a screen can only say what the engine would say.
 */
public final class SeatSettingsService implements SeatSettings {

    private final Supplier<SeatFiles.Listing> source;
    private final EngineSettings settings;
    private final Set<String> codeChangingTools;
    /** Asked each time the service needs to know which agent programs a machine holds; the engine's own asks the machine's {@code PATH}. */
    private final Supplier<BrainRoster> roster;

    private SeatSettingsService(Supplier<SeatFiles.Listing> source, EngineSettings settings, Set<String> codeChangingTools, Supplier<BrainRoster> roster) {
        this.source = source;
        this.settings = settings;
        this.codeChangingTools = Set.copyOf(codeChangingTools);
        this.roster = roster;
    }

    /**
     * The door over a folder of seat files.
     *
     * @param folder            the folder
     * @param settings          where the three settings are read from, per call
     * @param codeChangingTools the engine's tools that change code, which the tree check needs
     * @return the door
     */
    public static SeatSettings overFolder(Path folder, EngineSettings settings, Set<String> codeChangingTools) {
        return overFolder(folder, settings, codeChangingTools, BrainRoster::onThisMachine);
    }

    /**
     * The door over a folder of seat files, with the roster of agent programs it asks handed in: a host or a test that must not look at the
     * machine's own {@code PATH} (which starts each program it finds with {@code --version}) gives a roster over another search path.
     *
     * @param folder            the folder
     * @param settings          where the three settings are read from, per call
     * @param codeChangingTools the engine's tools that change code, which the tree check needs
     * @param roster            asked each time the door needs the programs a machine holds, for its brains, its conversation brains and the test
     *                          of a brain the registry names no program for; {@link BrainRoster#onThisMachine()} gives the engine's own
     * @return the door
     */
    public static SeatSettings overFolder(Path folder, EngineSettings settings, Set<String> codeChangingTools, Supplier<BrainRoster> roster) {
        return new SeatSettingsService(() -> SeatFiles.read(folder), settings, codeChangingTools, roster);
    }

    /**
     * The door for a running engine: the folder {@code jawata.agent.seatsDir} names, as a studio-started engine has, else the seats sealed
     * in the engine's own bundle (Sprint 28k, Amendment 3, M10), which an engine inside Eclipse uses and nothing extracts.
     *
     * <p>Which seats a screen shows is a different question from whether a hire may name a seat file. A hire takes its seat by name only where
     * the host says so ({@link SettingKeys#SEATS_SEALED}), so a headless engine with no folder still hires the seat files its clients name; the
     * Eclipse plug-in sets both, and the two answers agree there.</p>
     *
     * @param settings the engine's settings
     * @param tools    the engine's tools
     * @return the door
     */
    public static SeatSettings forEngine(EngineSettings settings, ToolCalls tools) {
        Set<String> codeChanging = SeatTree.codeChangingIn(tools.getToolDefinitions());
        Optional<String> folder = settings.get(ScheduledHires.SEATS_SETTING).filter(value -> !value.isBlank());
        return folder.map(path -> overFolder(Path.of(path), settings, codeChanging)).orElseGet(() -> sealed(settings, tools));
    }

    /**
     * The file a role's text is read from in a seats folder: the person's own text when there is one, otherwise the release's (Sprint
     * 28h-bugfixes D1). The one answer the hire and every reader of the folder share.
     *
     * @param folder the seats folder
     * @param role   the role's file name without {@code .md}
     * @return the file, whether or not it exists
     */
    public static Path roleFile(Path folder, String role) {
        return SeatFiles.fileOf(folder, role);
    }

    /**
     * The file of {@code role} in the seats folder that holds {@code roleFile}, through the same door as {@link #roleFile}: an own text's
     * folder is the seats folder above it.
     *
     * @param roleFile one role's file
     * @param role     the other role's file name without {@code .md}
     * @return the file, whether or not it exists
     */
    public static Path roleBeside(Path roleFile, String role) {
        return SeatFiles.beside(roleFile, role);
    }

    /**
     * One role file's text as a hire reads it: the text on disk with the settings the studio stores beside the role texts laid over it in memory
     * (Sprint 28h-bugfixes D1), the same overlay every reader of the seats folder gets.
     *
     * @param roleFile the role's file, in the seats folder or in its {@code own/} folder
     * @return the laid text
     * @throws java.io.IOException when the file cannot be read
     */
    public static String roleTextLaid(Path roleFile) throws java.io.IOException {
        Path absolute = roleFile.toAbsolutePath();
        Path folder = SeatFiles.beside(absolute, "x").getParent();
        String role = absolute.getFileName().toString().replaceFirst("\\.md$", "");
        return SeatFiles.laid(folder, role, Files.readString(absolute));
    }

    /**
     * Where a role file's text came from, for a refusal to name (Sprint 28h-bugfixes D1): the person's own text, with its date and the tools
     * the release's text of the same role lists, or the release's text.
     *
     * @param roleFile the file a hire read its role from
     * @return the role text's origin
     */
    public static org.jawata.mcp.learn.RoleText roleTextOf(Path roleFile) {
        Path folder = roleFile.toAbsolutePath().getParent();
        if (folder == null || folder.getFileName() == null || !folder.getFileName().toString().equals(SeatFiles.OWN_FOLDER)) {
            return org.jawata.mcp.learn.RoleText.release(roleFile.toString());
        }
        String since;
        try {
            since = java.time.LocalDate.ofInstant(Files.getLastModifiedTime(roleFile).toInstant(), java.time.ZoneOffset.UTC).toString();
        } catch (java.io.IOException unreadable) {
            since = "unknown date";
        }
        Set<String> releaseTools;
        try {
            releaseTools = Set.copyOf(SeatHire.read(Files.readString(folder.getParent().resolve(roleFile.getFileName()))).tools());
        } catch (java.io.IOException | RuntimeException noReleaseText) {
            releaseTools = Set.of();
        }
        return org.jawata.mcp.learn.RoleText.own(roleFile.toString(), since, releaseTools);
    }

    /**
     * The seats sealed in the engine's own bundle with the stored settings laid over them: the door a hire uses on an engine whose host
     * keeps its seats sealed ({@link SettingKeys#SEATS_SEALED}).
     *
     * @param settings the engine's settings
     * @param tools    the engine's tools
     * @return the door
     */
    public static SeatSettingsService sealed(EngineSettings settings, ToolCalls tools) {
        return sealed(settings, tools, SealedSource.bundleOf(SeatSettingsService.class));
    }

    /**
     * The seats a source holds, with the stored settings laid over them: the door of {@link #sealed(EngineSettings, ToolCalls)} over another
     * source than the engine's own bundle, which a plain JVM with no bundle hands in.
     *
     * @param settings the engine's settings
     * @param tools    the engine's tools
     * @param source   where the sealed seats are read from
     * @return the door
     */
    public static SeatSettingsService sealed(EngineSettings settings, ToolCalls tools, SealedSource source) {
        return new SeatSettingsService(() -> SeatFiles.sealed(source), settings, SeatTree.codeChangingIn(tools.getToolDefinitions()), BrainRoster::onThisMachine);
    }

    /**
     * What a hire takes of one seat: the seat file as written, and the row the stored settings make of it.
     *
     * @param text the seat file's whole text, read as the hire's seat
     * @param row  on or off, the brain and model, and the place in the workflow, with the stored settings laid over the file
     */
    public record Hireable(String text, Seat row) {
    }

    /**
     * The seat of this name, as a hire takes it.
     *
     * @param name the seat's name
     * @return the seat, or empty when no seat of this door has the name
     */
    public Optional<Hireable> hireable(String name) {
        SeatFiles.Listing listing = source.get();
        Overrides overrides = storedOverrides();
        SeatTree tree = SeatTree.fromSeatFiles(withWorkflow(listing.seats(), overrides.workflow()), codeChangingTools).tree();
        return listing.seats().stream().filter(file -> file.name().equals(name)).findFirst()
            .map(file -> new Hireable(file.text(), row(file, overrides, tree, new ArrayList<>())));
    }

    /**
     * Who hires whom: the seats with the stored places in the workflow laid over them, as the engine's own tree judges them.
     *
     * @return the tree, with the rules a stored workflow broke
     */
    public SeatTree.Loaded workflow() {
        return SeatTree.fromSeatFiles(withWorkflow(source.get().seats(), storedOverrides().workflow()), codeChangingTools);
    }

    private Overrides storedOverrides() {
        return Overrides.parse(stored(SettingKeys.SEATS_OFF.name()), stored(SettingKeys.SEATS_BRAINS.name()), stored(SettingKeys.SEATS_WORKFLOW.name()));
    }

    @Override
    public List<Brain> brains() {
        return roster.get().statuses().stream().map(status -> new Brain(status.id(), status.label(), status.installed(),
            switch (status.login()) {
                case LOGGED_IN -> "loggedIn";
                case NOT_LOGGED_IN -> "notLoggedIn";
                case UNKNOWN -> "unknown";
            }, status.reason(), status.loginCommand(), status.models(), status.hirable(), status.takesModel(), status.writesHeldByInstruction())).toList();
    }

    @Override
    public List<ConversationBrain> conversationBrains() {
        String registry = settings.get(Hirer.BRAINS_SETTING).orElse("");
        List<ConversationBrain> brains = new ArrayList<>();
        for (String id : AcpBrainSession.brainsWithAProgramIn(registry)) {
            brains.add(new ConversationBrain(id, BrainRoster.labelOf(id), true, Optional.empty()));
        }
        for (BrainRoster.MissingAdapter missing : roster.get().missingAdapters()) {
            if (brains.stream().noneMatch(brain -> brain.id().equals(missing.brain()))) {
                brains.add(new ConversationBrain(missing.brain(), BrainRoster.labelOf(missing.brain()), false, Optional.of(missing.install())));
            }
        }
        return brains;
    }

    @Override
    public List<String> conversationModels(String brain) {
        String registry = settings.get(Hirer.BRAINS_SETTING).orElse("");
        // the engine's one catalogue: what the chat's own session of this brain offered, or, when none has opened yet, one opened here
        List<AcpBrainSession.Model> offered = AcpBrainSession.modelsOfferedIn(registry, brain);
        // the brain's own default (Cursor's Auto, Claude's Default) has a value starting "default"; a screen offers it first already
        return offered.stream().filter(model -> !model.value().toLowerCase(java.util.Locale.ROOT).startsWith("default")).map(AcpBrainSession.Model::name).toList();
    }

    @Override
    public String commandLineModel(String brain, String model) {
        return commandLineModel(settings.get(Hirer.BRAINS_SETTING).orElse(""), brain, model);
    }

    @Override
    public Probe probe(String brain, String model) {
        // 2e W20c (row 28hb-100): the test goes the way a hire goes, through the agent program the registry names for the brain, because that
        // program and the command line read a model's short value each in their own way; only a brain the registry names no program for is
        // still tested on its command line
        BrainRoster.Probe run = AcpBrainSession.modelTestIn(settings.get(Hirer.BRAINS_SETTING).orElse(""), brain, model)
            .orElseGet(() -> roster.get().probe(brain, commandLineModel(brain, model)));
        // 2b_0 S6: a run on another model than the chosen one is not a passed test of the seat
        Optional<String> other = modelMismatch(model, commandLineModel(brain, model), run.modelsUsed());
        return new Probe(run.brain(), run.ok() && other.isEmpty(), run.answer(), chosenFirst(model, run.modelsUsed()), run.costUsd(), run.seconds(),
            other.isPresent() ? other.map(why -> run.error().map(said -> why + " " + said).orElse(why)) : run.error(), run.loginCommand());
    }

    /**
     * The models of a test run in the order a reader is shown them (28h-bugfixes 2e W20c): the ones the chosen name matches first, the others
     * after them, each group in the order the program gave. A session names the small model its program uses for itself beside the chosen
     * one, and before it; the Seats page shows the first of the list as the model that answered.
     *
     * @param chosen the model the seat names, null or blank for the brain's own
     * @param used   the models the run reported
     */
    static List<String> chosenFirst(String chosen, List<String> used) {
        List<String> wanted = words(chosen);
        if (wanted.isEmpty()) {
            return used;
        }
        return java.util.stream.Stream.concat(used.stream().filter(one -> holdsInOrder(words(one), wanted)),
            used.stream().filter(one -> !holdsInOrder(words(one), wanted))).toList();
    }

    /**
     * Why a test run did not run on the model the seat names, or empty when it did or that cannot be told (28h-bugfixes 2b_0 S6, ledger 28hb-100):
     * his Seats page showed a test of a seat set to Fable 5.2 as passed while the run reported claude-fable-5-1. A reported model matches when
     * it holds the chosen name's words in order as whole words (Fable 5.2 in claude-fable-5-2, not Fable 5.1 in claude-fable-5-12), or when it
     * is exactly the value the test sent to the program (2b_0, the architect's C2b finding 5). No model chosen (the brain's own default) and a
     * brain that reports none cannot be told apart and are left to the run.
     *
     * @param chosen the model the seat names, null or blank for the brain's own
     * @param sent   the value the test handed the program's command line for it, null when none is known
     * @param used   the models the run reported using
     * @return the sentence that names both, or empty
     */
    static Optional<String> modelMismatch(String chosen, String sent, List<String> used) {
        List<String> wanted = words(chosen);
        if (wanted.isEmpty() || wanted.get(0).equals("default") || used.isEmpty()
            || used.stream().anyMatch(one -> holdsInOrder(words(one), wanted) || (sent != null && one.strip().equalsIgnoreCase(sent.strip())))) {
            return Optional.empty();
        }
        return Optional.of("The run did not use the chosen model: the seat names " + chosen.strip() + ", the run reported " + String.join(", ", used) + ".");
    }

    /** The lower-case words of a model name, split at everything that is not a letter or a digit. */
    private static List<String> words(String text) {
        return text == null ? List.of()
            : java.util.Arrays.stream(text.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+")).filter(word -> !word.isEmpty()).toList();
    }

    /** Whether {@code words} holds {@code wanted} as one run of whole words. */
    private static boolean holdsInOrder(List<String> words, List<String> wanted) {
        return java.util.Collections.indexOfSubList(words, wanted) >= 0;
    }

    /**
     * The model a test run's command line is given for a model a seat names (28h D57 (c)). A seat stores the NAME its brain's session offers,
     * which is what every Brain list shows; Claude's command line refuses that name and takes the session's VALUE (measured 2026-11-17: "Haiku
     * 5.5" was refused as unrecognized, "haiku" answered), and Cursor's takes either. So a name the kept catalogue holds becomes its value; any
     * other model, and a brain the registry names no program for, is passed as it is.
     *
     * @param registry the brain registry setting
     * @param brain    the brain
     * @param model    the model the seat names, or null for the brain's own
     * @return the model for the command line, or null
     */
    static String commandLineModel(String registry, String brain, String model) {
        return AcpBrainSession.commandLineModelIn(registry, brain, model);
    }

    @Override
    public View seats(Map<String, String> proposed) {
        SeatFiles.Listing listing = source.get();
        Overrides overrides = Overrides.parse(value(proposed, SettingKeys.SEATS_OFF.name()), value(proposed, SettingKeys.SEATS_BRAINS.name()),
            value(proposed, SettingKeys.SEATS_WORKFLOW.name()));
        List<String> errors = new ArrayList<>(listing.unreadable());
        errors.addAll(overrides.problems());
        SeatTree.Loaded loaded = SeatTree.fromSeatFiles(withWorkflow(listing.seats(), overrides.workflow()), codeChangingTools);
        List<Seat> rows = new ArrayList<>();
        for (SeatFiles.SeatFile file : listing.seats()) {
            rows.add(row(file, overrides, loaded.tree(), errors));
        }
        rows.sort(Comparator.comparing(Seat::name));
        return new View(rows, errors, loaded.refusals());
    }

    @Override
    public Edited edit(Map<String, String> held, String seat, Change change) {
        if (seat == null || seat.isBlank()) {
            throw new IllegalArgumentException("A change names no seat.");
        }
        String name = seat.strip();
        String off = SettingKeys.SEATS_OFF.name();
        String brains = SettingKeys.SEATS_BRAINS.name();
        String workflow = SettingKeys.SEATS_WORKFLOW.name();
        Map<String, String> next = new LinkedHashMap<>();
        for (String key : List.of(off, brains, workflow)) {
            next.put(key, value(held, key));
        }
        switch (change.kind()) {
            case SWITCH -> next.put(off, Entries.withName(next.get(off), ",", name, change.on() ? null : name));
            case BRAIN -> {
                if (change.brain() == null || change.brain().isBlank()) {
                    throw new IllegalArgumentException("A brain change names no brain.");
                }
                String model = change.model() == null || change.model().isBlank() ? "" : "/" + change.model().strip();
                next.put(brains, Entries.withName(next.get(brains), ";", name, name + "=" + change.brain().strip() + model));
            }
            case RESET -> {
                next.put(off, Entries.withName(next.get(off), ",", name, null));
                next.put(brains, Entries.withName(next.get(brains), ";", name, null));
            }
            case PLACE -> {
                if (change.parent() == null || change.parent().isBlank() || change.role() == null || change.role().isBlank()) {
                    throw new IllegalArgumentException("A place in the workflow names the seat that hires it and its role.");
                }
                String escalation = change.escalatesTo() == null || change.escalatesTo().isBlank() ? "" : "," + change.escalatesTo().strip();
                next.put(workflow, Entries.withName(next.get(workflow), ";", name, name + "=" + change.parent().strip() + "," + change.role().strip() + escalation));
            }
            case DEFAULT_PLACE -> next.put(workflow, Entries.withName(next.get(workflow), ";", name, null));
        }
        return new Edited(next, check(next));
    }

    /** A setting's value as a list of entries, each named by its seat: the part before {@code =}, or the whole entry. */
    private static final class Entries {

        private Entries() {
        }

        /**
         * The value with the seat's own entry replaced, or removed when {@code entry} is null; every other entry is kept as written, in order,
         * and a new entry goes last.
         */
        static String withName(String value, String separator, String seat, String entry) {
            List<String> kept = new ArrayList<>();
            boolean placed = false;
            for (String each : value.split(java.util.regex.Pattern.quote(separator))) {
                if (each.isBlank()) {
                    continue;
                }
                String named = each.contains("=") ? each.substring(0, each.indexOf('=')).strip() : each.strip();
                if (!named.equals(seat)) {
                    kept.add(each.strip());
                } else if (entry != null && !placed) {
                    kept.add(entry);
                    placed = true;
                }
            }
            if (entry != null && !placed) {
                kept.add(entry);
            }
            return String.join(separator, kept);
        }
    }

    private Seat row(SeatFiles.SeatFile file, Overrides overrides, SeatTree tree, List<String> errors) {
        String name = file.name();
        Map<String, String> front = file.front();
        boolean on = !overrides.off().contains(name) && declaredOn(name, front, errors);
        String[] picked = overrides.brains().get(name);
        String declaredBrain = Frontmatter.emptyToNull(Frontmatter.unquote(front.getOrDefault("brain", "")));
        // Nothing stored and no brain line is "not set". Claude is not filled in for a blank.
        String brain = picked != null ? picked[0]
            : declaredBrain == null ? "" : SeatHire.Brain.named(declaredBrain).map(SeatHire.Brain::label).orElse(declaredBrain);
        Optional<String> model = picked != null ? Optional.ofNullable(picked[1]) : textOf(front, "model");
        List<String> tools = Frontmatter.list(front.get("tools"));
        Optional<ProgramRoleTable.Cell> cell = cellOnItsBrain(name, brain, tools);
        return new Seat(name, textOf(front, "command"), textOf(front, "purpose").orElse(""), on, brain, model, tree.parentOf(name),
            tree.roleOf(name).map(SeatTree.Role::spelling).orElse(""), tree.escalatesTo(name), textOf(front, "fires").orElse(""),
            overrides.off().contains(name) || overrides.brains().containsKey(name), overrides.workflow().containsKey(name),
            acceptsUncontained(name, front, errors), editsFiles(name, tools, errors), textOf(front, "about").orElse(""), tools,
            writeWarning(cell), refusal(cell));
    }

    /**
     * The cell the engine gives the seat on its brain, asked once per row (28h-bugfixes 2d, FX-E2c): the seat's tool list with its categories
     * expanded, on the brain a hire can start by name. Empty when the brain is not set, is no brain a hire can start by name (the script seat's
     * own executable included), the list names an unknown category, or the hire could not be built; a row then warns and refuses of nothing.
     */
    private static Optional<ProgramRoleTable.Cell> cellOnItsBrain(String name, String brainWord, List<String> tools) {
        if (brainWord.isBlank()) {
            return Optional.empty();
        }
        Optional<SeatHire.Brain> brain = SeatHire.Brain.named(brainWord).filter(each -> each != SeatHire.Brain.SCRIPT);
        if (brain.isEmpty()) {
            return Optional.empty();
        }
        try {
            List<String> expanded = SeatCategories.standard().expand(tools);
            return Optional.of(new SeatHire(name, brain.get(), null, expanded, HiredBrain.Ceilings.none(), "").onItsProgram());
        } catch (IllegalArgumentException cannotBeStartedOrUnknownCategory) {
            return Optional.empty();
        }
    }

    /** What the seat's brain refuses of it, in the table's state and the hire's own sentence; empty when the cell is anything but a refusal. */
    private static Optional<SeatSettings.Refusal> refusal(Optional<ProgramRoleTable.Cell> cell) {
        return cell.filter(each -> each.state() == ProgramRoleTable.State.REFUSED).map(each -> new SeatSettings.Refusal(each.state().name(), each.sentence()));
    }

    /**
     * The warning the row carries (28h-bugfixes 2d, C27-51): the seat must not write and the brain it is given, the stored one when the person gave
     * it one, is held back by nothing but an instruction. Null when there is nothing to warn of, and also when the brain is not set or is no brain a
     * hire can start by name. It only reads: storing a brain never fails or changes because of it. The answer is the sentence of the cell
     * {@link SeatHire#onItsProgram()} gives the seat when that cell is a warning, the one answer a hire's own report shares, so the row says what
     * the hire will say; any other state, an unknown tool category and a seat the program cannot carry give null.
     *
     * @param cell the seat's cell on its brain, from {@link #cellOnItsBrain}, which the refusal of the same row reads too
     */
    private static String writeWarning(Optional<ProgramRoleTable.Cell> cell) {
        return cell.filter(each -> each.state() == ProgramRoleTable.State.WARNED).map(ProgramRoleTable.Cell::sentence).orElse(null);
    }

    /** Whether the seat's effective tool list holds one of the program's own file editors; a category the table does not know is named in the errors and counts for none. */
    private static boolean editsFiles(String name, List<String> tools, List<String> errors) {
        try {
            return ProgramOwnTools.holdsEditor(SeatCategories.standard().expand(tools));
        } catch (IllegalArgumentException unknownCategory) {
            errors.add(name + ": " + unknownCategory.getMessage());
            return false;
        }
    }

    /** The seat file's own word on a brain whose writes only an instruction holds, as a hire reads it ({@code SeatHire}). */
    private static boolean acceptsUncontained(String name, Map<String, String> front, List<String> errors) {
        try {
            return Frontmatter.readSwitch("accepts_uncontained_writes", front.get("accepts_uncontained_writes"), false);
        } catch (IllegalArgumentException misspelled) {
            errors.add(name + ": " + misspelled.getMessage());
            return false;
        }
    }

    private static boolean declaredOn(String name, Map<String, String> front, List<String> errors) {
        try {
            return Frontmatter.readSwitch("enabled", front.get("enabled"), true);
        } catch (IllegalArgumentException misspelled) {
            errors.add(name + ": " + misspelled.getMessage());
            return false;
        }
    }

    private static Optional<String> textOf(Map<String, String> front, String key) {
        return Optional.ofNullable(Frontmatter.emptyToNull(Frontmatter.unquote(front.getOrDefault(key, ""))));
    }

    @Override
    public Optional<String> check(Map<String, String> proposed) {
        Overrides overrides = Overrides.parse(value(proposed, SettingKeys.SEATS_OFF.name()), value(proposed, SettingKeys.SEATS_BRAINS.name()),
            value(proposed, SettingKeys.SEATS_WORKFLOW.name()));
        List<String> problems = new ArrayList<>(overrides.problems());
        List<SeatFiles.SeatFile> files = source.get().seats();
        Set<String> inFiles = new LinkedHashSet<>();
        files.forEach(file -> inFiles.add(file.name()));
        for (String seat : overrides.named()) {
            if (!inFiles.contains(seat) && !SeatTree.standard().knows(seat)) {
                problems.add("no seat named '" + seat + "'");
            }
        }
        if (!problems.isEmpty()) {
            return Optional.of(String.join("; ", problems));
        }
        SeatTree.Loaded loaded = SeatTree.fromSeatFiles(withWorkflow(files, overrides.workflow()), codeChangingTools);
        if (loaded.refused()) {
            return Optional.of("the engine would refuse this tree: " + String.join("; ", loaded.refusals()));
        }
        // W8 (F16): a seat whose brain the proposal changes is asked what its brain makes of its tools; a REFUSED cell is the hire's own sentence.
        Map<String, String[]> storedBrains = storedOverrides().brains();
        for (SeatFiles.SeatFile file : files) {
            String[] picked = overrides.brains().get(file.name());
            if (picked == null || java.util.Arrays.equals(picked, storedBrains.get(file.name()))) {
                continue;
            }
            Optional<String> refused = refusal(cellOnItsBrain(file.name(), picked[0], Frontmatter.list(file.front().get("tools")))).map(SeatSettings.Refusal::sentence);
            if (refused.isPresent()) {
                return refused;
            }
        }
        return Optional.empty();
    }

    /**
     * The brain and model the Seats page stores for a seat, as written there (28h z14): the brain's name, and the model or null when the entry names
     * none. The brain is not checked here, so the one who hires can refuse a stored brain no hire can start by name instead of running on another.
     *
     * @param settings the engine's settings, which hold what the Seats page stored
     * @param seat     the seat's name
     * @return the stored brain and model, or none when nothing is stored for the seat
     */
    public static Optional<String[]> storedBrainOf(EngineSettings settings, String seat) {
        for (String entry : settings.get(SettingKeys.SEATS_BRAINS.name()).orElse("").split(";")) {
            int equals = entry.indexOf('=');
            if (equals > 0 && entry.substring(0, equals).strip().equals(seat)) {
                String[] brainAndModel = entry.substring(equals + 1).split("/", 2);
                boolean named = brainAndModel.length > 1 && !brainAndModel[1].isBlank();
                return Optional.of(new String[] {brainAndModel[0].strip(), named ? brainAndModel[1].strip() : null});
            }
        }
        return Optional.empty();
    }

    private String stored(String key) {
        return settings.get(key).orElse("");
    }

    private String value(Map<String, String> proposed, String key) {
        return proposed.containsKey(key) ? proposed.get(key) : stored(key);
    }

    /** The seat files with each stored place in the workflow laid over them, as the three lines of a seat file the tree reads. */
    private static List<SeatFiles.SeatFile> withWorkflow(List<SeatFiles.SeatFile> files, Map<String, String[]> workflow) {
        Map<String, String[]> left = new LinkedHashMap<>(workflow);
        List<SeatFiles.SeatFile> laid = new ArrayList<>();
        for (SeatFiles.SeatFile file : files) {
            String[] place = left.remove(file.name());
            if (place == null) {
                laid.add(file);
                continue;
            }
            Map<String, String> front = new LinkedHashMap<>(file.front());
            placeInto(front, place);
            laid.add(new SeatFiles.SeatFile(file.name(), file.file(), front, file.body(), file.text()));
        }
        left.forEach((seat, place) -> {
            Map<String, String> front = new LinkedHashMap<>();
            placeInto(front, place);
            laid.add(new SeatFiles.SeatFile(seat, Path.of(seat + ".md"), front, "", ""));
        });
        return laid;
    }

    private static void placeInto(Map<String, String> front, String[] place) {
        front.put(SeatTree.PARENT_KEY, place[0]);
        front.put(SeatTree.ROLE_KEY, place[1]);
        if (place.length > 2) {
            front.put(SeatTree.ESCALATES_KEY, place[2]);
        }
    }

    /**
     * The three settings read: seats that are off, each seat's brain and model, and each seat's place as parent, role and, when stored, where
     * failures go.
     */
    private record Overrides(Set<String> off, Map<String, String[]> brains, Map<String, String[]> workflow, List<String> problems) {

        /** Every seat the three settings name. */
        Set<String> named() {
            Set<String> seats = new LinkedHashSet<>(off);
            seats.addAll(brains.keySet());
            seats.addAll(workflow.keySet());
            return seats;
        }

        static Overrides parse(String offValue, String brainsValue, String workflowValue) {
            List<String> problems = new ArrayList<>();
            Set<String> off = new LinkedHashSet<>();
            for (String seat : offValue.split(",")) {
                if (!seat.isBlank()) {
                    off.add(seat.strip());
                }
            }
            return new Overrides(off, brains(brainsValue, problems), workflow(workflowValue, problems), problems);
        }

        private static Map<String, String[]> brains(String value, List<String> problems) {
            Map<String, String[]> brains = new LinkedHashMap<>();
            for (String entry : value.split(";")) {
                if (entry.isBlank()) {
                    continue;
                }
                int equals = entry.indexOf('=');
                if (equals <= 0) {
                    problems.add("'" + entry.strip() + "' is not seat=brain or seat=brain/model");
                    continue;
                }
                String[] brainAndModel = entry.substring(equals + 1).split("/", 2);
                Optional<SeatHire.Brain> brain = SeatHire.Brain.named(brainAndModel[0]).filter(named -> named != SeatHire.Brain.SCRIPT);
                if (brain.isEmpty()) {
                    problems.add("'" + brainAndModel[0].strip() + "' is not a brain a hire can start (known: " + java.util.Arrays.stream(SeatHire.Brain.values())
                        .filter(known -> known != SeatHire.Brain.SCRIPT).map(SeatHire.Brain::label).collect(java.util.stream.Collectors.joining(", ")) + ")");
                } else if (brainAndModel.length > 1 && brainAndModel[1].isBlank()) {
                    problems.add("an empty model name is not a model; leave it out for the default");
                } else {
                    brains.put(entry.substring(0, equals).strip(), new String[] {brain.get().label(), brainAndModel.length > 1 ? brainAndModel[1].strip() : null});
                }
            }
            return brains;
        }

        private static Map<String, String[]> workflow(String value, List<String> problems) {
            Map<String, String[]> workflow = new LinkedHashMap<>();
            for (String entry : value.split(";")) {
                if (entry.isBlank()) {
                    continue;
                }
                int equals = entry.indexOf('=');
                String[] place = equals > 0 ? entry.substring(equals + 1).split(",", -1) : new String[0];
                if (place.length < 2 || place.length > 3) {
                    problems.add("'" + entry.strip() + "' is not seat=parent,role or seat=parent,role,escalates-to");
                    continue;
                }
                for (int i = 0; i < place.length; i++) {
                    place[i] = place[i].strip();
                }
                workflow.put(entry.substring(0, equals).strip(), place);
            }
            return workflow;
        }
    }

    @Override
    public Map<String, String> storedSeatChoice(String seat, String brain, String model) {
        // 2f S5b: a brain whose cell for this seat is REFUSED is not stored; the cell's own sentence is the error, as in check().
        Optional<String> refused = refusalOnBrain(seat == null ? "" : seat.strip(), brain);
        if (refused.isPresent()) {
            throw new IllegalArgumentException(refused.get());
        }
        String registry = settings.get(Hirer.BRAINS_SETTING).orElse("");
        SeatBrains.Store store = openStore();
        SeatBrains.Notice notice = store.save(seat, brain, model, registry);
        Map<String, String> row = new LinkedHashMap<>();
        row.put("seat", notice.seat());
        row.put("brain", notice.brain());
        row.put("model", notice.model());
        row.put("applies", "applies from the next hire of this seat");
        return row;
    }

    /**
     * The sentence of a REFUSED cell the seat's own file gives it on {@code brainWord}; empty when no seat file has that name, the brain is not
     * set or is no brain a hire starts by name, or the cell is anything but a refusal (a WARNED cell stores).
     */
    private Optional<String> refusalOnBrain(String seat, String brainWord) {
        if (brainWord == null) {
            return Optional.empty();
        }
        for (SeatFiles.SeatFile file : source.get().seats()) {
            if (file.name().equals(seat)) {
                return refusal(cellOnItsBrain(file.name(), brainWord, Frontmatter.list(file.front().get("tools")))).map(SeatSettings.Refusal::sentence);
            }
        }
        return Optional.empty();
    }

    private Store openStore() {
        return SeatBrains.installed()
            .orElseThrow(() -> new IllegalStateException("no seat-choice store is open. " + SeatBrains.WHERE));
    }

    @Override
    public Map<String, Object> replaceStoredSeatChoices(List<Map<String, String>> choices) {
        List<SeatBrains.Notice> asked = choices.stream()
            .map(each -> new SeatBrains.Notice(each.get("seat"), each.get("brain"), each.getOrDefault("model", ""))).toList();
        SeatBrains.Replaced replaced = openStore().replace(asked, settings.get(Hirer.BRAINS_SETTING).orElse(""));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("seats", replaced.stored().stream().map(this::choiceRow).toList());
        answer.put("refused", replaced.refused().entrySet().stream().map(each -> Map.of("seat", each.getKey(), "reason", each.getValue())).toList());
        answer.put("removed", replaced.removed());
        answer.put("applies", "applies from the next hire of each seat");
        return answer;
    }

    @Override
    public Map<String, Object> removeStoredSeatChoice(String seat) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("seat", seat.strip());
        answer.put("removed", openStore().remove(seat));
        answer.put("applies", "applies from the next hire of this seat");
        return answer;
    }

    @Override
    public List<Map<String, String>> storedSeatChoices() {
        SeatBrains.Store store = SeatBrains.installed().orElse(null);
        if (store == null) {
            return List.of();
        }
        List<Map<String, String>> rows = new ArrayList<>();
        for (SeatBrains.Notice notice : SeatBrains.listed(store.text())) {
            Map<String, String> row = choiceRow(notice);
            rows.add(row);
        }
        return rows;
    }

    private Map<String, String> choiceRow(SeatBrains.Notice notice) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("seat", notice.seat());
        row.put("brain", notice.brain());
        row.put("model", notice.model());
        return row;
    }

    @Override
    public java.util.List<java.util.Map<String, Object>> timedProbe(String brain, String model, String prompt,
            int repeat, boolean keepRunning) {
        String registry = settings.get(Hirer.BRAINS_SETTING).orElse("");
        return AcpBrainSession.timedRunsIn(brain, model, prompt, repeat, keepRunning, registry);
    }
}
