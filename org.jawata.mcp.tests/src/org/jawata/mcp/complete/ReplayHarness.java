package org.jawata.mcp.complete;

import java.nio.file.Path;
import java.util.List;

public final class ReplayHarness {

    private ReplayHarness() {
    }

    public record Result(int messages, int typed, int saved) {
        public double savedPerMessage() {
            return messages == 0 ? 0.0 : (double) saved / messages;
        }
    }

    public static List<String> readMessages(Path file) {
        List<String> lines;
        try {
            lines = java.nio.file.Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        List<String> messages = new java.util.ArrayList<>();
        for (String line : lines) {
            if (!line.isBlank()) {
                messages.add(unescape(line));
            }
        }
        return messages;
    }

    private static String unescape(String line) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()) {
                char next = line.charAt(i + 1);
                if (next == 'n') {
                    out.append('\n');
                    i++;
                    continue;
                }
                if (next == '\\') {
                    out.append('\\');
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    public static Result replay(NextWords words, List<String> messages, int limit) {
        java.util.regex.Pattern word = java.util.regex.Pattern.compile("\\p{L}+(?:'\\p{L}+)*");
        int typed = 0;
        int saved = 0;
        for (String message : messages) {
            typed += message.length();
            java.util.regex.Matcher match = word.matcher(message);
            while (match.find()) {
                String text = match.group();
                int start = match.start();
                String wanted = text.toLowerCase(java.util.Locale.ROOT);
                for (int typedLetters = 0; typedLetters < text.length(); typedLetters++) {
                    String before = message.substring(0, start + typedLetters);
                    boolean accepted = words.complete(before, null, limit).stream()
                        .anyMatch(offered -> offered.toLowerCase(java.util.Locale.ROOT).equals(wanted));
                    if (accepted) {
                        int gain = text.length() - typedLetters - 1;
                        if (gain > 0) {
                            saved += gain;
                        }
                        break;
                    }
                }
            }
        }
        return new Result(messages.size(), typed, saved);
    }
}
