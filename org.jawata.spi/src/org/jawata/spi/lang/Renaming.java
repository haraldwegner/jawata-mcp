package org.jawata.spi.lang;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.ltk.core.refactoring.Change;

/**
 * The rename one language prepares for one symbol: the change the engine applies through its gate, the files that change touches and
 * a one-line summary. A name the language refuses is thrown as a {@link RenameRefused} carrying the language's own sentence.
 */
@FunctionalInterface
public interface Renaming {

    /** Prepares the rename of the symbol at the address to the new name, without applying it. */
    Prepared rename(SymbolAddress at, String newName);

    /** The prepared rename: the change to apply, the files it writes and its summary. */
    record Prepared(Change change, List<Path> files, String summary) {
    }
}
