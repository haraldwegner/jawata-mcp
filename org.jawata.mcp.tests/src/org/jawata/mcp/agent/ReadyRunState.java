package org.jawata.mcp.agent;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import org.jawata.mcp.learn.ApprovedPlan;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;

/**
 * The ready state the F9 window test starts an engine from: a project record in an empty folder, with the sprint "28j", its stage "1"
 * (titled "One", from the plan), the sprint's approved plan document, and the stage marked by the person. It writes with the engine's own
 * writers, so the engine reads it exactly as it reads a record of its own. The folder is both the engine's data folder and its plans folder
 * (the engine started on it must have the setting jawata.plans.folder set to that same folder), and the record is kept in
 * {@code <folder>/project-control.json}. It does NOT write a plan: the plan with its open step is
 * entered later by the chat itself, through the engine's plan_steps tool, which records the chat as its owner.
 */
public final class ReadyRunState {

    /** The sprint the ready state holds. */
    static final String SPRINT = "28j";

    /** The stage of the sprint that the person marks. */
    static final String STAGE = "1";

    /** The title of the stage. */
    static final String STAGE_TITLE = "One";

    /** Where the stage came from, as the record shows it. */
    static final String STAGE_ORIGIN = "from the plan";

    /** The exit code for a folder the program refuses to write into. */
    static final int REFUSED_CODE = 2;

    private ReadyRunState() {
    }

    /**
     * Starts the program from the command line: its one argument is the absolute path of an empty folder that will be an engine's data
     * folder. The exit code of {@link #run(String[], PrintStream)} is passed on to the system.
     *
     * @param args the folder to write the ready state into
     */
    public static void main(String[] args) {
        System.exit(run(args, System.out));
    }

    /**
     * Writes the ready state into the folder named by {@code args[0]}, which is both the engine's data folder and its plans folder, so the
     * record is kept in {@code <folder>/project-control.json}, and prints one line: {@code READY <folder>} when it has written it,
     * or {@code REFUSED <reason>} when the folder does not exist, is not a folder, or is not empty, in which case nothing is written.
     *
     * @param args one element: the absolute path of an empty folder
     * @param out where the one line is printed
     * @return 0 when the ready state was written, 2 when the folder was refused
     */
    public static int run(String[] args, PrintStream out) {
        if (args.length != 1) {
            out.println("REFUSED give exactly one folder: the absolute path of an empty folder");
            return REFUSED_CODE;
        }
        Path folder = Path.of(args[0]);
        if (!Files.isDirectory(folder)) {
            out.println("REFUSED " + folder + " is not an existing folder");
            return REFUSED_CODE;
        }
        if (!isEmpty(folder)) {
            out.println("REFUSED " + folder + " is not empty");
            return REFUSED_CODE;
        }
        ProjectRecord record = ProjectRecord.placed(folder, folder.toString());
        Sprint sprint = record.addSprint(SPRINT);
        sprint.addStage(STAGE, "", STAGE_TITLE, STAGE_ORIGIN, "", false, "");
        ApprovedPlan.heldBy(sprint, folder);
        sprint.mark(Channel.HOST, STAGE);
        out.println("READY " + folder);
        return 0;
    }

    /**
     * Tells whether the folder holds no entries at all.
     *
     * @param folder an existing folder
     * @return true when the folder has no entries
     */
    private static boolean isEmpty(Path folder) {
        try (Stream<Path> entries = Files.list(folder)) {
            return entries.findAny().isEmpty();
        } catch (IOException unreadable) {
            return false;
        }
    }
}
