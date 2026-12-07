package org.jawata.mcp.access;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The access policy applied to one tool call (Sprint 28h, S13, D20): every place the call names is put to the policy file, and the call is
 * refused when any place is refused. It is the same for every client, because it sits where every call passes (ACL8).
 *
 * <p><b>The file is read on every call</b>, so changing it changes the next decision and nothing else does (ACL1). <b>The workspace is the
 * caller's own</b> (ACL4): {@code ${workspace}} stands for the folders of the workspace the calling session is concerned with, so a task
 * on one project is refused a sibling project that sits in the same manifest. A session that declares none has no workspace, and the entry
 * allows nothing.</p>
 */
public final class AccessCheck {

    /** The policy of the tool call served on this thread, for the files the tool finds itself; none outside a call a check guards. */
    private static final ThreadLocal<Serving> SERVING = new ThreadLocal<>();

    /**
     * What the tool call served on this thread is judged by: the policy it reads, the runtime folder of the check that serves it (28hb-56), and
     * whether the caller it is served for may read a given file of that folder.
     */
    private record Serving(Supplier<AccessPolicy> policy, Supplier<Optional<Path>> runtimeFolder, Predicate<Path> recordReadable) {
    }

    private final Path policyFile;
    private final Function<String, List<Path>> workspaceOf;
    private final Path home;
    private final Path temp;
    private final Supplier<Optional<Path>> seatsFolder;
    private final Supplier<Optional<Path>> runtimeFolder;
    /** Whether a caller may read a file of the runtime folder (28hb-56, K8): a hire's record is its own and its leads' to read, not every hire's. */
    private final java.util.function.BiPredicate<String, Path> recordReadableBy;

    /**
     * @param policyFile  the one declared policy file
     * @param workspaceOf the folders of the workspace a session is concerned with, by session id; empty when it has none
     * @param home        the person's home, which {@code ${home}} stands for and the {@code ~} spelling expands to, or null when unknown
     * @param temp        the machine's scratch directory, which {@code ${temp}} stands for
     */
    public AccessCheck(Path policyFile, Function<String, List<Path>> workspaceOf, Path home, Path temp) {
        this(policyFile, workspaceOf, home, temp, Optional::empty);
    }

    /**
     * @param seatsFolder the folder the person's seat files are in, as the host set it, read at each call; a call may name a seat file in it
     *                    though the policy file does not list it, never one on the deny list
     */
    public AccessCheck(Path policyFile, Function<String, List<Path>> workspaceOf, Path home, Path temp,
        Supplier<Optional<Path>> seatsFolder) {
        this(policyFile, workspaceOf, home, temp, seatsFolder, Optional::empty);
    }

    /**
     * @param runtimeFolder the engine's runtime folder, where a hire's record is kept, as the host set it, read at each call; a read or a search
     *                      of a file in it is allowed though the policy file does not list it (28hb-56), and nothing else is
     */
    public AccessCheck(Path policyFile, Function<String, List<Path>> workspaceOf, Path home, Path temp,
        Supplier<Optional<Path>> seatsFolder, Supplier<Optional<Path>> runtimeFolder) {
        this(policyFile, workspaceOf, home, temp, seatsFolder, runtimeFolder, (caller, place) -> true);
    }

    /**
     * @param recordReadableBy whether the caller with this id may read this file of the runtime folder (28hb-56, K8): the engine answers it from
     *                         who hired whom, so a hire reads its own record and those of the hires under it, and not a sibling's
     */
    public AccessCheck(Path policyFile, Function<String, List<Path>> workspaceOf, Path home, Path temp,
        Supplier<Optional<Path>> seatsFolder, Supplier<Optional<Path>> runtimeFolder, java.util.function.BiPredicate<String, Path> recordReadableBy) {
        this.policyFile = policyFile;
        this.workspaceOf = workspaceOf;
        this.home = home;
        this.temp = temp;
        this.seatsFolder = seatsFolder;
        this.runtimeFolder = runtimeFolder;
        this.recordReadableBy = recordReadableBy;
    }

