package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W30: no grey text and no model call before the person has typed his first letters. An empty input field, or one
 * holding only blanks or line breaks, asks the model zero times and carries no phrase; a first letter typed asks the model.
 */
class CompletionDoorFirstLettersTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	/** A stand-in next-token model giving every vocabulary token the same probability; a test double only. */
	private static final class UniformSource implements LogitSource {
		private static final String[] WORDS = {"\n", " actually", " is", " good", "."};
		private final float probability;
		private long calls;

		UniformSource(float probability) {
			this.probability = probability;
		}

		@Override
		public long[] encode(String text) {
			return new long[] {0L};
		}

		@Override
		public long newlineId() {
			return 0L;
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
			float[] probs = new float[WORDS.length];
			Arrays.fill(probs, probability);
			return probs;
		}

		@Override
		public long forwardCalls() {
			return calls;
		}
	}

	/** The stand-in connection the chats of these tests are opened and closed for. */
	private final Object connection = new Object();

	private static CompletionDoor doorWithNames(String... names) {
		List<String> list = List.of(names);
		return new CompletionDoor(() -> null, () -> list);
	}

	/** The whole result object the door answers for a request with no typed prefix. */
	private static JsonNode resultFor(CompletionDoor door, String before) {
		ObjectNode params = JSON.createObjectNode();
		params.put("before", before);
		params.put("typed", before);
		params.put("requestId", 1);
		params.put("stream", false);
		JsonRpcMessage message = door.answer(1, params, Channel.HOST);
		return (JsonNode) message.getResult();
	}

	/** An empty input field asks the model zero times and carries no phrase. */
	@Test
	void anEmptyInputFieldAsksTheModelNothingAndGivesNoPhrase() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		door.flagsChanged(connection, true, true);
		try {
			door.modelSlot().current();
			long baseline = source.forwardCalls();
			JsonNode answered = resultFor(door, "");
			assertEquals(baseline, source.forwardCalls(),
					"an empty field must not ask the model (baseline after the warm-up " + baseline + ")");
			assertFalse(answered.has("phrase"), "an empty field must carry no phrase: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** A field holding only one space asks the model zero times and carries no phrase. */
	@Test
	void aFieldOfOnlyASpaceAsksTheModelNothingAndGivesNoPhrase() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		door.flagsChanged(connection, true, true);
		try {
			door.modelSlot().current();
			long baseline = source.forwardCalls();
			JsonNode answered = resultFor(door, " ");
			assertEquals(baseline, source.forwardCalls(),
					"a field of only a space must not ask the model (baseline after the warm-up " + baseline + ")");
			assertFalse(answered.has("phrase"), "a field of only a space must carry no phrase: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** A field holding only a line break asks the model zero times and carries no phrase. */
	@Test
	void aFieldOfOnlyALineBreakAsksTheModelNothingAndGivesNoPhrase() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		door.flagsChanged(connection, true, true);
		try {
			door.modelSlot().current();
			long baseline = source.forwardCalls();
			JsonNode answered = resultFor(door, "\n");
			assertEquals(baseline, source.forwardCalls(),
					"a field of only a line break must not ask the model (baseline after the warm-up " + baseline + ")");
			assertFalse(answered.has("phrase"), "a field of only a line break must carry no phrase: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** A first letter typed (no space yet) asks the model. */
	@Test
	void aFirstLetterTypedAsksTheModel() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		try {
			resultFor(door, "I");
			assertTrue(source.forwardCalls() > 0, "a first letter typed must ask the model");
		} finally {
			door.chatClosed(connection);
		}
	}
}
