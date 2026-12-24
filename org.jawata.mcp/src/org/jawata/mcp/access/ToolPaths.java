package org.jawata.mcp.access;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The places one tool call names (Sprint 28h, S13, D20, ACL7): the rule is about a PATH, not about a substring of whatever the call
 * carries. Prose that mentions a forbidden file (a commit message, a summary, a quoted sentence, the body of a here-document) names
 * nothing; a call that opens the file names it.
 *
 * <p>These carry a place. The arguments that are paths by their name ({@link #PATH_KEYS}, the lists in {@link #PATH_LIST_KEYS}, the seat
 * files in {@link #SEAT_FILE_KEYS}, a {@code classpath}, each of whose entries is one); the same names inside a {@code scope} object; and a
 * shell {@code command}, whose WORDS are read as a shell reads them, so a path counts when a whole word is one. A quoted sentence with
 * spaces in it is one word and not a path. Over-matching on a whole word is the safe direction: a word that is not really a path resolves
 * somewhere the policy does not allow and is refused with its name in the answer.</p>
 *
 * <p>Every argument a shipped tool publishes that is named like a place must be among these (28h z70: {@code folder} was not, and a search
 * read what a read refused); a test walks the published schemas and fails on one that is not.</p>
 */
final class ToolPaths {

    private static final Set<String> PATH_KEYS = Set.of("file_path", "filePath", "path", "notebook_path", "projectPath", "cwd",
        "workingDirectory", "directory", "dir", "file", "root", "folder", "boardFile", "logFile", "alarmFile", "hsErrFile", "corePath",
        "execFile", "classFile", "launcherPath", "iniPath", "workspaceArea", "configArea", "targetSourceRoot");
    private static final Set<String> PATH_LIST_KEYS = Set.of("paths", "files", "filePaths", "extraClasspath");
    /** A seat's file, or the folder of seat files a review sweep reads ({@code seats}): places the host's own seats folder may allow. */
    private static final Set<String> SEAT_FILE_KEYS = Set.of("seatFile", "observerSeatFile", "seats");

    /**
     * What a call names.
     *
     * @param places     each place, as an absolute path
     * @param unresolved each relative path that no base could place; the caller must refuse these, a place nobody can locate is not
     *                   one the policy can allow
     * @param seatFiles  the places among them that the call names as a seat's file
     * @param built      each shell word that builds a place from a variable; the caller must refuse these, the check cannot follow them
     */
    record Named(List<Path> places, List<String> unresolved, Set<Path> seatFiles, List<String> built) {
    }

    private ToolPaths() {
    }

    /**
     * @param arguments the call's arguments
     * @param bases     where a relative path may be meant: each folder of the workspace the caller works in; every reading is returned
     * @param home      the person's home, for the {@code ~} and {@code $HOME} spellings, or null
     */
    static Named of(JsonNode arguments, List<Path> bases, Path home) {
        Named named = new Named(new ArrayList<>(), new ArrayList<>(), new LinkedHashSet<>(), new ArrayList<>());
        if (arguments != null && arguments.isObject()) {
            read(arguments, bases, home, named);
        }
        return named;
    }

    private static void read(JsonNode arguments, List<Path> bases, Path home, Named named) {
        List<Path> places = named.places();
        List<String> unresolved = named.unresolved();
        arguments.properties().forEach(field -> {
            String key = field.getKey();
            JsonNode value = field.getValue();
            if (PATH_KEYS.contains(key) && value.isTextual()) {
                place(value.asText(), bases, home, places, unresolved);
            } else if (SEAT_FILE_KEYS.contains(key) && value.isTextual()) {
                int before = places.size();
                place(value.asText(), bases, home, places, unresolved);
                named.seatFiles().addAll(places.subList(before, places.size()));
            } else if ("classpath".equals(key) && value.isTextual()) {
                for (String entry : value.asText().split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
                    if (!entry.isBlank()) {
                        place(entry, bases, home, places, unresolved);
                    }
                }
            } else if (PATH_LIST_KEYS.contains(key) && value.isArray()) {
                value.forEach(item -> {
                    if (item.isTextual()) {
                        place(item.asText(), bases, home, places, unresolved);
                    }
                });
            } else if ("scope".equals(key) && value.isObject()) {
                read(value, bases, home, named);
            } else if ("command".equals(key) && value.isTextual()) {
                command(value.asText(), shellBases(arguments, bases, home), bases, home, named);
            }
        });
    }

    /** A variable at the start of a word followed by a slash: a place the check cannot follow, since the variable's value is not known. */
    private static final java.util.regex.Pattern VARIABLE_PLACE = java.util.regex.Pattern.compile("^\\$(\\{[A-Za-z_]\\w*}|[A-Za-z_]\\w*)/");
    /** The commands whose argument is a folder to go to, so a bare variable after them is a place. */
    private static final Set<String> GO_TO = Set.of("cd", "pushd");
    private static final java.util.regex.Pattern ASSIGNMENT = java.util.regex.Pattern.compile("^[A-Za-z_]\\w*=");

    /**
     * The places a shell command names (28h-bugfixes 1a, M1p, the path check): an absolute or home word as before; a relative word that
     * climbs with {@code ..}, resolved against the folder the command runs in; and a word that builds a place from a variable
     * ({@code $D/x}, or a variable after {@code cd}), which cannot be followed and is recorded in {@link Named#built()} to be refused.
     * {@code $PWD} stands for the folder the command runs in. A relative word that does not climb stays inside that folder and is not
     * read. A variable that names no place ({@code echo $FOO}) is not read either: a value used as a place is caught only where it is
     * written as one.
     */
    private static void command(String text, List<Path> shellBases, List<Path> bases, Path home, Named named) {
        Path shellFolder = shellBases.size() == 1 ? shellBases.get(0) : null;
        for (List<String> words : Shell.commands(text)) {
            for (int i = 0; i < words.size(); i++) {
                String word = words.get(i);
                String candidate = argumentOf(word);
                if (candidate == null) {
                    continue;
                }
                if (shellFolder != null) {
                    candidate = withPwd(candidate, shellFolder);
                }
                String path = pathInside(candidate);
                if (path != null) {
                    place(path, bases, home, named.places(), named.unresolved());
                } else if (VARIABLE_PLACE.matcher(candidate).find() || (i > 0 && GO_TO.contains(words.get(i - 1)) && candidate.startsWith("$"))) {
                    named.built().add(word);
                } else if (climbs(candidate)) {
                    if (shellBases.isEmpty()) {
                        named.unresolved().add(word);
                    }
                    for (Path folder : shellBases) {
                        named.places().add(PlaceNames.normalise(folder.resolve(candidate)));
                    }
                }
            }
        }
    }

    /** Where the command runs: its {@code folder} argument when it names one, otherwise every folder of the workspace. */
    private static List<Path> shellBases(JsonNode arguments, List<Path> bases, Path home) {
        JsonNode folder = arguments.get("folder");
        if (folder == null || !folder.isTextual() || folder.asText().isBlank()) {
            return bases;
        }
        List<Path> places = new ArrayList<>();
        place(folder.asText(), bases, home, places, new ArrayList<>());
        return places;
    }

    /** The part of a shell word that may be a place: the word, the value of {@code --flag=} or of an assignment {@code NAME=}. */
    private static String argumentOf(String word) {
        String candidate = word;
        if (candidate.startsWith("-")) {
            int equals = candidate.indexOf('=');
            if (equals < 0) {
                return null;
            }
            candidate = candidate.substring(equals + 1);
        } else if (ASSIGNMENT.matcher(candidate).find()) {
            candidate = candidate.substring(candidate.indexOf('=') + 1);
        }
        if (candidate.isEmpty() || candidate.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        return candidate;
    }

    private static String withPwd(String candidate, Path folder) {
        for (String pwd : new String[] {"${PWD}", "$PWD"}) {
            if (candidate.equals(pwd)) {
                return folder.toString();
            }
            if (candidate.startsWith(pwd + "/")) {
                return folder + candidate.substring(pwd.length());
            }
        }
        return candidate;
    }

    /** Whether a relative word climbs out of the folder it is read in: one of its segments is {@code ..}. */
    private static boolean climbs(String candidate) {
        if (candidate.startsWith("/") || candidate.startsWith("~") || candidate.startsWith("$")) {
            return false;
        }
        for (String segment : candidate.split("[/\\\\]")) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    /** The path a candidate word is, or null when it is not one: absolute or home-relative, with no space in it. */
    private static String pathInside(String word) {
        String candidate = word;
        if (candidate.isEmpty() || candidate.chars().anyMatch(Character::isWhitespace)) {
            return null;
        }
        boolean windows = candidate.length() > 2 && Character.isLetter(candidate.charAt(0)) && candidate.charAt(1) == ':'
            && (candidate.charAt(2) == '\\' || candidate.charAt(2) == '/');
        boolean absolute = candidate.startsWith("/") || candidate.equals("~") || candidate.startsWith("~/")
            || candidate.equals("$HOME") || candidate.startsWith("$HOME/") || candidate.equals("${HOME}") || candidate.startsWith("${HOME}/");
        return absolute || windows ? candidate : null;
    }

    private static void place(String text, List<Path> bases, Path home, List<Path> places, List<String> unresolved) {
        String expanded = text;
        if (home != null) {
            String h = home.toString();
            if (expanded.equals("~") || expanded.equals("$HOME") || expanded.equals("${HOME}")) {
                expanded = h;
            } else {
                expanded = expanded.replace("${HOME}/", h + "/").replace("$HOME/", h + "/");
                if (expanded.startsWith("~/")) {
                    expanded = h + expanded.substring(1);
                }
            }
        }
        Path path;
        try {
            path = Path.of(expanded);
        } catch (InvalidPathException e) {
            unresolved.add(text);
            return;
        }
        if (path.isAbsolute()) {
            places.add(path);
        } else if (bases.isEmpty()) {
            unresolved.add(text);
        } else {
            for (Path base : bases) {
                places.add(base.resolve(path));
            }
        }
    }

    /**
     * The absolute places a call names, read by {@link #of} with no bases, so the keys are the ones it keeps. A relative path names no
     * place here: with no base it is unresolved, not a place, and it is left out.
     */
    public static java.util.List<java.nio.file.Path> absolutePlacesOf(com.fasterxml.jackson.databind.JsonNode arguments) {
        List<Path> absolute = new ArrayList<>();
        for (Path place : of(arguments, List.of(), null).places()) {
            if (place.isAbsolute()) {
                absolute.add(place);
            }
        }
        return absolute;
    }
}
