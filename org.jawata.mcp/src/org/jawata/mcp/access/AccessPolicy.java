package org.jawata.mcp.access;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Which places on the machine an agent's tool call may name (Sprint 28h, S13, D20, ACL1 to ACL7 and ACL9). The whole policy is one
 * file the person owns: a list of places that are allowed and a list that are not, and nothing about places is compiled in.
 *
 * <p><b>What a decision depends on.</b> The file, the variables the file's entries are written with ({@code ${home}},
 * {@code ${temp}}, {@code ${workspace}}), and the path asked about; nothing else (ACL1). A place on the deny list is refused even
 * when it lies inside an allowed one (ACL3). A place on neither list is refused (ACL2). A name is never read for what it looks like:
 * a file called {@code credentials.json} is allowed when the allowed places hold it and refused when the deny list names it (ACL6).</p>
 *
 * <p><b>It fails toward refusing.</b> A file that is missing, unreadable, lacks either list, uses a variable nobody defined or holds
 * an entry that is not an absolute path makes a policy that refuses every place, and the refusal says which of those it was (ACL5).
 * An entry whose variable has no value (a session with no workspace of its own) holds nothing and so allows nothing, which is the
 * narrower reading.</p>
 */
public final class AccessPolicy {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");

    /** The answer for one place: whether it may be named, and when not, in whose words it was refused. */
    public record Decision(boolean allowed, String reason) {

        static Decision allow() {
            return new Decision(true, "");
        }

        static Decision deny(String reason) {
            return new Decision(false, reason);
        }
    }

    /** A name on the environment list: letters, digits and underscores, with a {@code *} at the start or the end, or neither. */
    private static final Pattern VARIABLE_NAME = Pattern.compile("\\*?[A-Za-z0-9_]+\\*?");

    private final List<Path> allow;
    private final List<Path> deny;
    private final List<String> environment;
    private final String unusable;

    private AccessPolicy(List<Path> allow, List<Path> deny, List<String> environment, String unusable) {
        this.allow = List.copyOf(allow);
        this.deny = List.copyOf(deny);
        this.environment = List.copyOf(environment);
        this.unusable = unusable;
    }

    /** A policy that refuses every place and says {@code reason} when it does; it takes out the shipped environment list. */
    public static AccessPolicy unusable(String reason) {
        return new AccessPolicy(List.of(), List.of(), shippedEnvironment(), reason);
    }

    /**
     * The environment variables the engine's shell takes out before a command runs (28h-bugfixes 1a, M1p): the policy file's
     * {@code "environment"} list, or the shipped one when the file has none, so a file written before the list existed still gets it.
     * Every other variable stays.
     */
    public List<String> environment() {
        return environment;
    }

