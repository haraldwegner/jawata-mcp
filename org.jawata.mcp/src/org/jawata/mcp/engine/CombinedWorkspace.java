package org.jawata.mcp.engine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import org.jawata.spi.lang.LoadedWorkspace;

/**
 * The projects of every bound language, held as one workspace. Sprint 35a M8 slice D1: each call goes to the language that holds
 * the project it is about; a new folder goes to the language whose build file it holds.
 */
public final class CombinedWorkspace implements LoadedWorkspace {

    private final List<BoundLanguages.Bound> parts;

    public CombinedWorkspace(List<BoundLanguages.Bound> parts) {
        this.parts = List.copyOf(parts);
    }

    /** The workspace the given language parts answer as one: none, the one part itself, or the combination of several. */
    public static LoadedWorkspace of(List<BoundLanguages.Bound> parts) {
        if (parts.isEmpty()) {
            return LoadedWorkspace.NONE;
        }
        if (parts.size() == 1) {
            return parts.get(0).workspace();
        }
        return new CombinedWorkspace(parts);
    }

    @Override
    public List<ProjectInfo> projects() {
        List<ProjectInfo> all = new ArrayList<>();
        for (BoundLanguages.Bound b : parts) {
            all.addAll(b.workspace().projects());
        }
        return all;
    }

    @Override
    public Optional<ProjectInfo> project(String key) {
        for (BoundLanguages.Bound b : parts) {
            Optional<ProjectInfo> found = b.workspace().project(key);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<String> defaultProjectKey() {
        for (BoundLanguages.Bound b : parts) {
            Optional<String> key = b.workspace().defaultProjectKey();
            if (key.isPresent()) {
                return key;
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<Long> wasRecentlyDropped(String key) {
        for (BoundLanguages.Bound b : parts) {
            Optional<Long> when = b.workspace().wasRecentlyDropped(key);
            if (when.isPresent()) {
                return when;
            }
        }
        return Optional.empty();
    }

    /**
     * The folder's build file decides which language takes it, as the design says; the bind order only breaks a tie, and a folder
     * with no build file goes to the first language that already holds a project.
     */
    @Override
    public ProjectInfo addProjectAt(Path root) throws Exception {
        Path abs = root.toAbsolutePath().normalize();
        BoundLanguages.Bound target = null;
        for (BoundLanguages.Bound b : parts) {
            if (holdsBuildFile(b, abs)) {
                target = b;
                break;
            }
        }
        if (target == null) {
            target = firstHolding();
        }
        return target.workspace().addProjectAt(root);
    }

    @Override
    public boolean removeProject(String key) {
        for (BoundLanguages.Bound b : parts) {
            if (b.workspace().removeProject(key)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void reresolveWorkspace() {
        for (BoundLanguages.Bound b : parts) {
            b.workspace().reresolveWorkspace();
        }
    }

    @Override
    public String display(Path path) {
        return routeByPath(path.toAbsolutePath().normalize()).workspace().display(path);
    }

    /** A relative path is read against the first language that holds a project, the only place one can mean something. */
    @Override
    public Path resolvePath(String path) {
        Path asGiven = Path.of(path);
        if (asGiven.isAbsolute()) {
            return routeByPath(asGiven.normalize()).workspace().resolvePath(path);
        }
        return firstHolding().workspace().resolvePath(path);
    }

    @Override
    public List<ProblemInfo> problems() {
        List<ProblemInfo> all = new ArrayList<>();
        for (BoundLanguages.Bound b : parts) {
            all.addAll(b.workspace().problems());
        }
        return all;
    }

    @Override
    public LoadedWorkspace scoped(String key) {
        for (BoundLanguages.Bound b : parts) {
            if (b.workspace().project(key).isPresent()) {
                LoadedWorkspace view = b.workspace().scoped(key);
                if (view != null) {
                    return view;
                }
            }
        }
        return null;
    }

    @Override
    public int unitCount(String key) {
        for (BoundLanguages.Bound b : parts) {
            if (b.workspace().project(key).isPresent()) {
                return b.workspace().unitCount(key);
            }
        }
        return 0;
    }

    @Override
    public List<String> projectsHoldingType(String typeName) {
        TreeSet<String> keys = new TreeSet<>();
        for (BoundLanguages.Bound b : parts) {
            keys.addAll(b.workspace().projectsHoldingType(typeName));
        }
        return List.copyOf(keys);
    }

    @Override
    public List<String> projectsHoldingPackage(String packageName) {
        TreeSet<String> keys = new TreeSet<>();
        for (BoundLanguages.Bound b : parts) {
            keys.addAll(b.workspace().projectsHoldingPackage(packageName));
        }
        return List.copyOf(keys);
    }

    private static boolean holdsBuildFile(BoundLanguages.Bound b, Path folder) {
        for (String name : b.buildFiles()) {
            if (Files.isRegularFile(folder.resolve(name))) {
                return true;
            }
        }
        return false;
    }

    /** The first language that holds a project, or the first language when none does. */
    private BoundLanguages.Bound firstHolding() {
        for (BoundLanguages.Bound b : parts) {
            if (!b.workspace().projects().isEmpty()) {
                return b;
            }
        }
        return parts.get(0);
    }

    /** The language holding the deepest project root that the absolute path lies under; else the first language holding a project. */
    private BoundLanguages.Bound routeByPath(Path abs) {
        BoundLanguages.Bound best = null;
        int depth = -1;
        for (BoundLanguages.Bound b : parts) {
            for (ProjectInfo p : b.workspace().projects()) {
                Path root = p.root().toAbsolutePath().normalize();
                if (abs.startsWith(root) && root.getNameCount() > depth) {
                    best = b;
                    depth = root.getNameCount();
                }
            }
        }
        return best != null ? best : firstHolding();
    }
}
