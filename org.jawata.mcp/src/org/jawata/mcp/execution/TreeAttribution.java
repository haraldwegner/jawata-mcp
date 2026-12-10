package org.jawata.mcp.execution;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;

/**
 * What a hired run CHANGED in the directory it ran in — or why that cannot be said (Sprint 28g
 * S16, C16).
 *
 * <p>C16's first clause ends with <i>"every changed file attributed to the run"</i>, and until
 * this class nothing in the product attributed any. The difficulty is that a brain edits through
 * its OWN tools, so jawata never sees the writes: no gate reports them, no tap records them, and
 * the brain's answer is prose. The only thing that can see them is the directory itself, before
 * and after.</p>
 *
 * <h2>Absence is reported as absence, never as an empty list</h2>
 *
 * <p>{@link #changed()} is an {@code Optional}, which is the whole design. A run whose directory
 * could not be read must not answer "no files changed" — that is the same defect
 * {@link org.jawata.mcp.learn.ResponseFacts} exists to prevent one layer down, where a gate that
 * could not answer reported zero errors exactly as a clean one did. Here the cost of collapsing
 * them is higher: a reader deciding whether to accept a proposal would be told the run touched
 * nothing when in truth nobody looked.</p>
 *
 * <h2>Git is the instrument, and when there is no git there is no claim</h2>
 *
 * <p>{@code git status --porcelain} is exact about tracked files, respects the project's own
 * ignores, and costs milliseconds on a tree where a recursive walk would cost seconds and would
 * drown in {@code target/} and {@code node_modules/}. A working directory that is not a git
 * repository therefore gets a STATED ABSENCE rather than a walk of unknown cost whose result
 * nobody could trust.</p>
 *
 * <h2>The bound, stated rather than discovered later</h2>
 *
 * <p>The attribution is the set of paths whose git status CHANGED across the run. A file that was
 * ALREADY modified before the hire and modified again by it is invisible to this: porcelain
 * reports a status letter and not a content hash, so both readings are {@code " M"} and the two
 * cases cannot be told apart. {@link #basis()} says so in words, because a reader who takes this
 * list for "everything the brain touched" would be wrong in exactly that case.</p>
 */
public final class TreeAttribution {

    private static final Logger log = Logger.getLogger(TreeAttribution.class.getName());

    /** A census is a dirty-path → status-letter map; a null map means the census could not run. */
    private final Map<String, String> before;
    private final Path directory;
    private final HostProcesses host;

    private TreeAttribution(HostProcesses host, Path directory, Map<String, String> before) {
        this.host = host;
        this.directory = directory;
        this.before = before;
    }

    /**
     * Take the BEFORE census. Call this immediately before the brain is spawned.
     *
     * <p>It never throws: a hire must not fail because its attribution could not be set up, and an
     * un-takeable census is a reportable state rather than an error. The reason travels to
     * {@link #after()} in the only way it can — as a null census.</p>
     */
    public static TreeAttribution before(HostProcesses host, Path directory) {
        return new TreeAttribution(host, directory, census(host, directory));
    }

    /**
     * Take the AFTER census and answer what changed between the two.
     *
     * <p>A path appears when its status is new, gone, or different. "Gone" counts: a file the brain
     * reverted or deleted was changed by the run as surely as one it wrote.</p>
     */
    public Attribution after() {
        if (before == null) {
            return new Attribution(Optional.empty(), notAttributable());
        }
        Map<String, String> now = census(host, directory);
        if (now == null) {
            return new Attribution(Optional.empty(),
                "the directory could be read before the run and not after it, so nothing here can"
                    + " be attributed; the run's own record still stands");
        }
        List<String> changed = new ArrayList<>();
        now.forEach((path, status) -> {
            if (!status.equals(before.get(path))) {
                changed.add(path);
            }
        });
        before.keySet().stream().filter(path -> !now.containsKey(path)).forEach(changed::add);
        changed.sort(String::compareTo);
        Optional<Changes> changes = changesOf(changed, now);
        return new Attribution(Optional.of(List.copyOf(changed)),
            "git status --porcelain in " + directory + ", before and after the run, with each dirty file's"
                + " content read both times, so a file ALREADY modified before the hire and modified"
                + " again by it IS in this list. ONE BOUND, and an EMPTY list means it was not"
                + " crossed rather than \"the brain wrote nothing\"."
                + " This census sees ONLY this directory, so a write to"
                + " any absolute path outside it is invisible here. That is not hypothetical — a"
                + " brain under a read-only mode was measured writing its own plan file outside the"
                + " hire's tree on every run, and an instrument scoped like this one reported the"
                + " run as having changed nothing.", changes);
    }

    /**
     * The longest text of one side of one file's change that is carried. A file past it is named as omitted and never shown cut: a client draws
     * the two texts as a diff, and a cut text drawn as a diff is a false picture of what the run did.
     */
    static final int FILE_TEXT_LIMIT = 20_000;

