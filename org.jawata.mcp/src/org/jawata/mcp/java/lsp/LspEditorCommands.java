package org.jawata.mcp.java.lsp;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.jawata.core.IJdtService;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * S10c-4: the table of the editor-only commands the engine serves itself, rather than through a published tool. The language server
 * lists the table's command ids in its {@code executeCommandProvider} and sends each of them here before it falls through to the
 * navigation tools. The table starts with {@code jawata.pasteJavaFile}, which sets the package line of a pasted Java file; it
 * then serves the four source-path commands of {@link LspSourcePathCommands} and the module-info command of
 * {@link LspModuleInfoCommand}, both answered over the engine's Java model.
 */
final class LspEditorCommands {

    /** The id of the command that fixes the package line of a Java file the editor has just pasted into a folder. */
    static final String PASTE_JAVA_FILE = "jawata.pasteJavaFile";

    private final LspFileOperations fileOperations;

    /** The source-path commands, answered over the engine's Java model at each ask. */
    private final LspSourcePathCommands sourcePaths;

    /** The module-info command, answered over the engine's Java model at each ask. */
    private final LspModuleInfoCommand moduleInfo;

    /**
     * The table over the file operations and the engine's Java model that answer the editor-only commands.
     *
     * @param fileOperations the file operations the paste command is answered by
     * @param service the engine's Java model at each ask; it may answer null while no model is loaded
     */
    LspEditorCommands(LspFileOperations fileOperations, Supplier<IJdtService> service) {
        this.fileOperations = fileOperations;
        this.sourcePaths = new LspSourcePathCommands(service);
        this.moduleInfo = new LspModuleInfoCommand(service);
    }

    /**
     * The command ids the table serves: the paste id first, then the four source-path ids in their order, then the
     * module-info id.
     *
     * @return the ids, each naming one editor-only command
     */
    List<String> names() {
        List<String> names = new ArrayList<>(List.of(PASTE_JAVA_FILE));
        names.addAll(sourcePaths.names());
        names.addAll(moduleInfo.names());
        return names;
    }

    /**
     * Whether the table serves the command id.
     *
     * @param command the id a request names
     * @return true when the table answers the id itself
     */
    boolean serves(String command) {
        return names().contains(command);
    }

    /**
     * Runs a command the table serves and answers what the command answers: the paste id goes to the file operations, a
     * source-path or module-info id to its command over the engine's Java model.
     *
     * @param command the id the table serves, as {@link #serves(String)} accepts it
     * @param argument the command's first argument
     * @return the command's answer, a WorkspaceEdit, a map with {@code ok} or null
     */
    Object run(String command, JsonNode argument) {
        if (PASTE_JAVA_FILE.equals(command)) {
            return fileOperations.pasteJavaFile(argument);
        }
        if (sourcePaths.serves(command)) {
            return sourcePaths.run(command, argument);
        }
        if (moduleInfo.serves(command)) {
            return moduleInfo.run(command, argument);
        }
        throw new IllegalArgumentException("no editor command serves " + command);
    }
}
