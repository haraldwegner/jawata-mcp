package org.jawata.mcp.access;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A repository's table of its build and test commands (28h-bugfixes 2e W13 and W14, D13 item 6): the file {@code jawata-commands.md} at the
 * repository's root, one row per command, with the folder the command runs in. A command that builds or runs tests in that repository is one
 * of the rows, with the text in angle brackets filled in; any other is not that repository's way of doing it, and an instruction that names
 * one is refused before a hire is started for it.
 *
 * <p>The table is the first Markdown table of the file whose header has a {@code command} column; the columns read are {@code name},
 * {@code where} and {@code command}, by their header, so a column added later does not move them.</p>
 */
public final class CommandTable {

    /** The file that holds a repository's table, at the repository's root. */
    public static final String FILE = "jawata-commands.md";

    private static final Pattern PLACEHOLDER = Pattern.compile("<[^<>]+>");

    /**
     * One row of the table.
     *
     * @param name    the row's name
     * @param where   the folder the command runs in, from the repository's root; {@code .} is the root
     * @param command the command, with what is to be filled in written in angle brackets
     */
    public record Row(String name, String where, String command) {

        /** Whether a command as it is written in an instruction is this row's command with its angle brackets filled in. */
        public boolean isWritten(String written) {
            StringBuilder shape = new StringBuilder();
            String row = oneSpaced(command);
            Matcher open = PLACEHOLDER.matcher(row);
            int from = 0;
            while (open.find()) {
                shape.append(Pattern.quote(row.substring(from, open.start()))).append("\\S(?:.*\\S)?");
                from = open.end();
            }
            shape.append(Pattern.quote(row.substring(from)));
            return Pattern.compile(shape.toString()).matcher(oneSpaced(written)).matches();
        }
    }

    private final Path root;
    private final List<Row> rows;

    private CommandTable(Path root, List<Row> rows) {
        this.root = root;
        this.rows = List.copyOf(rows);
    }

    /**
     * The table of the repository that holds this folder: the one of the nearest folder, this one or one above it, that holds the file.
     * None when no folder up to the top holds the file, or the file holds no table with a command column.
     */
    public static Optional<CommandTable> of(Path folder) {
        for (Path at = folder == null ? null : folder.toAbsolutePath().normalize(); at != null; at = at.getParent()) {
            Path file = at.resolve(FILE);
            if (Files.isRegularFile(file)) {
                try {
                    List<Row> rows = rowsOf(Files.readString(file, StandardCharsets.UTF_8));
                    return rows.isEmpty() ? Optional.empty() : Optional.of(new CommandTable(at, rows));
                } catch (IOException unreadable) {
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /** The repository's root, which is the folder that holds the file. */
    public Path root() {
        return root;
    }

    /** The rows, in the order of the file. */
    public List<Row> rows() {
        return rows;
    }

    /**
     * Why a command that an instruction has run in a folder is not this repository's way of doing it: it is no row of the table, or it is a
     * row that runs in another folder. Empty when it is a row and the folder is the row's.
     *
     * @param written the command as the instruction writes it
     * @param folder  the folder the instruction has it run in, or null when it names none
     */
    public Optional<String> refusal(String written, Path folder) {
        List<Row> same = rows.stream().filter(row -> row.isWritten(written)).toList();
        if (same.isEmpty()) {
            return Optional.of("`" + oneSpaced(written) + "` is no row of " + root.resolve(FILE) + ", which holds this repository's build and test"
                + " commands. Its rows: " + String.join("; ", rows.stream().map(row -> row.name() + ": `" + row.command() + "`"
                    + (".".equals(row.where()) ? "" : " (in " + row.where() + ")")).toList()));
        }
        if (folder == null) {
            return Optional.empty();
        }
        Path given = real(folder);
        for (Row row : same) {
            if (PLACEHOLDER.matcher(row.where()).find() || real(root.resolve(row.where())).equals(given)) {
                return Optional.empty();
            }
        }
        Row row = same.get(0);
        return Optional.of("`" + oneSpaced(written) + "` is the row " + row.name() + " of " + root.resolve(FILE) + ", which runs in "
            + root.resolve(row.where()).normalize() + "; the instruction has it run in " + folder);
    }

    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException notThere) {
            return path.toAbsolutePath().normalize();
        }
    }

    private static String oneSpaced(String text) {
        return text == null ? "" : text.strip().replaceAll("\\s+", " ");
    }

    /** The rows of the first table of the text that has a command column; empty when it has none. */
    static List<Row> rowsOf(String text) {
        List<Row> found = new ArrayList<>();
        int name = -1;
        int where = -1;
        int command = -1;
        for (String line : text.split("\\R")) {
            if (!line.strip().startsWith("|")) {
                if (command >= 0) {
                    break;
                }
                continue;
            }
            List<String> cells = cellsOf(line.strip());
            if (command < 0) {
                List<String> heads = cells.stream().map(cell -> cell.toLowerCase(java.util.Locale.ROOT)).toList();
                name = heads.indexOf("name");
                where = heads.indexOf("where");
                command = heads.indexOf("command");
                continue;
            }
            if (cells.stream().allMatch(cell -> cell.matches(":?-+:?"))) {
                continue;
            }
            if (command < cells.size() && !unticked(cells.get(command)).isEmpty()) {
                found.add(new Row(name >= 0 && name < cells.size() ? cells.get(name) : "", where >= 0 && where < cells.size()
                    ? unticked(cells.get(where)) : ".", unticked(cells.get(command))));
            }
        }
        return found;
    }

    /** The cells of one table line; a bar inside backticks is part of its cell. */
    private static List<String> cellsOf(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean ticked = false;
        for (int i = 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '`') {
                ticked = !ticked;
            }
            if (c == '|' && !ticked) {
                cells.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        if (!cell.toString().isBlank()) {
            cells.add(cell.toString().strip());
        }
        return cells;
    }

    private static String unticked(String cell) {
        String text = cell.strip();
        return text.length() >= 2 && text.startsWith("`") && text.endsWith("`") ? text.substring(1, text.length() - 1).strip() : text;
    }
}
