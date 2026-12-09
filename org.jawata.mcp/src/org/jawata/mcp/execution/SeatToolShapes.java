package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.Supplier;

import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.host.EngineSettings;

/**
 * Answers, for one hired seat, the shape of each tool that seat holds, as tools/list publishes it (lookup kind seat_tools).
 * Read-only: it reads the seat's text and the registry's definitions and calls no tool.
 */
public final class SeatToolShapes {

    private final Supplier<Optional<SeatFiles.Listing>> seats;
    private final Supplier<ToolRegistry> registry;

    private SeatToolShapes(Supplier<Optional<SeatFiles.Listing>> seats, Supplier<ToolRegistry> registry) {
        this.seats = seats;
        this.registry = registry;
    }

    /** The seats of this engine: the sealed bundle when sealed, else the seats folder setting. */
    public static SeatToolShapes forEngine(Supplier<ToolRegistry> registry, Supplier<EngineSettings> settings) {
        return new SeatToolShapes(() -> {
            EngineSettings now = settings.get();
            boolean sealed = now.get(SettingKeys.SEATS_SEALED.name()).map(Boolean::parseBoolean).orElse(false);
            if (sealed) {
                return Optional.of(SealedSource.bundleOf(SeatSettingsService.class).listing());
            }
            return now.get(ScheduledHires.SEATS_SETTING).filter(f -> !f.isBlank()).map(Path::of).map(SeatFiles::read);
        }, registry);
    }

    /** The seats of one folder, as a test or a host without settings reads them. */
    public static SeatToolShapes overFolder(Path seatsFolder, Supplier<ToolRegistry> registry) {
        return new SeatToolShapes(() -> Optional.of(SeatFiles.read(seatsFolder)), registry);
    }

    /** Answers the tools of the named seat, or the refusal that says why not. */
    public ToolResponse answer(String seat) {
        Optional<SeatFiles.Listing> listing = seats.get();
        if (listing.isEmpty()) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "no seats are available: no seats folder is set and this engine is not sealed", null);
        }
        Map<String, String> textByName = new LinkedHashMap<>();
        for (SeatFiles.SeatFile file : listing.get().seats()) {
            textByName.put(file.name(), file.text());
        }
        String text = textByName.get(seat);
        if (text == null) {
            return ToolResponse.invalidParameter("seat", "no seat named '" + seat + "'; the known seats are " + String.join(", ", new TreeSet<>(textByName.keySet())));
        }
        Map<String, Map<String, Object>> publishedByName = new LinkedHashMap<>();
        for (Map<String, Object> definition : registry.get().getToolDefinitions()) {
            publishedByName.put(String.valueOf(definition.get("name")), definition);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String name : new LinkedHashSet<>(SeatHire.read(text).tools())) {
            Map<String, Object> row = new LinkedHashMap<>();
            Map<String, Object> definition = publishedByName.get(name);
            row.put("name", name);
            if (definition == null) {
                row.put("published", false);
            } else {
                row.put("description", definition.get("description"));
                row.put("inputSchema", definition.get("inputSchema"));
            }
            rows.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("seat", seat);
        data.put("count", rows.size());
        data.put("tools", rows);
        if (rows.isEmpty()) {
            data.put("note", "the seat lists no tools");
        }
        return ToolResponse.success(data);
    }
}