    /**
     * One changed file as a client draws a diff: its text at HEAD ({@code null} when git had none, a new file) and its text now ({@code null}
     * when the file is gone). Against HEAD, so a file already modified before the run shows that earlier change too.
     */
    public record FileChange(String path, String oldText, String newText, boolean cleanBefore) {

        public FileChange(String path, String oldText, String newText) {
            this(path, oldText, newText, false);
        }
    }

    /** What the run changed file by file: the files whose texts fit, and the names of those that did not (too large, or not text). */
    public record Changes(List<FileChange> shown, List<String> omitted, List<OmittedFile> omittedFiles) {

        public Changes(List<FileChange> shown, List<String> omitted) {
            this(shown, omitted, List.of());
        }
    }

    /**
     * What is known about one changed file whose text is too large to carry, taken when the hire ends: whether the file held nothing but HEAD
     * before the run ({@code cleanBefore}: the census had no entry for it), whether the run created it (its census reading starts with
     * {@code ??}), and its git blob id as the run left it ({@code blobAfter}, null when the file is gone or git could not say).
     */
    public record OmittedFile(String path, boolean cleanBefore, boolean createdByRun, String blobAfter) {

        /** The key of the hire's answer that holds one row per omitted file. */
        public static final String ANSWER_KEY = "changesOmittedFiles";

        /** This record as one row of the hire's answer. */
        public Map<String, Object> toAnswer() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("path", path);
            row.put("cleanBefore", cleanBefore);
            row.put("createdByRun", createdByRun);
            row.put("blobAfter", blobAfter);
            return row;
        }