    /** The sentence to refuse the call with, or nothing when every place it names is allowed or it names none. */
    public Optional<String> refuse(String sessionId, JsonNode arguments) {
        List<Path> workspace = workspaceOf.apply(sessionId);
        ToolPaths.Named named = ToolPaths.of(arguments, workspace, home);
        if (named.places().isEmpty() && named.unresolved().isEmpty() && named.built().isEmpty()) {
            return Optional.empty();
        }
        AccessPolicy policy = policyFor(workspace);
        if (!named.unresolved().isEmpty()) {
            return Optional.of(refusal("'" + named.unresolved().get(0) + "' is a relative path and the session has no workspace to say where it is", policy));
        }
        if (!named.built().isEmpty()) {
            return Optional.of(refusal("'" + named.built().get(0) + "' builds a place from a variable, which the path check cannot follow; write the "
                + "place out", policy));
        }
        for (Path place : named.places()) {
            AccessPolicy.Decision decision = policy.check(place);
            if (!decision.allowed() && !(named.seatFiles().contains(place) && inSeatsFolder(place) && !policy.denies(place))
                && !(readsOnly(arguments) && inRuntimeFolder(place) && !policy.denies(place) && recordReadableBy.test(sessionId, place))) {
                return Optional.of(refusal(decision.reason(), policy));
            }
        }
        return Optional.empty();
    }

    /**
     * Runs {@code call} for {@code sessionId} with {@link #openable()} answering for it. A tool that finds files by itself, such as a search
     * through a folder, names only the folder in its arguments, so each file it is about to open is put to the policy there (28h z70). The
     * policy is read only if the tool asks, and once for the call.
     */
    public <T> T whileServing(String sessionId, Supplier<T> call) {
        Serving before = SERVING.get();
        AccessPolicy[] read = new AccessPolicy[1];
        SERVING.set(new Serving(() -> {
            if (read[0] == null) {
                read[0] = policyFor(workspaceOf.apply(sessionId));
            }
            return read[0];
        }, runtimeFolder, place -> recordReadableBy.test(sessionId, place)));
        try {
            return call.get();
        } finally {
            if (before == null) {
                SERVING.remove();
            } else {
                SERVING.set(before);
            }
        }
    }

    /**
     * The environment variables the shell of the tool call served on this thread takes out (28h-bugfixes 1a, M1p): the policy's list, or
     * the shipped one when no check guards the call, so a shell never runs with the list missing.
     */
    public static List<String> environmentToRemove() {
        Serving serving = SERVING.get();
        return serving == null ? AccessPolicy.shippedEnvironment() : serving.policy().get().environment();
    }

    /** Whether the tool call served on this thread may open a file it found; every file when no check guards the call. */
    public static Predicate<Path> openable() {
        Serving serving = SERVING.get();
        return serving == null ? place -> true : place -> serving.policy().get().check(place).allowed()
            || (serving.runtimeFolder().get().map(folder -> PlaceNames.normalise(place).startsWith(PlaceNames.normalise(folder))).orElse(false)
                && !serving.policy().get().denies(place) && serving.recordReadable().test(place));
    }

    /**
     * Whether the person denied a file the tool call served on this thread found. Asked where a call may read folders the policy does not
     * allow by itself, such as the memory folders a load is given, and a denied file in them stays denied.
     */
    public static Predicate<Path> denied() {
        Serving serving = SERVING.get();
        return serving == null ? place -> false : place -> serving.policy().get().denies(place);
    }

    private boolean inSeatsFolder(Path place) {
        return seatsFolder.get().map(folder -> PlaceNames.normalise(place).startsWith(PlaceNames.normalise(folder))).orElse(false);
    }

    private boolean inRuntimeFolder(Path place) {
        return runtimeFolder.get().map(folder -> PlaceNames.normalise(place).startsWith(PlaceNames.normalise(folder))).orElse(false);
    }

    /** Whether a call only reads: its action is read or search and it carries no command (28hb-56). */
    private static boolean readsOnly(JsonNode arguments) {
        String action = arguments.path("action").asText("");
        return ("read".equals(action) || "search".equals(action)) && !arguments.has("command");
    }

