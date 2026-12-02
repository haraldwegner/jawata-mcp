package org.jawata.mcp.tools.shared;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.util.stream.Stream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.TextFileChange;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.ReplaceEdit;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.mcp.change.ExternalTextChange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MapperXmlRename {

    private static final Logger log = LoggerFactory.getLogger(MapperXmlRename.class);

    private static final List<String> MYBATIS_TYPES =
        List.of("org.apache.ibatis.session.SqlSession", "org.apache.ibatis.annotations.Mapper");
    private static final List<String> BUILD_FILES = List.of("pom.xml", "build.gradle", "build.gradle.kts");
    private static final Pattern MYBATIS_ARTIFACT = Pattern.compile(
        "<dependency>(?:(?!</dependency>).)*?<artifactId>[^<]*mybatis[^<]*</artifactId>|[\"'][^\"'\n]*:[^\"'\n]*mybatis[^\"'\n]*[\"']",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern MASKED = Pattern.compile("<!--.*?-->|<!\\[CDATA\\[.*?]]>", Pattern.DOTALL);
    private static final Pattern MAPPER_NAMESPACE =
        Pattern.compile("<mapper\\b[^>]*?\\snamespace\\s*=\\s*([\"'])(.*?)\\1", Pattern.DOTALL);
    private static final Pattern STATEMENT =
        Pattern.compile("<(?:select|insert|update|delete)\\b[^>]*?\\sid\\s*=\\s*([\"'])(.*?)\\1", Pattern.DOTALL);

    public record Outcome(boolean checked, List<Change> changes, List<String> files, List<String> warnings, List<String> refusals) {
        public static Outcome none() {
            return new Outcome(false, List.of(), List.of(), List.of(), List.of());
        }
    }

    private MapperXmlRename() {
    }

    public static Outcome of(IJdtService service, IMethod method, String newName) {
        try {
            IType declaring = method.getDeclaringType();
            if (declaring == null || method.isConstructor() || !declaring.isInterface()) {
                return Outcome.none();
            }
            Set<Path> roots = roots(service);
            if (roots.isEmpty()) {
                return Outcome.none();
            }
            return scan(xmlFiles(roots), method, declaring, newName);
        } catch (JavaModelException | IOException e) {
            log.warn("mapper XML scan failed for {}: {}", method.getElementName(), e.getMessage());
            return new Outcome(true, List.of(), List.of(), List.of(
                "Could not check MyBatis mapper XML for '" + method.getElementName() + "': " + e.getMessage()
                    + ". Statement ids bound to this method by name were not verified."), List.of());
        }
    }

    private static Outcome scan(List<Path> xmlFiles, IMethod method, IType declaring, String newName)
            throws JavaModelException {
        String oldName = method.getElementName();
        Set<String> namespaces = new LinkedHashSet<>();
        namespaces.add(declaring.getFullyQualifiedName('.'));
        namespaces.add(declaring.getFullyQualifiedName('$'));
        boolean overloaded = false;
        for (IMethod sibling : declaring.getMethods()) {
            if (sibling.getElementName().equals(oldName) && !sibling.isSimilar(method)) {
                overloaded = true;
            }
        }

        List<Change> changes = new ArrayList<>();
        List<String> files = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<String> refusals = new ArrayList<>();
        Pattern qualifiedUse = Pattern.compile("(?<![\\w.$])(?:"
            + String.join("|", namespaces.stream().map(Pattern::quote).toList())
            + ")\\." + Pattern.quote(oldName) + "(?![\\w$])");

        for (Path file : xmlFiles) {
            String text;
            try {
                text = read(file);
            } catch (IOException e) {
                warnings.add("Could not read " + file.getFileName() + " as UTF-8 to check for MyBatis statements: " + e.getMessage());
                continue;
            }
            if (!text.contains(oldName)) {
                continue;
            }
            String masked = mask(text);
            String where = file.toString();
            Matcher ns = MAPPER_NAMESPACE.matcher(masked);
            boolean bound = ns.find() && namespaces.contains(ns.group(2).trim());
            if (bound) {
                applyToMapper(file, where, ns.group(2).trim(), text, masked, oldName, newName, overloaded, changes, files, warnings, refusals);
            }
            Matcher use = qualifiedUse.matcher(masked);
            if (use.find()) {
                warnings.add(where + " refers to '" + declaring.getElementName() + "." + oldName
                    + "' by qualified statement id; update that reference to '" + newName + "' by hand.");
            }
        }
        return new Outcome(true, changes, files, warnings, refusals);
    }

    private static void applyToMapper(Path file, String where, String namespace, String text, String masked, String oldName, String newName,
            boolean overloaded, List<Change> changes, List<String> files, List<String> warnings, List<String> refusals) {
        List<Integer> ids = statementIds(masked, oldName);
        if (ids.isEmpty()) {
            return;
        }
        if (overloaded) {
            refusals.add("statement '" + namespace + "." + oldName + "' in " + where);
            return;
        }
        if (!statementIds(masked, newName).isEmpty()) {
            warnings.add(where + " already has a statement '" + newName + "'; the XML id '" + oldName
                + "' was left unchanged.");
            return;
        }
        String label = "update MyBatis statement id in " + file.getFileName();
        IFile resource = workspaceFile(file);
        if (resource == null) {
            StringBuilder updated = new StringBuilder(text);
            for (int i = ids.size() - 1; i >= 0; i--) {
                updated.replace(ids.get(i), ids.get(i) + oldName.length(), newName);
            }
            changes.add(new ExternalTextChange(file, text, updated.toString(), label, ids.size()));
            files.add(where);
            return;
        }
        TextFileChange change = new TextFileChange(label, resource);
        List<Integer> current;
        try {
            current = statementIds(mask(change.getCurrentContent(new NullProgressMonitor())), oldName);
        } catch (CoreException e) {
            warnings.add("Could not read " + where + " to rename its MyBatis statement '" + oldName + "': " + e.getMessage());
            return;
        }
        if (current.isEmpty()) {
            return;
        }
        MultiTextEdit edit = new MultiTextEdit();
        for (int offset : current) {
            edit.addChild(new ReplaceEdit(offset, oldName.length(), newName));
        }
        change.setEdit(edit);
        changes.add(change);
        files.add(where);
    }

    private static List<Integer> statementIds(String masked, String name) {
        List<Integer> offsets = new ArrayList<>();
        Matcher statement = STATEMENT.matcher(masked);
        while (statement.find()) {
            String raw = statement.group(2);
            if (raw.trim().equals(name)) {
                offsets.add(statement.start(2) + raw.length() - raw.stripLeading().length());
            }
        }
        return offsets;
    }

    private static IFile workspaceFile(Path file) {
        for (IFile resource : ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(file.toAbsolutePath().toUri())) {
            try {
                if (!resource.isSynchronized(IResource.DEPTH_ZERO)) {
                    resource.refreshLocal(IResource.DEPTH_ZERO, new NullProgressMonitor());
                }
            } catch (CoreException e) {
                log.debug("could not refresh {}: {}", resource.getFullPath(), e.getMessage());
                continue;
            }
            if (resource.exists()) {
                return resource;
            }
        }
        return null;
    }

    private static Set<Path> roots(IJdtService service) throws JavaModelException {
        Set<Path> roots = new LinkedHashSet<>();
        for (LoadedProject project : service.allProjects()) {
            if (hasMyBatis(project.javaProject(), project.projectRoot())) {
                roots.addAll(project.resourceRoots());
            }
        }
        for (IJavaProject project : JavaCore.create(ResourcesPlugin.getWorkspace().getRoot()).getJavaProjects()) {
            IPath location = project.getProject().getLocation();
            if (location == null || !hasMyBatis(project, location.toFile().toPath())) {
                continue;
            }
            for (IPackageFragmentRoot root : project.getPackageFragmentRoots()) {
                if (root.getKind() == IPackageFragmentRoot.K_SOURCE && root.getResource() != null
                        && root.getResource().getLocation() != null) {
                    roots.add(root.getResource().getLocation().toFile().toPath());
                }
            }
        }
        return roots;
    }

    private static boolean hasMyBatis(IJavaProject project, Path root) {
        if (project != null && project.exists()) {
            try {
                for (String type : MYBATIS_TYPES) {
                    if (project.findType(type) != null) {
                        return true;
                    }
                }
            } catch (JavaModelException e) {
                log.debug("classpath lookup for MyBatis failed in {}: {}", project.getElementName(), e.getMessage());
            }
        }
        for (Path dir = root == null ? null : root.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            boolean anyBuildFile = false;
            for (String name : BUILD_FILES) {
                Path build = dir.resolve(name);
                if (!Files.isRegularFile(build)) {
                    continue;
                }
                anyBuildFile = true;
                try {
                    if (MYBATIS_ARTIFACT.matcher(mask(Files.readString(build, StandardCharsets.UTF_8))).find()) {
                        return true;
                    }
                } catch (IOException e) {
                    log.debug("could not read {} to look for MyBatis: {}", build, e.getMessage());
                }
            }
            if (!anyBuildFile) {
                break;
            }
        }
        return false;
    }

    private static List<Path> xmlFiles(Set<Path> roots) throws IOException {
        Set<Path> found = new LinkedHashSet<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(p -> p.getFileName().toString().endsWith(".xml") && Files.isRegularFile(p))
                    .filter(p -> !root.relativize(p).startsWith("target"))
                    .forEach(p -> found.add(p.toAbsolutePath().normalize()));
            }
        }
        return new ArrayList<>(found);
    }

    private static String read(Path file) throws IOException {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
        } catch (CharacterCodingException e) {
            throw new IOException("not valid UTF-8", e);
        }
    }

    private static String mask(String text) {
        Matcher m = MASKED.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(" ".repeat(m.end() - m.start())));
        }
        m.appendTail(out);
        return out.toString();
    }
}
