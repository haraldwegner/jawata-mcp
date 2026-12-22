package org.jawata.mcp.complete;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Measures the names-and-counts completion on the check period. The counts come from the tune
 * messages only; the names come from a file of names; the engine's wiring is kept as in
 * CompletionDoor: sources [HisWordCounts, ProjectNames], the same ProjectNames as the guard.
 */
public final class NamesAndCountsMeasurement {

    private NamesAndCountsMeasurement() {
    }

    public record Measurement(int names, ReplayHarness.Result onCheck, ReplayHarness.Result onTune) {
    }

    public static Measurement measure(Path tune, Path check, Path names, Dictionary dictionary, int limit) {
        List<String> tuneMessages = ReplayHarness.readMessages(tune);
        List<String> checkMessages = ReplayHarness.readMessages(check);
        List<String> nameList = readNames(names);

        NameFeed feed = new NameFeed() {
            @Override
            public Iterable<String> names() {
                return List.copyOf(nameList);
            }

            @Override
            public long generation() {
                return 1;
            }
        };
        HisMessages his = new HisMessages() {
            @Override
            public Iterable<String> messages() {
                return List.copyOf(tuneMessages);
            }

            @Override
            public long generation() {
                return 1;
            }
        };
        ProjectNames known = new ProjectNames(feed);
        NextWords words = new NextWords(List.<WordSource>of(new HisWordCounts(his), known), known, dictionary);

        ReplayHarness.Result onCheck = ReplayHarness.replay(words, checkMessages, limit);
        ReplayHarness.Result onTune = ReplayHarness.replay(words, tuneMessages, limit);
        return new Measurement(nameList.size(), onCheck, onTune);
    }

    public static double percentSaved(ReplayHarness.Result r) {
        return r.typed() == 0 ? 0.0 : 100.0 * r.saved() / r.typed();
    }

    public static void main(String[] args) {
        if (args.length < 3) {
            throw new IllegalArgumentException(
                "usage: NamesAndCountsMeasurement <tune.jsonl> <check.jsonl> <names.txt>; got " + args.length + " argument(s)");
        }
        Measurement m = measure(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), Dictionary.bundled(), 3);
        System.out.println("NAMES " + m.names());
        System.out.println(line("CHECK", m.onCheck()));
        System.out.println(line("TUNE-IN-SAMPLE", m.onTune()));
        System.out.println("LIMIT 3");
    }

    private static String line(String label, ReplayHarness.Result r) {
        return String.format(Locale.ROOT, "%s messages=%d typed=%d saved=%d percent=%.2f",
            label, r.messages(), r.typed(), r.saved(), percentSaved(r));
    }

    private static List<String> readNames(Path file) {
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("the names file cannot be read: " + file, e);
        }
        List<String> names = new ArrayList<>();
        for (String line : lines) {
            if (!line.isBlank()) {
                names.add(line.strip());
            }
        }
        return names;
    }
}
