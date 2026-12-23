package org.jawata.mcp.tests.support;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The shared package fence (step 3.0, piece M1): the scanner that reads a compiled class file's
 * constant pool and reports the internal names that break a package rule. Used by the embed purity
 * test and the catalogue reach test, which each had a private copy of this scanner before.
 *
 * <p>A policed prefix of {@code ""} polices every name; a non-empty one keeps only the part of a
 * name from its first occurrence of the prefix, so a length byte glued in front of a name does not
 * hide it. A name under an allowed prefix is never reported.</p>
 */
public final class PackageFence {

    private final String policed;
    private final List<String> allowed;

    public PackageFence(String policed, List<String> allowed) {
        this.policed = policed;
        this.allowed = List.copyOf(allowed);
    }

    /** The distinct policed names in the class bytes that lie under no allowed prefix, first-occurrence order. */
    public List<String> foreignReferences(byte[] classBytes) {
        List<String> out = new ArrayList<>();
        for (String name : allReferences(classBytes)) {
            String judged = judged(name);
            if (judged != null && allowed.stream().noneMatch(judged::startsWith) && !out.contains(judged)) {
                out.add(judged);
            }
        }
        return out;
    }

    /** As {@link #foreignReferences}, without the class's own name and its {@code $} nested names. */
    public List<String> foreignReferencesOf(byte[] classBytes, String ownInternalName) {
        return foreignReferences(classBytes).stream()
            .filter(r -> !r.equals(ownInternalName) && !r.startsWith(ownInternalName + "$"))
            .toList();
    }

    /** Every distinct internal name in the class bytes, allowed or not. */
    public List<String> allReferences(byte[] classBytes) {
        String blob = new String(classBytes, StandardCharsets.ISO_8859_1);
        List<String> found = new ArrayList<>();
        int at = 0;
        while (at < blob.length()) {
            if (!Character.isLetter(blob.charAt(at))) {
                at++;
                continue;
            }
            int end = at;
            while (end < blob.length() && isTypeChar(blob.charAt(end))) {
                end++;
            }
            String token = descriptorStripped(blob.substring(at, end));
            // Only tokens shaped like an internal name: at least one package separator.
            if (token.indexOf('/') > 0 && !found.contains(token)) {
                found.add(token);
            }
            at = end + 1;
        }
        return found;
    }

    /** The class file bytes of a fully qualified name, read as a resource on the test classpath; null when absent. */
    public static byte[] classBytes(String fullyQualifiedName) {
        String path = "/" + fullyQualifiedName.replace('.', '/') + ".class";
        try (InputStream in = PackageFence.class.getResourceAsStream(path)) {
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
        } catch (Exception e) {
            return null;
        }
    }

    /** The part of a name the policed prefix covers, or null when the name is outside it. */
    private String judged(String name) {
        if (policed.isEmpty()) {
            return name;
        }
        int at = name.indexOf(policed);
        return at < 0 ? null : name.substring(at);
    }

    private static boolean isTypeChar(char c) {
        return Character.isLetterOrDigit(c) || c == '/' || c == '_' || c == '$';
    }

    /** Drops the descriptor sigils in front of a name: {@code ILorg/x/Y} becomes {@code org/x/Y}. */
    private static String descriptorStripped(String token) {
        int slash = token.indexOf('/');
        if (slash < 0) {
            return token;
        }
        int lastL = token.lastIndexOf('L', slash);
        return lastL >= 0 ? token.substring(lastL + 1) : token;
    }
}
