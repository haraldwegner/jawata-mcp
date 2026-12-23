package org.jawata.mcp.fence;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

/** The shared package fence: reads compiled class files and names what they reference. */
public final class PackageFence {

    private PackageFence() {
    }

    /** The bytes of the class's class file, or null when the class does not load. */
    public static byte[] classBytes(String fqn) {
        Class<?> loaded;
        try {
            loaded = Class.forName(fqn, false, PackageFence.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            return null;
        }
        String path = "/" + fqn.replace('.', '/') + ".class";
        try (InputStream in = loaded.getResourceAsStream(path)) {
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    /** The class's bytes and those of every nested class it names, by name. */
    public static Map<String, byte[]> classAndNestedClasses(String fqn) {
        Map<String, byte[]> found = new LinkedHashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        todo.add(fqn);
        while (!todo.isEmpty()) {
            String name = todo.poll();
            if (!seen.add(name)) {
                continue;
            }
            byte[] bytes = classBytes(name);
            if (bytes == null) {
                continue;
            }
            found.put(name, bytes);
            String blob = new String(bytes, StandardCharsets.ISO_8859_1);
            String needle = fqn.replace('.', '/') + "$";
            int at = blob.indexOf(needle);
            while (at >= 0) {
                int end = at;
                while (end < blob.length() && isTypeChar(blob.charAt(end))) {
                    end++;
                }
                todo.add(blob.substring(at, end).replace('/', '.'));
                at = blob.indexOf(needle, at + 1);
            }
        }
        return found;
    }

    /** Every distinct name in the constant pool that starts with one of the prefixes. */
    public static List<String> foreignReferences(byte[] bytes, String... prefixes) {
        String blob = new String(bytes, StandardCharsets.ISO_8859_1);
        Set<String> found = new LinkedHashSet<>();
        for (String needle : prefixes) {
            int at = blob.indexOf(needle);
            while (at >= 0) {
                int end = at;
                while (end < blob.length() && isTypeChar(blob.charAt(end))) {
                    end++;
                }
                found.add(blob.substring(at, end));
                at = blob.indexOf(needle, at + 1);
            }
        }
        return new ArrayList<>(found);
    }

    /** The fully qualified names of the class files of the bundle that loaded the member, its own contents only. */
    public static List<String> classesOfBundle(Class<?> member) {
        Bundle bundle = FrameworkUtil.getBundle(member);
        if (bundle == null) {
            throw new IllegalStateException(
                "the package fence runs only inside the framework: " + member.getName() + " has no bundle");
        }
        List<String> names = new ArrayList<>();
        collect(bundle, "/", names);
        return names;
    }

    private static void collect(Bundle bundle, String folder, List<String> names) {
        Enumeration<String> entries = bundle.getEntryPaths(folder);
        if (entries == null) {
            return;
        }
        while (entries.hasMoreElements()) {
            String entry = entries.nextElement();
            if (entry.endsWith("/")) {
                collect(bundle, entry, names);
            } else if (entry.endsWith(".class")) {
                String path = entry.startsWith("/") ? entry.substring(1) : entry;
                String fqn = path.substring(0, path.length() - ".class".length()).replace('/', '.');
                names.add(fqn);
            }
        }
    }

    private static boolean isTypeChar(char c) {
        return Character.isLetterOrDigit(c) || c == '/' || c == '_' || c == '$';
    }
}
