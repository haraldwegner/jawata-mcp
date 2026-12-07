package org.jawata.mcp.access;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 28h z216: a command that commits, pushes or releases is refused in a hired worker's shell. The rules for it (the checks passed, only the changed
 * files, the person's own order to release) live in jawata's git tool, which the leads hold; a shell would pass them by. Each command of the
 * line is judged by the program it starts, so a line that only mentions a commit is not one. A script it is handed can still do anything.
 *
 * <p>28hb-84 (K27): a command that puts files back or takes them away is refused too. The hires of one team work in one folder, so a
 * {@code git checkout -- .}, a {@code git stash} or a {@code git reset --hard} of one worker takes the uncommitted work of every other hire
 * with it; a single file is put back by the lead, through the git tool's discard, which knows whose file it is.</p>
 */
public final class GitCommands {

    private static final String RULE = "git commit, push, merge, pull, rebase, revert, cherry-pick and am, and gh release (create, upload, edit, "
        + "delete), are not run in a worker's shell: a lead commits through jawata's git tool once the checks have passed, and pushing and "
        + "releasing are the person's order. Report what you changed.";

    private static final String PUT_BACK_RULE = "git checkout, switch, restore, stash, reset, clean, sparse-checkout and bisect are not run in a "
        + "worker's shell: every hire of the team works in this one folder, so they put back or remove the uncommitted work of the others as "
        + "well. Change your own file with your edit tools; to have a file of yours thrown away, name it in your report, and your lead puts it "
        + "back with jawata's git tool (action=discard).";

    /** The git commands that make or move commits. */
    private static final Set<String> RECORDING = Set.of("commit", "push", "merge", "pull", "rebase", "revert", "cherry-pick", "am");

    /** The git commands that put files of the working folder back or take them away. */
    private static final Set<String> PUTTING_BACK = Set.of("checkout", "switch", "restore", "stash", "reset", "clean", "sparse-checkout", "bisect");

    /** Options of git itself that take their value as the next word. */
    private static final List<String> VALUE_OPTIONS = List.of("-C", "-c", "--git-dir", "--work-tree", "--namespace", "--exec-path");

    /** Options of gh itself that take their value as the next word. */
    private static final List<String> GH_VALUE_OPTIONS = List.of("-R", "--repo");

    private GitCommands() {
    }

    /**
     * The sentence that says why this command is refused, or empty when it neither makes or moves a commit, releases, nor puts back or removes
     * files of the working folder.
     */
    public static Optional<String> refusal(String command) {
        return Shell.commands(command).stream().map(GitCommands::ruleAgainst).flatMap(Optional::stream).findFirst();
    }

    private static Optional<String> ruleAgainst(List<String> words) {
        int at = TestCommands.programAt(words);
        if (at >= words.size()) {
            return Optional.empty();
        }
        String program = TestCommands.name(words.get(at));
        List<String> rest = words.subList(at + 1, words.size());
        if (program.equals("git") || program.equals("git.exe")) {
            int i = 0;
            while (i < rest.size() && rest.get(i).startsWith("-")) {
                i += VALUE_OPTIONS.contains(rest.get(i)) ? 2 : 1;
            }
            if (i >= rest.size()) {
                return Optional.empty();
            }
            String verb = rest.get(i);
            if (RECORDING.contains(verb)) {
                return Optional.of(RULE);
            }
            return PUTTING_BACK.contains(verb) && !onlyLooks(verb, rest.subList(i + 1, rest.size())) ? Optional.of(PUT_BACK_RULE) : Optional.empty();
        }
        if (program.equals("gh") || program.equals("gh.exe")) {
            int i = 0;
            while (i < rest.size() && rest.get(i).startsWith("-")) {
                i += GH_VALUE_OPTIONS.contains(rest.get(i)) ? 2 : 1;
            }
            if (i >= rest.size() || !rest.get(i).equals("release")) {
                return Optional.empty();
            }
            i++;
            while (i < rest.size() && rest.get(i).startsWith("-")) {
                i += GH_VALUE_OPTIONS.contains(rest.get(i)) ? 2 : 1;
            }
            return i < rest.size() && List.of("create", "upload", "edit", "delete").contains(rest.get(i)) ? Optional.of(RULE) : Optional.empty();
        }
        // a shell handed a line of its own runs that line
        int line = rest.indexOf("-c");
        return List.of("sh", "bash", "zsh", "dash", "ksh").contains(program) && line >= 0 && line + 1 < rest.size()
            ? refusal(rest.get(line + 1)) : Optional.empty();
    }

    /** Whether this use of a putting-back command changes nothing: a stash that is only listed or shown, a clean that only says what it would take. */
    private static boolean onlyLooks(String verb, List<String> arguments) {
        if (verb.equals("stash")) {
            return !arguments.isEmpty() && (arguments.get(0).equals("list") || arguments.get(0).equals("show"));
        }
        if (verb.equals("clean")) {
            return arguments.stream().anyMatch(word -> word.equals("--dry-run") || word.startsWith("-") && !word.startsWith("--") && word.contains("n"));
        }
        return false;
    }
}
