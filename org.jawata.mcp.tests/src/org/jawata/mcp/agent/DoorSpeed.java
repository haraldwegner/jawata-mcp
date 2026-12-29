package org.jawata.mcp.agent;

/**
 * Measures the speed a person feels at the completion door: the time from a keystroke's request to its
 * answer, and the time per further word of the model's grey phrase. Test-side only; it runs no timed run.
 */
public final class DoorSpeed {

	private DoorSpeed() {
	}

    /** Returns the median of the values: the middle value, or the mean of the two middle values. */
    public static double median(double[] values) {
        double[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        int n = sorted.length;
        if (n % 2 == 1) {
            return sorted[n / 2];
        }
        return (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
    }

    /** Returns the 95th percentile: the smallest value that at least 95 percent of the values do not exceed. */
    public static double slowestFivePercent(double[] values) {
        double[] sorted = values.clone();
        java.util.Arrays.sort(sorted);
        int n = sorted.length;
        int rank = (n * 95 + 99) / 100;
        return sorted[rank - 1];
    }

    /**
     * Sends each request to the door as a keystroke and times it. Returns three arrays: the answer time per keystroke,
     * the time per further word of the phrase, and the time to the full phrase (answer plus phrase lookup).
     */
    static double[][] measure(CompletionDoor door, java.util.List<String[]> requests) {
        return measure(door, requests, line -> {
        });
    }

    /**
     * As {@link #measure(CompletionDoor, java.util.List)}, and gives progress one line after every 50th keystroke
     * answered: the count done, the count in all, and the milliseconds since the measurement began.
     */
    static double[][] measure(CompletionDoor door, java.util.List<String[]> requests,
            java.util.function.Consumer<String> progress) {
        long measureStart = System.nanoTime();
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        java.util.List<Double> keystrokes = new java.util.ArrayList<>();
        java.util.List<Double> perWord = new java.util.ArrayList<>();
        java.util.List<Double> full = new java.util.ArrayList<>();
        for (String[] request : requests) {
            String before = request[0];
            String prefix = request[1];
            com.fasterxml.jackson.databind.node.ObjectNode params = json.createObjectNode();
            params.put("before", before);
            params.put("prefix", prefix);
            // 28i 3.6 W31: the wire's request for the whole phrase in the reply, so the figure keeps meaning the time to the whole phrase
            params.put("typed", before + prefix);
            params.put("requestId", 1);
            params.put("stream", false);
            long start = System.nanoTime();
            door.answer(1, params, Channel.HOST);
            double answerMs = (System.nanoTime() - start) / 1e6;
            keystrokes.add(answerMs);
            if (keystrokes.size() % 50 == 0) {
                progress.accept(String.format(java.util.Locale.ROOT, "DOOR progress %d of %d keystrokes %.0f ms",
                        keystrokes.size(), requests.size(), (System.nanoTime() - measureStart) / 1e6));
            }
            double fullMs = answerMs;
            AutoCloseable loaded = door.modelSlot().current();
            if (loaded instanceof org.jawata.mcp.complete.CompletionModel model) {
                long phraseStart = System.nanoTime();
                org.jawata.mcp.complete.ModelWords.Phrase phrase = model.words().phraseFrom(before, prefix);
                double ms = (System.nanoTime() - phraseStart) / 1e6;
                if (phrase != null && !phrase.words().isEmpty()) {
                    perWord.add(ms / phrase.words().size());
                    fullMs += ms;
                }
            }
            full.add(fullMs);
        }
        return new double[][] {toArray(keystrokes), toArray(perWord), toArray(full)};
    }

    /** The real main: runs the measurement with the real model loader. Stub. */
    public static void main(String[] args) {
        run(args, () -> org.jawata.mcp.complete.CompletionModel.open(java.nio.file.Path.of(args[2])), System.out);
    }

    /** Runs the measurement and prints the seven DOOR lines to out. Stub. */
    static void run(String[] args, java.util.function.Supplier<AutoCloseable> loaderOverride, java.io.PrintStream out) {
        java.nio.file.Path check = java.nio.file.Path.of(args[0]);
        java.nio.file.Path names = java.nio.file.Path.of(args[1]);
        int count = Integer.parseInt(args[3]);
        java.util.List<String> nameList = new java.util.ArrayList<>();
        try {
            for (String line : java.nio.file.Files.readAllLines(names)) {
                if (!line.isBlank()) {
                    nameList.add(line.strip());
                }
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        CompletionDoor door = new CompletionDoor(() -> null, () -> nameList);
        door.modelSlot().install(loaderOverride);
        door.chatOpened(new Object());
        java.util.List<String[]> requests = org.jawata.mcp.complete.DoorSpeedRequests.keystrokes(check, count);
        double[][] measured = measure(door, requests, out::println);
        double[] keystrokeMs = measured[0];
        double[] perWordMs = measured[1];
        double[] fullMs = measured[2];
        out.println("DOOR keystrokes " + requests.size());
        out.println("DOOR a " + stats(keystrokeMs));
        out.println("DOOR b " + stats(perWordMs));
        out.println("DOOR c " + stats(fullMs));
        out.println("DOOR cores " + args[4]);
        out.println("DOOR a over5ms " + countAbove(keystrokeMs, 5.0) + " of " + keystrokeMs.length);
        out.println("DOOR c over200ms " + countAbove(fullMs, 200.0) + " of " + fullMs.length);
    }

    /** The median, slowest 5 percent and maximum of the values, and their count; zeros when there are none. */
    private static String stats(double[] values) {
        if (values.length == 0) {
            return "median 0.000 slowest5 0.000 max 0.000 n 0";
        }
        double max = 0;
        for (double v : values) {
            max = Math.max(max, v);
        }
        return String.format(java.util.Locale.ROOT, "median %.3f slowest5 %.3f max %.3f n %d", median(values),
                slowestFivePercent(values), max, values.length);
    }

    /** How many of the values are above the limit. */
    private static int countAbove(double[] values, double limit) {
        int count = 0;
        for (double v : values) {
            if (v > limit) {
                count++;
            }
        }
        return count;
    }

    /** Copies a list of boxed values into an array of primitives. */
    private static double[] toArray(java.util.List<Double> values) {
        double[] out = new double[values.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = values.get(i);
        }
        return out;
    }
}