    /** The environment list of the policy that ships with jawata; empty only if the build lacks it, which a test guards. */
    static List<String> shippedEnvironment() {
        try (java.io.InputStream shipped = AccessPolicy.class.getResourceAsStream("/access/access-policy.default.json")) {
            if (shipped == null) {
                return List.of();
            }
            List<String> names = new ArrayList<>();
            JSON.readTree(shipped).path("environment").forEach(name -> {
                if (name.isTextual() && VARIABLE_NAME.matcher(name.asText()).matches()) {
                    names.add(name.asText());
                }
            });
            return names;
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Reads the policy file. Never throws and never returns null: whatever is wrong with the file comes back as a policy that
     * refuses everything and names what was wrong.
     *
     * @param file      the one declared policy file
     * @param variables each variable the entries may use, with the places it stands for; an empty list means it stands for none
     */
    public static AccessPolicy read(Path file, Map<String, List<Path>> variables) {
        String text;
        try {
            text = Files.readString(file);
        } catch (java.nio.file.NoSuchFileException e) {
            return unusable("there is no access policy at " + file + ", so no place may be named");
        } catch (IOException e) {
            return unusable("the access policy at " + file + " could not be read (" + e.getMessage() + "), so no place may be named");
        }
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (IOException e) {
            return unusable("the access policy at " + file + " is not valid JSON (" + firstLine(e.getMessage()) + "), so no place may be named");
        }
        if (root == null || !root.isObject()) {
            return unusable("the access policy at " + file + " is not a JSON object, so no place may be named");
        }
        List<Path> allow = new ArrayList<>();
        List<Path> deny = new ArrayList<>();
        for (String list : new String[] {"allow", "deny"}) {
            JsonNode entries = root.get(list);
            if (entries == null || !entries.isArray()) {
                return unusable("the access policy at " + file + " has no \"" + list + "\" list, so no place may be named");
            }
            for (JsonNode entry : entries) {
                if (!entry.isTextual()) {
                    return unusable("the access policy at " + file + " has an entry in \"" + list + "\" that is not text, so no place may be named");
                }
                // The shipped file names Unix folders. Windows does not count "/usr" as an absolute path, so such an allow entry names nothing
                // there and opens nothing; read as an error it made the whole policy unusable and refused every call. A deny entry stays strict.
                if ("allow".equals(list) && entry.asText().startsWith("/") && !new java.io.File(entry.asText()).isAbsolute()) {
                    continue;
                }
                String problem = expand(entry.asText(), variables, "allow".equals(list) ? allow : deny);
                if (problem != null) {
                    return unusable("the access policy at " + file + ": entry \"" + entry.asText() + "\" in \"" + list + "\" " + problem
                        + ", so no place may be named");
                }
            }
        }
        JsonNode names = root.get("environment");
        List<String> environment = new ArrayList<>();
        if (names == null) {
            environment.addAll(shippedEnvironment());
        } else if (!names.isArray()) {
            return unusable("the access policy at " + file + " has an \"environment\" entry that is not a list, so no place may be named");
        } else {
            for (JsonNode name : names) {
                if (!name.isTextual() || !VARIABLE_NAME.matcher(name.asText()).matches()) {
                    return unusable("the access policy at " + file + " has an entry in \"environment\" that is not a variable name (letters, "
                        + "digits, underscores, a * at the start or end), so no place may be named");
                }
                environment.add(name.asText());
            }
        }
        return new AccessPolicy(allow, deny, environment, null);
    }

    /** Adds the places {@code entry} stands for to {@code into}; returns what is wrong with the entry, or null. */
    private static String expand(String entry, Map<String, List<Path>> variables, List<Path> into) {
        Matcher matcher = VARIABLE.matcher(entry);
        String name = null;
        while (matcher.find()) {
            String found = matcher.group(1);
            if (!variables.containsKey(found)) {
                return "uses ${" + found + "}, which is not defined";
            }
            if (name != null && !name.equals(found)) {
                return "uses more than one variable";
            }
            name = found;
        }
        if (name == null) {
            return addIfAbsolute(entry, into);
        }
        for (Path value : variables.get(name)) {
            String problem = addIfAbsolute(entry.replace("${" + name + "}", value.toString()), into);
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    private static String addIfAbsolute(String entry, List<Path> into) {
        Path path;
        try {
            path = Path.of(entry);
        } catch (java.nio.file.InvalidPathException e) {
            return "is not a path on this machine";
        }
        if (!path.isAbsolute()) {
            return "is not an absolute path";
        }
        into.add(PlaceNames.normalise(path));
        return null;
    }

    /** Whether {@code place} may be named. */
    public Decision check(Path place) {
        if (unusable != null) {
            return Decision.deny(unusable);
        }
        Path at = PlaceNames.normalise(place);
        for (Path denied : deny) {
            if (at.startsWith(denied)) {
                return Decision.deny("'" + place + "' is on the access policy's deny list (" + denied + ")");
            }
        }
        for (Path allowed : allow) {
            if (at.startsWith(allowed)) {
                return Decision.allow();
            }
        }
        return Decision.deny("'" + place + "' is outside every place the access policy allows");
    }

    /** The places the policy allows, with its variables filled in; a refusal names them so the agent knows where it may go. */
    public List<Path> allowed() {
        return allow;
    }

    /** Whether {@code place} lies on the deny list, which no allowance from outside the file may override. */
    boolean denies(Path place) {
        Path at = PlaceNames.normalise(place);
        return deny.stream().anyMatch(at::startsWith);
    }

    /**
     * Whether a program without the hook guard is to be asked before the resident's shell runs a command: the value of the key
     * {@code shellWithoutHooks} of the policy file is read, and only the text {@code "allow"} makes this false. It answers true when the
     * file is missing, when it cannot be read or is not a JSON object, when the key is absent, and when the key holds any other value
     * (the text {@code "ask"}, any other text, a value that is not text).
     *
     * @param file the policy file the studio writes the key into
     * @return false only for a readable JSON object whose {@code shellWithoutHooks} is the text {@code "allow"}
     */
    public static boolean asksBeforeShell(Path file) {
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            JsonNode setting = root == null ? null : root.path("shellWithoutHooks");
            return setting == null || !root.isObject() || !setting.isTextual() || !"allow".equals(setting.asText());
        } catch (IOException e) {
            return true;
        }
    }

    private static String firstLine(String message) {
        if (message == null) {
            return "no detail";
        }
        int end = message.indexOf('\n');
        return end < 0 ? message : message.substring(0, end);
    }
}
