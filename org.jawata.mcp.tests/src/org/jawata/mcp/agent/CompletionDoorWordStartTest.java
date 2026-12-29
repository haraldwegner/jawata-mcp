package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.complete.ModelWords.Phrase;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W27: the candidate list is asked of the model only at a word start with no list entry shown; the grey text
 * starts after his first typed letters, whatever the list shows.
 */
class CompletionDoorWordStartTest {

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

	/** The whole result object the door answers for a request. */
	private static JsonNode result(CompletionDoor door, String before, String prefix) {
		String typed = before + (prefix == null ? "" : prefix);
		ObjectNode params = JSON.createObjectNode();
		params.put("before", typed);
		params.put("typed", typed);
		params.put("requestId", 1);
		params.put("stream", false);
		JsonRpcMessage message = door.answer(1, params, Channel.HOST);
		return (JsonNode) message.getResult();
	}

	/** At a word start, with no letters typed, the phrase is answered as text. */
	@Test
	void atAWordStartAPhraseIsAnswered() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "");
			assertTrue(answered.has("phrase"), "a word start must carry a phrase: " + answered);
			assertTrue(answered.get("phrase").isTextual(), "the phrase must be text: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** With letters typed and a list that has a candidate not worth showing, the model is asked zero times and no phrase. */
	@Test
	void withLettersTypedAndAListThatHasCandidatesTheModelIsNotAskedAndNoPhraseIsGiven() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames("ach");
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		try {
			ObjectNode params = JSON.createObjectNode();
			params.put("before", "This is ");
			params.put("prefix", "ac");
			params.put("typed", "This is ac");
			params.put("requestId", 1);
			params.put("stream", false);
			JsonNode answered = (JsonNode) door.answer(1, params, Channel.HOST).getResult();
			assertTrue(answered.get("candidates").size() > 0, "the list must have a candidate: " + answered);
			assertEquals("ach", answered.get("candidates").get(0).asText(), "the candidates are the list's, not the model's: " + answered);
			// 28i 3.6 W31: the grey text of the wire is asked for the typed letters whatever the list shows, so the model is asked for it
			assertTrue(source.forwardCalls() > 0, "the grey text of the typed letters asks the model");
			assertTrue(answered.has("phrase"), "the wire answers the phrase of the typed letters: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** With letters typed and an empty list, the model is asked and the phrase's first word starts with the typed letters. */
	@Test
	void withLettersTypedAndAnEmptyListThePhraseStartsWithTheLetters() {
		UniformSource source = new UniformSource(0.5f);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "ac");
			assertTrue(source.forwardCalls() > 0, "the model must be asked when the list has nothing for the letters");
			JsonNode phrase = answered.get("phrase");
			assertNotNull(phrase, "the answer must carry a phrase: " + answered);
			assertTrue(phrase.isTextual(), "the phrase must be text: " + phrase);
			assertTrue(phrase.asText().split(" ")[0].startsWith("ac"),
					"the phrase's first word must start with the typed letters: " + phrase);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** With letters typed, an empty list and a phrase below 1.0E-6, the answer still has the phrase field: no cut. */
	@Test
	void withLettersTypedAndAnEmptyListAPhraseBelowOneInAMillionStillGivesThePhraseField() {
		Phrase expected = new ModelWords(new UniformSource(1.0E-7f)).phraseFrom("This is ", "ac");
		assertNotNull(expected, "the stand-in must give a phrase for the typed letters");
		assertTrue(expected.confidence() < 1.0E-6, "the stand-in confidence must be below the threshold");

		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(new UniformSource(1.0E-7f))));
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "ac");
			assertTrue(answered.has("phrase"), "below 1.0E-6 the phrase is still answered, no cut: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}
}
