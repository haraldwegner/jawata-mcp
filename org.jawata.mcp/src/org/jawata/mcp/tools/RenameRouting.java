package org.jawata.mcp.tools;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.engine.ProviderPorts;

/**
 * The three ports the rename router holds, taken from the engine's {@link ProviderPorts}: the owner's route of a file (its language
 * and its renaming), the change context of a set of files, and the languages whose providers offer a renaming. Names no Java type.
 *
 * @param route            the owner's route of a file string, or nothing when no bound language owns it
 * @param changes          the change context of the files, or null when none or several languages own them
 * @param renamingLanguages the languages, in bind order, whose providers offer a renaming
 */
public record RenameRouting(Function<String, Optional<ProviderPorts.RenameRoute>> route,
                            Function<List<String>, ChangeContext> changes,
                            Supplier<List<String>> renamingLanguages) {
}
