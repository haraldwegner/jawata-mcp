package org.jawata.mcp.engine;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.jawata.spi.lang.ProviderContext;

/**
 * The languages the engine has bound now, each with its loaded workspace and the names of its build files. Immutable. The verdict of a
 * tool call is decided here, from the tool's languages, whether the tool requires a project, the places it names and the loading state;
 * no tool type is known to it.
 */
public final class BoundLanguages {

    /** One bound language: its name, the workspace it holds, and the names of the files that make a folder a project of it. */
    public record Bound(String language, LoadedWorkspace workspace, Set<String> buildFiles) {
    }

    private final List<Bound> bounds;
    private final List<LanguageProvider> providers;

    private BoundLanguages(List<Bound> bounds, List<LanguageProvider> providers) {
        this.bounds = List.copyOf(bounds);
        this.providers = List.copyOf(providers);
    }

    /**
     * The languages the board's providers are bound to at the moment of the call. A provider's build-file names are its declared
     * source extensions that do not start with a dot.
     */
    public static BoundLanguages over(EngineWhiteboard board, ProviderContext context) {
        List<Bound> out = new ArrayList<>();
        List<LanguageProvider> bound = new ArrayList<>();
        for (LanguageProvider provider : board.providers()) {
            LoadedWorkspace workspace = provider.workspace(context).orElse(LoadedWorkspace.NONE);
            Set<String> buildFiles = new TreeSet<>();
            for (String extension : provider.sourceExtensions()) {
                if (!extension.startsWith(".")) {
                    buildFiles.add(extension);
                }
            }
            out.add(new Bound(provider.language(), workspace, buildFiles));
            bound.add(provider);
        }
        return new BoundLanguages(out, bound);
    }

    /**
     * The provider that owns an absolute place: the one whose bound workspace has the deepest project root holding the place. A tie
     * between two different providers at that depth, a relative place, or no holder answers empty. The place need not exist yet.
     */
    public java.util.Optional<LanguageProvider> ownerOf(Path place) {
        if (!place.isAbsolute()) {
            return java.util.Optional.empty();
        }
        Path target = place.toAbsolutePath().normalize();
        LanguageProvider best = null;
        int bestDepth = -1;
        boolean tie = false;
        for (int i = 0; i < bounds.size(); i++) {
            for (ProjectInfo project : bounds.get(i).workspace().projects()) {
                Path root = project.root().toAbsolutePath().normalize();
                if (!underRoot(target, root)) {
                    continue;
                }
                int depth = root.getNameCount();
                if (depth > bestDepth) {
                    best = providers.get(i);
                    bestDepth = depth;
                    tie = false;
                } else if (depth == bestDepth && providers.get(i) != best) {
                    tie = true;
                }
            }
        }
        return tie ? java.util.Optional.empty() : java.util.Optional.ofNullable(best);
    }

    /** Whether a place lies under a project root: the one predicate both the verdict and the owner of a place use. */
    private static boolean underRoot(Path place, Path root) {
        return place.startsWith(root);
    }

    /** The bound languages, in the order given. */
    public List<Bound> bounds() {
        return bounds;
    }

    /**
     * The verdict for a tool call. A tool with no language applies; whether a tool needs a project at all is decided before the question is asked. Otherwise each tool language
     * is judged: no project means no project of that language; with projects, a place that exists and is absolute narrows the answer to
     * the projects whose root holds it, and a place under no root is refused. A loading or failed state replaces only a refusal: when
     * some language applies the verdict is APPLIES whatever the state is. The engine's loading state is also LOADING while a language is
     * unbound or while the boot still loads with projects already present, so a Java window with projects must be answered, not held.
     */
    public Applicability verdictFor(Set<String> toolLanguages, List<Path> places, ProjectLoadingState loading) {
        List<String> tools = toolLanguages.stream().sorted().toList();
        List<String> served = bounds.stream().map(Bound::language).sorted().toList();
        if (tools.isEmpty()) {
            return new Applicability(Applicability.Kind.APPLIES, tools, served, List.of(), null, null, Map.of(), Map.of());
        }
        List<Path> existing = places.stream().filter(Path::isAbsolute).filter(p -> Files.exists(p)).toList();
        Map<String, Map<String, Object>> perLanguage = new LinkedHashMap<>();
        Map<String, List<String>> searched = new LinkedHashMap<>();
        List<String> here = new ArrayList<>();
        Applicability.Reason firstReason = null;
        String firstPlace = null;
        for (String tool : tools) {
            List<ProjectInfo> projects = bounds.stream()
                    .filter(b -> b.language().equals(tool))
                    .findFirst()
                    .map(b -> b.workspace().projects())
                    .orElse(List.of());
            java.util.Optional<Applicability.Reason> reason = reasonFor(projects, existing);
            if (reason.isEmpty()) {
                here.add(tool);
                perLanguage.put(tool, Map.of("applies", true));
                searched.put(tool, projects.stream().map(ProjectInfo::key).toList());
            } else {
                perLanguage.put(tool, Map.of("applies", false, "reason", reason.get().published()));
                if (firstReason == null) {
                    firstReason = reason.get();
                    firstPlace = firstReason == Applicability.Reason.OUTSIDE_EVERY_PROJECT_OF_LANGUAGE ? existing.get(0).toString() : null;
                }
            }
        }
        if (!here.isEmpty()) {
            return new Applicability(Applicability.Kind.APPLIES, tools, served, here, null, null, perLanguage, searched);
        }
        if (loading == ProjectLoadingState.LOADING) {
            return new Applicability(Applicability.Kind.LOADING, tools, served, List.of(), null, null, perLanguage, searched);
        }
        if (loading == ProjectLoadingState.FAILED) {
            return new Applicability(Applicability.Kind.FAILED, tools, served, List.of(), null, null, perLanguage, searched);
        }
        return new Applicability(Applicability.Kind.NOT_APPLICABLE, tools, served, List.of(), firstReason, firstPlace,
                perLanguage, searched);
    }

    /**
     * Empty when a language with these projects applies to these places, otherwise the reason it does not. A place applies when it lies
     * under a project's root, or when it holds one: a folder above a project (a Java tool called with the folder a project lies in) must
     * not be refused as outside, and a place equal to a root applies already.
     */
    private static java.util.Optional<Applicability.Reason> reasonFor(List<ProjectInfo> projects, List<Path> existing) {
        if (projects.isEmpty()) {
            return java.util.Optional.of(Applicability.Reason.NO_PROJECT_OF_LANGUAGE);
        }
        if (existing.isEmpty()) {
            return java.util.Optional.empty();
        }
        for (Path place : existing) {
            for (ProjectInfo project : projects) {
                if (underRoot(place, project.root()) || project.root().startsWith(place)) {
                    return java.util.Optional.empty();
                }
            }
        }
        return java.util.Optional.of(Applicability.Reason.OUTSIDE_EVERY_PROJECT_OF_LANGUAGE);
    }
}
