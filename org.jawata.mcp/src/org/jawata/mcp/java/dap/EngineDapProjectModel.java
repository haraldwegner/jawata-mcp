package org.jawata.mcp.java.dap;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.eclipse.core.resources.IResource;
import org.eclipse.jdt.core.Flags;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.Signature;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.mcp.java.RunnerClasspath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The debugger's project model over the engine's loaded projects (Sprint 28i, Stage 25, decision 22, item 4a): for a folder or file, the
 * loaded project whose location holds it, the classpath the test runner would run that project on (its own entries, without the dist's tool
 * jars), and each class of its source folders that declares {@code public static void main(String[])}, named as the running program names it.
 */
public final class EngineDapProjectModel implements DapProjectModel {

    private static final Logger log = LoggerFactory.getLogger(EngineDapProjectModel.class);

    private final Supplier<IJdtService> engine;

    /** @param engine the engine's Java model at each ask; it may answer null while no model is loaded */
    public EngineDapProjectModel(Supplier<IJdtService> engine) {
        this.engine = engine;
    }

    @Override
    public Optional<ProjectLaunch> holding(Path folderOrFile) {
        IJdtService model = engine.get();
        if (model == null || folderOrFile == null) {
            return Optional.empty();
        }
        Path wanted = folderOrFile.toAbsolutePath().normalize();
        LoadedProject holding = LoadedProject.owning(model.allProjects(), wanted);
        if (holding == null || holding.javaProject() == null) {
            return Optional.empty();
        }
        IJavaProject holder = holding.javaProject();
        RunnerClasspath.Assembled own = RunnerClasspath.projectClasspath(holder);
        if (own.isRefused()) {
            return Optional.empty();
        }
        String classpath = own.classpath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator));
        return Optional.of(new ProjectLaunch(classpath, mainClassesOf(holder)));
    }

    /** Every type in the source folders of {@code project} that declares {@code public static void main(String[])}. */
    private static List<MainClass> mainClassesOf(IJavaProject project) {
        List<MainClass> found = new ArrayList<>();
        try {
            for (IPackageFragmentRoot root : project.getPackageFragmentRoots()) {
                if (root.getKind() != IPackageFragmentRoot.K_SOURCE) {
                    continue;
                }
                for (IJavaElement child : root.getChildren()) {
                    if (child instanceof IPackageFragment fragment) {
                        for (ICompilationUnit unit : fragment.getCompilationUnits()) {
                            addMainTypesOf(unit, found);
                        }
                    }
                }
            }
        } catch (JavaModelException e) {
            log.debug("the model could not scan {} for main classes; listing those found so far", project.getElementName(), e);
        }
        return found;
    }

    private static void addMainTypesOf(ICompilationUnit unit, List<MainClass> found) throws JavaModelException {
        IResource resource = unit.getResource();
        if (resource == null || resource.getLocationURI() == null) {
            return;
        }
        for (IType type : unit.getAllTypes()) {
            if (declaresMain(type)) {
                found.add(new MainClass(type.getFullyQualifiedName('$'), Path.of(resource.getLocationURI())));
            }
        }
    }

    private static boolean declaresMain(IType type) throws JavaModelException {
        for (IMethod method : type.getMethods()) {
            if (!"main".equals(method.getElementName()) || !Flags.isPublic(method.getFlags()) || !Flags.isStatic(method.getFlags())
                    || !"V".equals(method.getReturnType()) || method.getParameterTypes().length != 1) {
                continue;
            }
            String parameter = Signature.toString(method.getParameterTypes()[0]);
            if (parameter.equals("String[]") || parameter.equals("java.lang.String[]")) {
                return true;
            }
        }
        return false;
    }
}
