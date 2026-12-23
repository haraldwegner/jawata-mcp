package org.jawata.cpp;

import java.nio.file.Path;
import java.util.Optional;

import org.eclipse.core.resources.IFile;
import org.jawata.spi.lang.ChangePaths;

/** The empty C++ change paths: a changed path is named as it is, and no modified element names a file yet. */
final class CppChangePaths implements ChangePaths {

    @Override
    public String display(Path absolute) {
        return absolute.toString();
    }

    @Override
    public Optional<IFile> fileOf(Object modifiedElement) {
        return Optional.empty();
    }
}
