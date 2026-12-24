package org.jawata.cpp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.jawata.spi.lang.LoadedWorkspace;

/**
 * The C++ projects held by one workspace: each project is its compile database and one clangd session.
 * Sprint 35a M8 slice C1.
 */
public final class CppWorkspace implements LoadedWorkspace {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** One held project: its info, the folder of its compile database, and its clangd session. */
    private static final class Entry {
        final ProjectInfo info;
        final Path databaseFolder;
        final ClangdSession session;

        Entry(ProjectInfo info, Path databaseFolder, ClangdSession session) {
            this.info = info;
            this.databaseFolder = databaseFolder;
            this.session = session;
        }
    }

    private final Supplier<String> pathValue;
    private final LinkedHashMap<String, Entry> projects = new LinkedHashMap<>();
    private final Map<String, Long> dropped = new HashMap<>();

    CppWorkspace(Supplier<String> pathValue) {
        this.pathValue = pathValue;
    }

    /** Closes every session and forgets every project. */
    synchronized void close() {
        for (Entry e : projects.values()) {
            e.session.close();
        }
        projects.clear();
    }

    /** The clangd session of the project with this key, when it is held. */
    synchronized Optional<ClangdSession> session(String key) {
        return Optional.ofNullable(projects.get(key)).map(e -> e.session);
    }

    @Override
    public synchronized List<ProjectInfo> projects() {
        List<ProjectInfo> infos = new ArrayList<>();
        for (Entry e : projects.values()) {
            infos.add(e.info);
        }
        return infos;
    }

    @Override
    public synchronized Optional<ProjectInfo> project(String key) {
        return Optional.ofNullable(projects.get(key)).map(e -> e.info);
    }

    @Override
    public synchronized Optional<String> defaultProjectKey() {
        return projects.isEmpty() ? Optional.empty() : Optional.of(projects.keySet().iterator().next());
    }

    @Override
    public synchronized Optional<Long> wasRecentlyDropped(String key) {
        return Optional.ofNullable(dropped.get(key));
    }

    @Override
    public synchronized ProjectInfo addProjectAt(Path root) {
        Path abs = root.toAbsolutePath().normalize();
        for (Entry e : projects.values()) {
            if (e.info.root().equals(abs)) {
                return e.info;
            }
        }
        Path databaseFolder;
        if (Files.isRegularFile(abs.resolve("compile_commands.json"))) {
            databaseFolder = abs;
        } else if (Files.isRegularFile(abs.resolve("build").resolve("compile_commands.json"))) {
            databaseFolder = abs.resolve("build");
        } else {
            throw new IllegalArgumentException("No compile_commands.json was found in " + abs + " or in " + abs
                + "/build; a C++ project needs one (CMake writes it with -DCMAKE_EXPORT_COMPILE_COMMANDS=ON).");
        }
        ClangdInstall.Outcome outcome = ClangdInstall.find(pathValue.get());
        if (outcome.install() == null) {
            throw new IllegalArgumentException(outcome.refusal());
        }
        int units = units(databaseFolder.resolve("compile_commands.json"));
        ClangdSession session;
        try {
            session = ClangdSession.start(outcome.install(), abs, databaseFolder);
        } catch (ClangdSession.Failure f) {
            throw new IllegalStateException(f.getMessage(), f);
        }
        openFirstExistingUnit(session, databaseFolder);
        String base = abs.getFileName() == null ? "project" : abs.getFileName().toString();
        String key = base;
        int suffix = 2;
        while (projects.containsKey(key)) {
            key = base + "-" + suffix++;
        }
        String buildSystem = Files.isRegularFile(abs.resolve("CMakeLists.txt")) ? "cmake" : "compile_commands";
        ProjectInfo info = new ProjectInfo(key, abs, buildSystem, units, 0, 0, 0, Instant.now(), key);
        projects.put(key, new Entry(info, databaseFolder, session));
        return info;
    }

