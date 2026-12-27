package org.jawata.spi.lang;

/** A rename a language refuses, carrying the language's own sentence as its message; an unchecked exception, as NavigationRefused is. */
public final class RenameRefused extends RuntimeException {

    public RenameRefused(String sentence) {
        super(sentence);
    }
}
