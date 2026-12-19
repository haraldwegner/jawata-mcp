package org.jawata.mcp.java;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.jawata.core.IJdtService;
import org.jawata.core.ModelSource;
import org.jawata.spi.lang.LoadedWorkspace;

/**
 * What the Java provider answers as its workspace while it holds no model (R1.1 row 5.5b, audit R2-1): it holds no project, as
 * {@link LoadedWorkspace#NONE} holds none, but a project added to it is opened through the provider's {@link ModelSource}, which is
 * what brings the first project in. Without it an add to a running engine with no Java model reached {@code NONE} and failed with
 * "no language is loaded", because only {@code load_project} ever opened the model.
 *
 * <p>Every query answers as {@code NONE} does, so a language bound with this workspace stays a language with no project: the Java
 * tools still answer NOT_APPLICABLE until the add has opened one.</p>
 */
final class OpensOnAddWorkspace implements LoadedWorkspace {

    private final ModelSource source;

    OpensOnAddWorkspace(ModelSource source) {
        this.source = source;
    }

    @Override
    public ProjectInfo addProjectAt(Path root) throws Exception {
        IJdtService opened = source.open(root);
        Path wanted = root.toAbsolutePath().normalize();
        Optional<ProjectInfo> named = opened.projects().stream()
            .filter(project -> project.root().toAbsolutePath().normalize().equals(wanted)).findFirst();
        return named.or(() -> opened.defaultProjectKey().flatMap(opened::project))
            .orElseThrow(() -> new IllegalStateException("the open of " + root + " installed no project"));
    }

    @Override
    public List<ProjectInfo> projects() {
        return NONE.projects();
    }

    @Override
    public Optional<ProjectInfo> project(String key) {
        return NONE.project(key);
    }

    @Override
    public Optional<String> defaultProjectKey() {
        return NONE.defaultProjectKey();
    }

    @Override
    public Optional<Long> wasRecentlyDropped(String key) {
        return NONE.wasRecentlyDropped(key);
    }

    @Override
    public boolean removeProject(String key) {
        return NONE.removeProject(key);
    }

    @Override
    public void reresolveWorkspace() {
        NONE.reresolveWorkspace();
    }

    @Override
    public String display(Path path) {
        return NONE.display(path);
    }

    @Override
    public Path resolvePath(String path) {
        return NONE.resolvePath(path);
    }

    @Override
    public List<ProblemInfo> problems() {
        return NONE.problems();
    }

    @Override
    public LoadedWorkspace scoped(String key) {
        return NONE.scoped(key);
    }

    @Override
    public int unitCount(String key) {
        return NONE.unitCount(key);
    }
}
