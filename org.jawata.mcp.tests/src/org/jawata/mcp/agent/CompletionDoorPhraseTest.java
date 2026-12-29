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

/** Step 3.6 W10: the completion door answers the grey phrase of the loaded model as text, after a blank, above the threshold. */
class CompletionDoorPhraseTest {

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

	/** The phrase the word source gives for the same text and prefix, from a second word source of the same kind. */
	private static Phrase expectedPhrase(float probability, String before, String prefix) {
		return new ModelWords(new UniformSource(probability)).phraseFrom(before, prefix);
	}

	private static CompletionModel modelOf(float probability) {
		return new CompletionModel(new ModelWords(new UniformSource(probability)));
	}

	@Test
	void theEmptyPrefixAnswerCarriesThePhraseAsText() {
		Phrase expected = expectedPhrase(0.5f, "This is ", "");
		assertNotNull(expected, "the stand-in must give a phrase for the empty prefix");
		assertFalse(expected.words().isEmpty());
		assertTrue(expected.confidence() >= 1.0E-6, "the stand-in confidence must reach the threshold");

		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> modelOf(0.5f));
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "");
			JsonNode phrase = answered.get("phrase");
			assertNotNull(phrase, "the answer must carry a phrase: " + answered);
			assertTrue(phrase.isTextual(), "the phrase must be text: " + phrase);
			assertEquals(String.join(" ", expected.words()), phrase.asText());
		} finally {
			door.chatClosed(connection);
		}
	}

	@Test
	void withNoModelLoadedTheAnswerHasCandidatesAndNoPhrase() {
		CompletionDoor door = doorWithNames("accountant");
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "");
			assertTrue(answered.has("candidates"), "the answer must carry candidates: " + answered);
			assertFalse(answered.has("phrase"), "no model loaded, so no phrase: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	@Test
	void aTypedPrefixWithAnEmptyListGivesThePhraseWithTheModelLoaded() {
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> modelOf(0.5f));
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "ac");
			assertTrue(answered.has("candidates"), "the answer must carry candidates: " + answered);
			assertTrue(answered.has("phrase"), "a typed prefix the list has nothing for, so the phrase: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}

	/** A phrase below 1.0E-6 is answered in the phrase field: the threshold cut is gone (D6 (3): no other cap). */
	@Test
	void aPhraseBelowOneInAMillionIsStillAnsweredInThePhraseField() {
		Phrase expected = expectedPhrase(1.0E-7f, "This is ", "");
		assertNotNull(expected, "the stand-in must give a phrase for the empty prefix");
		assertTrue(expected.confidence() < 1.0E-6, "the stand-in confidence must be below the threshold");

		CompletionDoor door = doorWithNames();
		door.modelSlot().install(() -> modelOf(1.0E-7f));
		door.chatOpened(connection);
		try {
			JsonNode answered = result(door, "This is ", "");
			assertTrue(answered.has("candidates"), "the answer must carry candidates: " + answered);
			assertTrue(answered.has("phrase"), "below 1.0E-6 the phrase is still answered, no cut: " + answered);
		} finally {
			door.chatClosed(connection);
		}
	}
}