    private AccessPolicy policyFor(List<Path> workspace) {
        AccessPolicy policy = AccessPolicy.read(policyFile, Map.of(
            "home", home == null ? List.of() : List.of(home),
            "temp", List.of(temp),
            "workspace", workspace));
        return policy;
    }

    /** The policy file this engine installed, which health_check names so the studio's Permissions section edits that one file. */
    private static volatile Path installed;

    /** The policy file this engine installed, or nothing before it installed one. */
    public static Optional<Path> installedFile() {
        return Optional.ofNullable(installed);
    }

    /** The lists of the policy file a release may add defaults to. */
    private static final String[] LISTS = {"allow", "deny", "environment"};
    private static final com.fasterxml.jackson.databind.ObjectMapper POLICY_JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    /**
     * Writes the policy that ships with jawata to {@code file} when there is none (ACL1, ACL8), and brings a file the person already has
     * up to this release's defaults without undoing a change of theirs (28h-bugfixes 1a, M1a): each shipped entry the file lacks is added
     * once, and the file's {@code "offered"} list records it, so an entry the person later takes out is never put back. A file that is not
     * a JSON object is left as it is; it refuses every place, and says why, until the person mends it.
     *
     * @return whether the file was written
     */
    public static boolean installDefault(Path file) throws IOException {
        installed = file.toAbsolutePath();
        com.fasterxml.jackson.databind.node.ObjectNode shipped;
        try (InputStream in = AccessCheck.class.getResourceAsStream("/access/access-policy.default.json")) {
            if (in == null) {
                throw new IOException("the default access policy is not among the resources of this build");
            }
            shipped = (com.fasterxml.jackson.databind.node.ObjectNode) POLICY_JSON.readTree(in);
        }
        com.fasterxml.jackson.databind.node.ObjectNode policy;
        if (Files.exists(file)) {
            JsonNode mine;
            try {
                mine = POLICY_JSON.readTree(Files.readString(file));
            } catch (IOException e) {
                return false;
            }
            if (mine == null || !mine.isObject()) {
                return false;
            }
            policy = (com.fasterxml.jackson.databind.node.ObjectNode) mine;
        } else {
            policy = shipped.deepCopy();
            policy.remove("environment");
            for (String list : LISTS) {
                policy.putArray(list);
            }
            Files.createDirectories(file.toAbsolutePath().getParent());
        }
        boolean changed = !Files.exists(file);
        com.fasterxml.jackson.databind.node.ArrayNode offered = policy.has("offered") && policy.get("offered").isArray()
            ? (com.fasterxml.jackson.databind.node.ArrayNode) policy.get("offered") : POLICY_JSON.createArrayNode();
        java.util.Set<String> before = new java.util.HashSet<>();
        offered.forEach(entry -> before.add(entry.asText()));
        for (String list : LISTS) {
            JsonNode present = policy.get(list);
            if (present != null && !present.isArray()) {
                continue;
            }
            com.fasterxml.jackson.databind.node.ArrayNode entries = present == null ? policy.putArray(list)
                : (com.fasterxml.jackson.databind.node.ArrayNode) present;
            java.util.Set<String> have = new java.util.HashSet<>();
            entries.forEach(entry -> have.add(entry.asText()));
            for (JsonNode entry : shipped.path(list)) {
                String key = list + ":" + entry.asText();
                if (!before.contains(key)) {
                    if (!have.contains(entry.asText())) {
                        entries.add(entry.asText());
                    }
                    offered.add(key);
                    changed = true;
                }
            }
        }
        if (!changed) {
            return false;
        }
        policy.put("about", shipped.path("about").asText());
        policy.set("offered", offered);
        Files.writeString(file, POLICY_JSON.writerWithDefaultPrettyPrinter().writeValueAsString(policy) + "\n");
        return true;
    }

    private String refusal(String reason, AccessPolicy policy) {
        List<Path> allowed = policy.allowed();
        return "Access policy: " + reason + ". The path check lets the agent name only the places the policy file allows (" + policyFile
            + "); if this one is genuinely needed, the person changes that file or approves the call. Allowed places: "
            + (allowed.isEmpty() ? "none" : String.join(", ", allowed.stream().map(Path::toString).toList()));
    }
}
