package org.jawata.spi.lang;

/**
 * The rule a language sets for the agent program's own editors and readers on its files: who may write a file, whether reads go
 * through jawata, and whether a shell write is watched.
 */
public record EditingRule(OwnEditor ownEditor, OwnReaders ownReaders, boolean shellWritesWatched) {

    /** How the program's own editors may write the language's files. */
    public enum OwnEditor { FREE, AUTHORING_ONLY }

    /** How the program's own readers may read the language's files. */
    public enum OwnReaders { FREE, THROUGH_JAWATA }

    /** The rule of a language with no restriction. */
    public static final EditingRule FREE = new EditingRule(OwnEditor.FREE, OwnReaders.FREE, false);

    /** The rule of Java: its files are written only by authoring, read through jawata, and a shell write is watched. */
    public static final EditingRule JAVA = new EditingRule(OwnEditor.AUTHORING_ONLY, OwnReaders.THROUGH_JAWATA, true);
}