        /** The record a row of the hire's answer holds, or empty when the row names no path. */
        public static Optional<OmittedFile> fromAnswer(com.fasterxml.jackson.databind.JsonNode row) {
            if (row == null || row.path("path").asText("").isBlank()) {
                return Optional.empty();
            }
            com.fasterxml.jackson.databind.JsonNode blob = row.path("blobAfter");
            return Optional.of(new OmittedFile(row.path("path").asText(), row.path("cleanBefore").asBoolean(false),
                row.path("createdByRun").asBoolean(false), blob.isMissingNode() || blob.isNull() ? null : blob.asText()));
        }
    }

    /**
     * What the run changed, as the old and new text of each changed file, so a person can read it before accepting it. ABSENT when nothing
     * changed, never an empty list standing for "no change".
     */
    private Optional<Changes> changesOf(List<String> changed, Map<String, String> now) {
        if (changed.isEmpty()) {
            return Optional.empty();
        }
        List<FileChange> shown = new ArrayList<>();
        List<String> omitted = new ArrayList<>();
        List<OmittedFile> omittedFiles = new ArrayList<>();
        Path root = repositoryRoot(host, directory);
        for (String path : changed) {
            String reading = now.get(path);
            String oldText = reading != null && reading.startsWith("??") ? null : textAtHead(path);
            String newText;
            try {
                Path file = root.resolve(path);
                newText = Files.exists(file) ? Files.readString(file) : null;
            } catch (java.io.IOException | RuntimeException e) {
                omitted.add(path);
                omittedFiles.add(omittedFileOf(path, reading, root));
                continue;
            }
            boolean fits = (oldText == null || oldText.length() <= FILE_TEXT_LIMIT) && (newText == null || newText.length() <= FILE_TEXT_LIMIT);
            if (fits) {
                // clean before the run: the census had no entry for it, so HEAD is exactly what the file held when the run began
                shown.add(new FileChange(path, oldText, newText, !before.containsKey(path)));
            } else {
                omitted.add(path);
                omittedFiles.add(omittedFileOf(path, reading, root));
            }
        }
        return Optional.of(new Changes(List.copyOf(shown), List.copyOf(omitted), List.copyOf(omittedFiles)));
    }

    /** The facts kept about a changed file that is not shown: clean before the run, created by it, and its blob id as the run left it. */
    private OmittedFile omittedFileOf(String path, String reading, Path root) {
        return new OmittedFile(path, !before.containsKey(path), reading != null && reading.startsWith("??"), blobAfter(path, root));
    }

    /** The git blob id of the file as it lies now, from {@code git hash-object} in the top folder; null when the file is gone or git cannot say. */
    private String blobAfter(String path, Path root) {
        try {
            if (!Files.isRegularFile(root.resolve(path))) {
                return null;
            }
            HostProcessOutcome outcome = host.run(HostCommand.of(List.of("git", "hash-object", "--", path)).in(root));
            String blob = outcome.succeeded() ? outcome.output().trim() : "";
            return blob.isEmpty() ? null : blob;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "could not hash " + path + " in " + root, e);
            return null;
        }
    }

    /**
     * The top folder of the git working tree that holds {@code directory}, or {@code directory} itself when git cannot say. {@code git status}
     * and {@code git show HEAD:} name a path from that folder and not from the one they ran in, so a hire that ran in a subfolder of a
     * repository must read and put back its changed files from here.
     */
    public static Path repositoryRoot(HostProcesses host, Path directory) {
        try {
            HostProcessOutcome outcome = host.run(HostCommand.of(List.of("git", "rev-parse", "--show-toplevel")).in(directory));
            String top = outcome.succeeded() ? outcome.output().trim() : "";
            return top.isEmpty() ? directory : Path.of(top);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return directory;
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "could not find the top folder of the working tree of " + directory, e);
            return directory;
        }
    }

    /** The file's text at HEAD, or null when git has none (a new file, or no commit yet). */
    private String textAtHead(String path) {
        try {
            HostProcessOutcome outcome = host.run(HostCommand.of(List.of("git", "show", "HEAD:" + path)).in(directory));
            return outcome.succeeded() ? outcome.output() : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "could not read " + path + " at HEAD in " + directory, e);
            return null;
        }
    }

    /** Why no claim can be made — read only when the census could not be taken. */
    private String notAttributable() {
        if (!Files.isDirectory(directory)) {
            return "NOT ATTRIBUTABLE: " + directory + " is not a directory, so there was nothing"
                + " to census";
        }
        return "NOT ATTRIBUTABLE: " + directory + " is not a git working tree, and git is the only"
            + " instrument here that can see what a brain changed through its own tools. A"
            + " recursive walk was rejected deliberately — on a build tree it costs seconds and"
            + " reports churn nobody asked about.";
    }

    /**
     * One {@code git status --porcelain} reading, or NULL when it could not be taken.
     *
     * <p>Null rather than an empty map, for this class's own reason: an empty map is a clean tree,
     * which is a different fact from a tree nobody could read.</p>
     */
    private static Map<String, String> census(HostProcesses host, Path directory) {
        if (host == null || directory == null || !Files.isDirectory(directory)) {
            return null;
        }
        try {
            HostProcessOutcome outcome = host.run(HostCommand
                .of(List.of("git", "status", "--porcelain", "--untracked-files=all"))
                .in(directory));
            if (!outcome.succeeded()) {
                // Not a repository, no git on PATH, or a refused directory. All one answer here:
                // the instrument is unavailable, so there is no claim to make.
                return null;
            }
            Map<String, String> dirty = new LinkedHashMap<>();
            Path root = repositoryRoot(host, directory);
            for (String line : outcome.output().split("\\R")) {
                // Porcelain v1: two status characters, a space, then the path. A rename carries
                // "old -> new"; the NEW name is what a reader goes and looks at.
                if (line.length() < 4) {
                    continue;
                }
                String status = line.substring(0, 2);
                String path = line.substring(3).trim();
                int arrow = path.indexOf(" -> ");
                if (arrow >= 0) {
                    path = path.substring(arrow + 4);
                }
                path = unquote(path);
                // the reading is the status letter AND the file's content, so a file already modified before the run and edited again by it
                // reads differently after it (Stage 27 (w)); the letter alone is " M" both times
                dirty.put(path, status + ":" + contentOf(root.resolve(path)));
            }
            return dirty;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "could not census " + directory, e);
            return null;
        }
    }

    /** The SHA-256 of a file's bytes, {@code gone} for a file that is not there and {@code unreadable} for one that cannot be read. */
    private static String contentOf(Path file) {
        try {
            if (!Files.isRegularFile(file)) {
                return "gone";
            }
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.io.IOException | java.security.NoSuchAlgorithmException | RuntimeException e) {
            return "unreadable";
        }
    }

    /** Porcelain quotes a path containing unusual bytes; the quotes are not part of the name. */
    private static String unquote(String path) {
        return path.length() >= 2 && path.startsWith("\"") && path.endsWith("\"")
            ? path.substring(1, path.length() - 1)
            : path;
    }

    /**
     * What the run changed, and on what basis.
     *
     * @param changed the paths, or ABSENT when no census could be taken — never an empty list
     *     standing in for "nobody looked"
     * @param basis how the answer was reached, including the case it cannot see. Always present,
     *     because a list with no stated basis invites a reader to assume exactness it does not have
     */
    public record Attribution(Optional<List<String>> changed, String basis, Optional<Changes> changes) {

        /** How many files, or ABSENT. Separate from {@code changed} so a renderer need not unwrap. */
        public Optional<Integer> count() {
            return changed.map(List::size);
        }

        public Attribution(Optional<List<String>> changed, String basis) {
            this(changed, basis, Optional.empty());
        }

        /**
         * This attribution narrowed to the files {@code written} names (28h z114): a file is named when a written path is its path or ends
         * in it after a separator, since a change is named from the repository's top folder and a brain names its writes in full.
         */
        public Attribution only(java.util.Set<String> written) {
            java.util.function.Predicate<String> named = path -> written.stream()
                .map(one -> one.replace('\\', '/'))
                .anyMatch(one -> one.equals(path) || one.endsWith("/" + path));
            return new Attribution(changed.map(files -> files.stream().filter(named).toList()), basis,
                changes.map(rows -> new Changes(rows.shown().stream().filter(row -> named.test(row.path())).toList(), rows.omitted(), rows.omittedFiles())));
        }
    }
}
