package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * E12 (28i-PM-9), the editor's "Java Projects" category: {@link LspProjects} lists only the loaded projects that have at least one package
 * fragment root of kind source. A project whose folder holds no source root (plans, chat, fixtures with no Java) is left out.
 */
class LspProjectsOnlySourceTest {

    /** A package fragment root of the given kind, named and pathed, with no children: all the listing reads of a root. */
    private static IPackageFragmentRoot root(int kind, String name) {
        return (IPackageFragmentRoot) Proxy.newProxyInstance(IPackageFragmentRoot.class.getClassLoader(),
            new Class<?>[] {IPackageFragmentRoot.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getKind" -> kind;
                case "getElementName" -> name;
                case "getPath" -> Path.of("/work/" + name);
                case "getChildren" -> new IJavaElement[0];
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    /** A Java project that answers the roots it was given. */
    private static IJavaProject javaProject(IPackageFragmentRoot... roots) {
        return (IJavaProject) Proxy.newProxyInstance(IJavaProject.class.getClassLoader(), new Class<?>[] {IJavaProject.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getPackageFragmentRoots" -> roots;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    /** A loaded project under a key and a folder, holding the given Java project. */
    private static LoadedProject loaded(String key, IJavaProject java) {
        return new LoadedProject(key, Path.of("/work/" + key), java, null, null, Instant.EPOCH, 0, 0, List.of(), null, List.of(), List.of());
    }

    /** A stand-in of the workspace service that answers the given loaded projects. */
    private static IJdtService service(List<LoadedProject> projects) {
        return (IJdtService) Proxy.newProxyInstance(IJdtService.class.getClassLoader(), new Class<?>[] {IJdtService.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "allProjects" -> projects;
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listed(IJdtService jdt) throws Exception {
        return (List<Map<String, Object>>) new LspProjects(() -> jdt).projects(null);
    }

    private static List<Object> namesOf(List<Map<String, Object>> rows) {
        List<Object> names = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            names.add(row.get("name"));
        }
        return names;
    }

    @Test
    @DisplayName("over two loaded projects, one with a source root and one with none, only the project with a source root is listed")
    void listsOnlyTheProjectThatHasASourceRoot() throws Exception {
        LoadedProject withSource = loaded("jawata-core", javaProject(root(IPackageFragmentRoot.K_SOURCE, "src")));
        LoadedProject withoutSource = loaded("jawata-plans", javaProject(root(IPackageFragmentRoot.K_BINARY, "lib.jar")));

        List<Map<String, Object>> rows = listed(service(List.of(withSource, withoutSource)));

        assertEquals(List.of("jawata-core"), namesOf(rows));
    }

    @Test
    @DisplayName("a workspace whose only loaded project has no source root answers an empty list of projects")
    void aWorkspaceWithoutAnySourceRootAnswersEmpty() throws Exception {
        LoadedProject withoutSource = loaded("jawata-chat", javaProject(root(IPackageFragmentRoot.K_BINARY, "lib.jar")));

        List<Map<String, Object>> rows = listed(service(List.of(withoutSource)));

        assertTrue(rows.isEmpty(), namesOf(rows).toString());
    }

    @Test
    @DisplayName("with no workspace loaded the answer stays the empty list of projects")
    void noWorkspaceLoadedAnswersEmpty() throws Exception {
        List<Map<String, Object>> rows = listed(null);

        assertTrue(rows.isEmpty(), namesOf(rows).toString());
    }
}
