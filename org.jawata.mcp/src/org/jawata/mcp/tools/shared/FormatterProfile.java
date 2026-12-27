package org.jawata.mcp.tools.shared;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import org.jawata.mcp.engine.SettingKeys;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * S10c-5 instruction 2: an Eclipse formatter profile file (the XML export that the editor's {@code java.format.settings.url} names) read
 * into the settings of its first profile, so the engine formats with the profile instead of its built-in formatting. The file the
 * setting {@code jawata.formatter.profile} names is read by {@link #configured()}.
 */
public final class FormatterProfile {

    private FormatterProfile() {
    }

    /**
     * The settings of the first profile in a formatter profile file, in the order the file gives them.
     *
     * @param file the profile file
     * @return the settings of the first profile, by setting id
     * @throws IllegalArgumentException when the path does not exist, cannot be read or parsed, or holds no profile; the message names the
     *     path
     */
    public static Map<String, String> read(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("the formatter profile " + file + " does not exist");
        }
        Document document;
        try {
            document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
        } catch (Exception e) {
            throw new IllegalArgumentException("the formatter profile " + file + " cannot be read: " + e.getMessage(), e);
        }
        NodeList profiles = document.getElementsByTagName("profile");
        if (profiles.getLength() == 0) {
            throw new IllegalArgumentException("the formatter profile " + file + " holds no profile");
        }
        Map<String, String> settings = new LinkedHashMap<>();
        NodeList children = profiles.item(0).getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE && "setting".equals(child.getNodeName())) {
                Element setting = (Element) child;
                settings.put(setting.getAttribute("id"), setting.getAttribute("value"));
            }
        }
        return settings;
    }

    /**
     * The settings of the profile file the formatter-profile setting names. A relative path is taken from the workspace folder the
     * engine holds ({@code jawata.workspace.root}).
     *
     * @return the settings, or an empty map when the setting is unset, empty or {@code none}
     * @throws IllegalArgumentException when the named file cannot be read, see {@link #read(Path)}
     */
    public static Map<String, String> configured() {
        String text = SettingKeys.FORMATTER_PROFILE.value().orElse("").trim();
        if (text.isEmpty() || text.equals("none")) {
            return Map.of();
        }
        Path file = Path.of(text);
        if (!file.isAbsolute()) {
            String root = SettingKeys.WORKSPACE_ROOT.value().orElse(new File("").getAbsolutePath());
            file = Path.of(root).resolve(file);
        }
        return read(file);
    }
}
