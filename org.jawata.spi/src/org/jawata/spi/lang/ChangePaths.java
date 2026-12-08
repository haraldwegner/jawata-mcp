package org.jawata.spi.lang;

import java.nio.file.Path;
import java.util.Optional;

import org.eclipse.core.resources.IFile;

/**
 * How a language names the files a change touches: the path string every answer shows, and the file behind an element a change
 * reports as modified when that element is the language's own (Java: a compilation unit). A plain {@link IFile} needs no language.
 */
public interface ChangePaths {

    /** The path every answer and every compile-check key shows for this file. */
    String display(Path absolute);

    /** The file behind a modified element of this language's own kind; empty for anything else. */
    Optional<IFile> fileOf(Object modifiedElement);

    /**
     * Whether a file is what a build writes rather than a change (28hb-101, M6a): a change's listener hears the whole workspace, so a build
     * running beside the change put its outputs into the change's files. With no language, a derived resource or a compiled class file;
     * a language adds its own output folders.
     */
    default boolean writtenByABuild(IFile file) {
        return file.isDerived() || "class".equals(file.getFileExtension());
    }

    /** No language: the absolute path as it is, and no element of its own. */
    ChangePaths ABSOLUTE = new ChangePaths() {
        @Override
        public String display(Path absolute) {
            return absolute.toString();
        }

        @Override
        public Optional<IFile> fileOf(Object modifiedElement) {
            return Optional.empty();
        }
    };
}
