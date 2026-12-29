package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.IntStream;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.junit.jupiter.api.Test;

/** Test-side W9 of step 3.6: the speed measurement of the completion door. */
class DoorSpeedTest {

	/** Median of three values is the middle one. */
	@Test
	void medianOfThreeIsTheMiddleValue() {
		assertEquals(2.0, DoorSpeed.median(new double[] {3, 1, 2}), 0.0);
	}

	/** Median of four values is the mean of the two middle ones. */
	@Test
	void medianOfFourIsTheMeanOfTheTwoMiddleValues() {
		assertEquals(2.5, DoorSpeed.median(new double[] {4, 1, 2, 3}), 0.0);
	}

	/** The 95th percentile of 1..100 is 95. */
	@Test
	void slowestFivePercentOfOneToHundredIsNinetyFive() {
		assertEquals(95.0, DoorSpeed.slowestFivePercent(IntStream.rangeClosed(1, 100).asDoubleStream().toArray()), 0.0);
	}

	/** The 95th percentile of 1..20 is 19. */
	@Test
	void slowestFivePercentOfOneToTwentyIsNineteen() {
		assertEquals(19.0, DoorSpeed.slowestFivePercent(IntStream.rangeClosed(1, 20).asDoubleStream().toArray()), 0.0);
	}

	/** Four requests give four keystroke times and one per-word time for each phrase, all positive. */
	@Test
	void measureGivesOneTimePerRequestAndOnePerPhrase() {
		CompletionModel model = new CompletionModel(new ModelWords(new CountingSource()));
		CompletionDoor door = new CompletionDoor(() -> null, () -> List.of("the", "and"));
		door.modelSlot().install(() -> model);
		door.chatOpened(new Object());
		List<String[]> requests = List.of(
				new String[] {"the cat ", ""},
				new String[] {"the cat ", "a"},
				new String[] {"", "t"},
				new String[] {"this is ", "th"});
		double[][] measured = DoorSpeed.measure(door, requests);
		assertEquals(4, measured[0].length);
		assertTrue(measured[1].length >= 1 && measured[1].length <= 4);
		for (double ms : measured[0]) {
			assertTrue(ms > 0);
		}
		for (double ms : measured[1]) {
			assertTrue(ms > 0);
		}
		assertEquals(4, measured[2].length);
		for (int i = 0; i < 4; i++) {
			assertTrue(measured[2][i] >= measured[0][i]);
		}
	}

	/** A stand-in check file, in a fresh folder, with one entry per message. */
	private static java.nio.file.Path checkFile(String... texts) throws java.io.IOException {
		java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("doorspeed");
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < texts.length; i++) {
			b.append("{\"session\":\"s").append(i).append("\",\"turnNo\":\"1\",\"text\":\"").append(texts[i])
					.append("\"}\n");
		}
		java.nio.file.Path file = dir.resolve("check.jsonl");
		java.nio.file.Files.writeString(file, b.toString());
		return file;
	}

	/** One entry "ab cd" gives four keystroke requests, each with the word start before it and the typed letters as prefix. */
	@org.junit.jupiter.api.Test
	void theEntryAbCdGivesFourKeystrokeRequests() throws Exception {
		List<String[]> requests = org.jawata.mcp.complete.DoorSpeedRequests.keystrokes(checkFile("ab cd"), 1);
		assertEquals(4, requests.size());
		org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] {"", ""}, requests.get(0));
		org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] {"", "a"}, requests.get(1));
		org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] {"ab ", ""}, requests.get(2));
		org.junit.jupiter.api.Assertions.assertArrayEquals(new String[] {"ab ", "c"}, requests.get(3));
	}

	/** The run over two stand-in entries prints the seven DOOR lines in order, with a and c shown over a non-empty set. */
	@org.junit.jupiter.api.Test
	void runPrintsTheSevenDoorLinesInOrder() throws Exception {
		java.nio.file.Path check = checkFile("ab cd", "ef gh");
		java.nio.file.Path names = java.nio.file.Files.writeString(check.resolveSibling("names.txt"), "Alpha\nBeta\n");
		java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
		DoorSpeed.run(new String[] {check.toString(), names.toString(), "unused", "2", "test cores"},
				() -> new CompletionModel(new ModelWords(new CountingSource())),
				new java.io.PrintStream(bytes, true, java.nio.charset.StandardCharsets.UTF_8));
		List<String> lines = bytes.toString(java.nio.charset.StandardCharsets.UTF_8).lines().toList();
		assertEquals(7, lines.size());
		assertTrue(lines.get(0).startsWith("DOOR keystrokes "));
		assertTrue(lines.get(1).startsWith("DOOR a median "));
		assertTrue(lines.get(2).startsWith("DOOR b median "));
		assertTrue(lines.get(3).startsWith("DOOR c median "));
		assertTrue(lines.get(4).startsWith("DOOR cores test cores"));
		assertTrue(lines.get(5).startsWith("DOOR a over5ms "));
		assertTrue(lines.get(6).startsWith("DOOR c over200ms "));
		assertTrue(!lines.get(1).endsWith(" n 0"));
		assertTrue(!lines.get(3).endsWith(" n 0"));
	}

	/** Thirty entries of "ab cd" give 120 keystroke requests, and the run prints a progress line at 50 and at 100 before the seven DOOR lines. */
	@org.junit.jupiter.api.Test
	void runPrintsAProgressLineEveryFiftyKeystrokes() throws Exception {
		String[] texts = new String[30];
		java.util.Arrays.fill(texts, "ab cd");
		java.nio.file.Path check = checkFile(texts);
		java.nio.file.Path names = java.nio.file.Files.writeString(check.resolveSibling("names.txt"), "Alpha\nBeta\n");
		java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
		DoorSpeed.run(new String[] {check.toString(), names.toString(), "unused", "30", "test cores"},
				() -> new CompletionModel(new ModelWords(new CountingSource())),
				new java.io.PrintStream(bytes, true, java.nio.charset.StandardCharsets.UTF_8));
		List<String> lines = bytes.toString(java.nio.charset.StandardCharsets.UTF_8).lines().toList();
		assertEquals(9, lines.size());
		assertTrue(lines.get(0).startsWith("DOOR progress 50 of 120 keystrokes "));
		assertTrue(lines.get(1).startsWith("DOOR progress 100 of 120 keystrokes "));
		assertTrue(lines.get(2).startsWith("DOOR keystrokes 120"));
	}

	/** A stand-in language model over four words that gives the same probabilities at every position. */
	private static final class CountingSource implements LogitSource {
		private static final String[] WORDS = {"the", "actually", "this", "and"};
		private long calls;

		@Override
		public long[] encode(String text) {
			return new long[] {0L};
		}

		@Override
		public long newlineId() {
			return 1L;
		}

		@Override
		public int vocabularySize() {
			return WORDS.length;
		}

		@Override
		public String word(int id) {
			return WORDS[id];
		}

		@Override
		public float[] feed(long[] ids, int start) {
			calls++;
			return new float[] {0.4f, 0.3f, 0.2f, 0.1f};
		}

		@Override
		public long forwardCalls() {
			return calls;
		}
	}
}