    @Override
    public synchronized boolean removeProject(String key) {
        Entry e = projects.remove(key);
        if (e == null) {
            return false;
        }
        e.session.close();
        dropped.put(key, System.currentTimeMillis());
        return true;
    }

    @Override
    public void reresolveWorkspace() {
        // A compile database is read again when a project is added, so there is nothing to resolve here.
    }

    @Override
    public synchronized String display(Path path) {
        Path p = path.toAbsolutePath().normalize();
        for (Entry e : projects.values()) {
            if (p.startsWith(e.info.root())) {
                return e.info.root().relativize(p).toString();
            }
        }
        return p.toString();
    }

    @Override
    public synchronized Path resolvePath(String path) {
        Path p = Path.of(path);
        if (p.isAbsolute()) {
            return p;
        }
        if (!projects.isEmpty()) {
            return projects.values().iterator().next().info.root().resolve(p);
        }
        return p.toAbsolutePath();
    }

    @Override
    public synchronized List<ProblemInfo> problems() {
        List<ProblemInfo> problems = new ArrayList<>();
        for (Entry e : projects.values()) {
            if (!e.session.alive()) {
                problems.add(new ProblemInfo(e.info.key(), e.info.root().toString(),
                    "clangd for this project is not running", "remove the project and add it again"));
            }
        }
        return problems;
    }

    @Override
    public synchronized LoadedWorkspace scoped(String key) {
        return projects.containsKey(key) ? this : null;
    }

    @Override
    public synchronized int unitCount(String key) {
        Entry e = projects.get(key);
        if (e == null) {
            return 0;
        }
        return units(e.databaseFolder.resolve("compile_commands.json"));
    }

    /** Opens the first unit of the database whose file exists, so clangd starts its background indexing; no unit, no file read, nothing sent. */
    private static void openFirstExistingUnit(ClangdSession session, Path databaseFolder) {
        Path database = databaseFolder.resolve("compile_commands.json");
        JsonNode node;
        try {
            node = MAPPER.readTree(Files.readString(database));
        } catch (IOException e) {
            return;
        }
        if (node == null || !node.isArray()) {
            return;
        }
        for (var entry : node) {
            var fileNode = entry.get("file");
            if (fileNode == null || !fileNode.isTextual()) {
                continue;
            }
            Path file = Path.of(fileNode.asText());
            if (!file.isAbsolute()) {
                var dirNode = entry.get("directory");
                Path directory = dirNode != null && dirNode.isTextual() ? Path.of(dirNode.asText()) : databaseFolder;
                if (!directory.isAbsolute()) {
                    directory = databaseFolder.resolve(directory);
                }
                file = directory.resolve(file);
            }
            file = file.toAbsolutePath().normalize();
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try {
                var params = MAPPER.createObjectNode();
                var document = params.putObject("textDocument");
                document.put("uri", file.toUri().toString());
                document.put("languageId", "cpp");
                document.put("version", 1);
                document.put("text", Files.readString(file));
                session.notify("textDocument/didOpen", params);
            } catch (IOException e) {
                return;
            }
            return;
        }
    }

    /** The number of entries of a compile database, which must be a JSON array. */
    private static int units(Path file) {
        try {
            JsonNode node = MAPPER.readTree(Files.readString(file));
            if (node == null || !node.isArray()) {
                throw new IllegalArgumentException(file + " cannot be read as a list of compile commands.");
            }
            return node.size();
        } catch (IOException e) {
            throw new IllegalArgumentException(file + " cannot be read as a list of compile commands.", e);
        }
    }

    /** The live sessions of the projects: every one when the key is null or blank, else the one of that key. */
    synchronized List<ClangdSession> sessions(String projectKey) {
        List<ClangdSession> live = new ArrayList<>();
        for (Entry e : projects.values()) {
            boolean wanted = projectKey == null || projectKey.isBlank() || projectKey.equals(e.info.key());
            if (wanted && e.session.alive()) {
                live.add(e.session);
            }
        }
        return live;
    }
}
