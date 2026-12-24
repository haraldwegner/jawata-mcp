package org.jawata.mcp.tools.smell;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * C2fix-1 — the member names an OSGi component descriptor wires. A component's
 * {@code activate}, {@code deactivate} and {@code modified} attributes, and a reference's
 * {@code bind}, {@code unbind} and {@code updated} attributes, name a method of the
 * implementation class the component declares. The framework calls such a method, so the
 * detector counts it as called by production — for that class only.
 */
final class ComponentDescriptors {

    private ComponentDescriptors() {
    }

    /** The member key of a detector symbol: "FQN#name" for a method (its parameter list dropped), the symbol itself for a field. */
    static String memberKey(String symbol) {
        int paren = symbol.indexOf('(');
        return paren < 0 ? symbol : symbol.substring(0, paren);
    }

    /**
     * The "FQN#method" keys the project's OSGi component descriptors name. A descriptor
     * file that cannot be read is added to {@code unreadable} and names nothing.
     */
    static Set<String> namedBy(Path projectRoot, List<String> unreadable) {
        Set<String> named = new HashSet<>();
        if (projectRoot == null) {
            return named;
        }
        List<Path> descriptors = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(projectRoot)) {
            walk.filter(p -> p.toString().endsWith(".xml") && p.getParent() != null
                    && "OSGI-INF".equals(String.valueOf(p.getParent().getFileName())))
                .forEach(descriptors::add);
        } catch (IOException e) {
            unreadable.add(projectRoot + " (" + e.getMessage() + ")");
            return named;
        }
        for (Path descriptor : descriptors) {
            try {
                Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(descriptor.toFile());
                NodeList all = doc.getElementsByTagName("*");
                for (int i = 0; i < all.getLength(); i++) {
                    Element component = (Element) all.item(i);
                    if (!localName(component).equals("component")) {
                        continue;
                    }
                    String implementation = null;
                    List<Element> references = new ArrayList<>();
                    for (Element child : children(component)) {
                        String name = localName(child);
                        if (name.equals("implementation")) {
                            implementation = child.getAttribute("class");
                        } else if (name.equals("reference")) {
                            references.add(child);
                        }
                    }
                    if (implementation == null || implementation.isEmpty()) {
                        continue;
                    }
                    addNamed(named, implementation, component, "activate", "deactivate", "modified");
                    for (Element reference : references) {
                        addNamed(named, implementation, reference, "bind", "unbind", "updated");
                    }
                }
            } catch (Exception e) {
                unreadable.add(String.valueOf(descriptor));
            }
        }
        return named;
    }

    private static void addNamed(Set<String> named, String implementation, Element element, String... attributes) {
        for (String attribute : attributes) {
            String method = element.getAttribute(attribute);
            if (method != null && !method.isEmpty()) {
                named.add(implementation + "#" + method);
            }
        }
    }

    private static String localName(Node node) {
        String name = node.getNodeName();
        int colon = name.indexOf(':');
        return colon < 0 ? name : name.substring(colon + 1);
    }

    private static List<Element> children(Element element) {
        List<Element> out = new ArrayList<>();
        NodeList nodes = element.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i).getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) nodes.item(i));
            }
        }
        return out;
    }
}
