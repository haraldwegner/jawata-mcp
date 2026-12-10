package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The table of the named lists a seat's tools may name as a category.
 */
public final class SeatCategories {

    /** The one shared table of the standard categories. */
    private static final SeatCategories STANDARD = new SeatCategories(standardTable());

    /** The named lists, keyed by category name without the at sign. */
    private final Map<String, List<String>> table;

    private SeatCategories(Map<String, List<String>> table) {
        this.table = table;
    }

    private static Map<String, List<String>> standardTable() {
        Map<String, List<String>> standard = new LinkedHashMap<>();
        standard.put("editors", ProgramOwnTools.EDITORS.stream().sorted().toList());
        standard.put("readers", ProgramOwnTools.READERS);
        return standard;
    }

    /** Returns the one shared table of the standard categories. */
    public static SeatCategories standard() {
        return STANDARD;
    }

    /** Builds a table from the given categories and their names. */
    public static SeatCategories of(Map<String, List<String>> table) {
        Map<String, List<String>> copy = new HashMap<>();
        for (Map.Entry<String, List<String>> entry : table.entrySet()) {
            String category = entry.getKey();
            if (category == null || category.isBlank()) {
                throw new IllegalArgumentException("blank category name");
            }
            List<String> names = new ArrayList<>();
            for (String name : entry.getValue()) {
                if (name == null || name.isBlank()) {
                    throw new IllegalArgumentException("blank name in category " + category);
                }
                names.add(name);
            }
            copy.put(category, List.copyOf(names));
        }
        return new SeatCategories(Map.copyOf(copy));
    }

    /** Expands the entries, replacing each category entry by the names it holds. */
    public List<String> expand(List<String> entries) {
        if (entries == null) {
            return List.of();
        }
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (String entry : entries) {
            if (entry.startsWith("@")) {
                List<String> names = table.get(entry.substring(1));
                if (names == null) {
                    throw new IllegalArgumentException("unknown category " + entry);
                }
                result.addAll(names);
            } else {
                result.add(entry);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(result));
    }

    /** Says whether the table holds the category. */
    public boolean knows(String category) {
        return category != null && table.containsKey(category);
    }

    /** Returns the category names, without the at sign. */
    public Set<String> names() {
        return Set.copyOf(table.keySet());
    }
}
