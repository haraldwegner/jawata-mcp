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

import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.ltk.core.refactoring.Change;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;
import org.jawata.mcp.change.ExternalTextChange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MapperXmlRename {

    private static final Logger log = LoggerFactory.getLogger(MapperXmlRename.class);

    private static final Pattern MASKED = Pattern.compile("<!--.*?-->|<!\\[CDATA\\[.*?]]>", Pattern.DOTALL);
    private static final Pattern MAPPER_NAMESPACE =
        Pattern.compile("<mapper\\b[^>]*?\\snamespace\\s*=\\s*([\"'])(.*?)\\1", Pattern.DOTALL);
    private static final Pattern STATEMENT =
        Pattern.compile("<(?:select|insert|update|delete)\\b[^>]*?\\sid\\s*=\\s*([\"'])(.*?)\\1", Pattern.DOTALL);

    public record Outcome(boolean checked, List<Change> changes, List<String> files, List<String> warnings) {
        public static Outcome none() {
            return new Outcome(false, List.of(), List.of(), List.of());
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
            return scan(service, method, declaring, newName);
        } catch (JavaModelException | IOException e) {
            log.warn("mapper XML scan failed for {}: {}", method.getElementName(), e.getMessage());
            return new Outcome(true, List.of(), List.of(), List.of(
                "Could not check MyBatis mapper XML for '" + method.getElementName() + "': " + e.getMessage()
                    + ". Statement ids bound to this method by name were not verified."));
        }
    }

    private static Outcome scan(IJdtService service, IMethod method, IType declaring, String newName)
            throws JavaModelException, IOException {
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
        Pattern qualifiedUse = Pattern.compile("(?<![\\w.$])(?:"
            + String.join("|", namespaces.stream().map(Pattern::quote).toList())
            + ")\\." + Pattern.quote(oldName) + "(?![\\w$])");

        for (Path file : xmlFiles(service)) {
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
                applyToMapper(file, where, text, masked, oldName, newName, overloaded, changes, files, warnings);
            }
            Matcher use = qualifiedUse.matcher(masked);
            if (use.find()) {
                warnings.add(where + " refers to '" + declaring.getElementName() + "." + oldName
                    + "' by qualified statement id; update that reference to '" + newName + "' by hand.");
            }
        }
        return new Outcome(true, changes, files, warnings);
    }

    private static void applyToMapper(Path file, String where, String text, String masked, String oldName, String newName,
            boolean overloaded, List<Change> changes, List<String> files, List<String> warnings) {
        List<int[]> ids = new ArrayList<>();
        boolean collision = false;
        Matcher statement = STATEMENT.matcher(masked);
        while (statement.find()) {
            String id = statement.group(2).trim();
            if (id.equals(oldName)) {
                ids.add(new int[] {statement.start(2), statement.end(2)});
            } else if (id.equals(newName)) {
                collision = true;
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        if (overloaded) {
            warnings.add(where + " binds a statement '" + oldName + "' but the interface overloads that name; "
                + "MyBatis cannot tell the overloads apart, so the XML id was left unchanged.");
            return;
        }
        if (collision) {
            warnings.add(where + " already has a statement '" + newName + "'; the XML id '" + oldName
                + "' was left unchanged.");
            return;
        }
        StringBuilder updated = new StringBuilder(text);
        for (int i = ids.size() - 1; i >= 0; i--) {
            int[] range = ids.get(i);
            String current = masked.substring(range[0], range[1]);
            int lead = current.length() - current.stripLeading().length();
            updated.replace(range[0] + lead, range[0] + lead + oldName.length(), newName);
        }
        changes.add(new ExternalTextChange(file, text, updated.toString(), "update MyBatis statement id in " + file.getFileName(), ids.size()));
        files.add(where);
    }

    private static Set<Path> roots(IJdtService service) throws JavaModelException {
        Set<Path> roots = new LinkedHashSet<>();
        for (LoadedProject project : service.allProjects()) {
            roots.addAll(project.resourceRoots());
        }
        for (IJavaProject project : JavaCore.create(ResourcesPlugin.getWorkspace().getRoot()).getJavaProjects()) {
            for (IPackageFragmentRoot root : project.getPackageFragmentRoots()) {
                if (root.getKind() == IPackageFragmentRoot.K_SOURCE && root.getResource() != null
                        && root.getResource().getLocation() != null) {
                    roots.add(root.getResource().getLocation().toFile().toPath());
                }
            }
        }
        return roots;
    }

    private static List<Path> xmlFiles(IJdtService service) throws JavaModelException, IOException {
        Set<Path> found = new LinkedHashSet<>();
        for (Path root : roots(service)) {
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
