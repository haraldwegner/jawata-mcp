package org.jawata.spi.lang;

/**
 * Where a symbol is asked for: by its name, or by a file position. A position the caller did not give is carried as a null file path
 * and -1 for line and column.
 */
public sealed interface SymbolAddress permits SymbolAddress.Named, SymbolAddress.At {

    /** A symbol asked for by its name. */
    record Named(String name) implements SymbolAddress {
    }

    /** A symbol asked for by a file position. */
    record At(String filePath, int line, int column) implements SymbolAddress {
    }
}
