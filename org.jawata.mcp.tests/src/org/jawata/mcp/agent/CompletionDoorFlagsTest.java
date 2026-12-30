package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Step 3.7r W8: the two flags of a completion request, {@code useList} and {@code useModel}, switch the word list and the model. */
class CompletionDoorFlagsTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	/** A stand-in next-token model giving every vocabulary token the same probability, counting its forward calls. */
	private static final class UniformSource implements LogitSource {
		private static final String[] WORDS = {"\n", " actually", " is", " good", "."};
		private long calls;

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
			Arrays.fill(probs, 0.5f);
			return probs;
		}

		@Override
		public long forwardCalls() {
			return calls;
		}
	}

	/** The door and what the test watches of it: the stand-in source, the models the loader made, the open chat. */
	private static final class Rig {
		final UniformSource source = new UniformSource();
		final List<CompletionModel> made = new ArrayList<>();
		final Object connection = new Object();
		final CompletionDoor door;

		Rig() {
			List<String> names = List.of("accountant");
			door = new CompletionDoor(() -> null, () -> names);
			door.modelSlot().install(() -> {
				CompletionModel model = new CompletionModel(new ModelWords(source));
				made.add(model);
				return model;
			});
			door.chatOpened(connection);
			door.flagsChanged(connection, true, true);
			door.modelSlot().loads();
		}
	}

	@AfterEach
	void releaseShared() {
		CompletionDoor.shared().modelSlot().install(null);
	}

	/**
	 * Answers a streaming request with a numeric requestId from the rig's connection; when a flag is not null the connection
	 * first tells the door its flags (the flags message, A1: a request carries no flags of its own), the other flag staying on.
	 */
	private static JsonNode ask(Rig rig, Boolean useList, Boolean useModel, List<JsonRpcMessage> sent) {
		CompletionDoor door = rig.door;
		if (useList != null || useModel != null) {
			door.flagsChanged(rig.connection, useList == null || useList.booleanValue(), useModel == null || useModel.booleanValue());
		}
		ObjectNode params = JSON.createObjectNode();
		params.put("before", "This is ");
		params.put("typed", "This is ");
		params.put("requestId", 1);
		Consumer<JsonRpcMessage> notifier = sent::add;
		JsonRpcMessage message = door.answer(1, params, Channel.HOST, notifier, rig.connection);
		return (JsonNode) message.getResult();
	}

	private static boolean sentAWord(List<JsonRpcMessage> sent) {
		return sent.stream().anyMatch(m -> "_jawata/complete/word".equals(m.getMethod()));
	}

	@Test
	void withTheModelFlagOffNoGreyTextIsAnsweredAndTheModelIsNotAsked() {
		Rig rig = new Rig();
		try {
			long callsBefore = rig.source.forwardCalls();
			int loadsBefore = rig.door.modelSlot().loads();
			List<JsonRpcMessage> sent = new ArrayList<>();

			JsonNode answered = ask(rig,null, Boolean.FALSE, sent);

			assertFalse(answered.has("phrase"), "no grey text with the model off: " + answered);
			assertFalse(sentAWord(sent), "no word notification with the model off: " + sent);
			assertEquals(callsBefore, rig.source.forwardCalls(), "the model was asked with the model flag off");
			assertEquals(loadsBefore, rig.door.modelSlot().loads(), "the loader ran again with the model flag off");
		} finally {
			rig.door.chatClosed(rig.connection);
		}
	}

	@Test
	void withTheListFlagOffTheCandidatesAreEmptyAndThePhraseIsStillAnswered() {
		Rig rig = new Rig();
		try {
			JsonNode on = ask(rig,null, null, new ArrayList<>());
			assertTrue(on.get("candidates").size() > 0, "the stand-in must give candidates with the list on: " + on);

			JsonNode answered = ask(rig,Boolean.FALSE, null, new ArrayList<>());

			assertTrue(answered.get("candidates").isArray(), "candidates must stay an array: " + answered);
			assertEquals(0, answered.get("candidates").size(), "no candidates with the list off: " + answered);
			assertNotNull(answered.get("phrase"), "the phrase is still answered with the model on: " + answered);
		} finally {
			rig.door.chatClosed(rig.connection);
		}
	}

	@Test
	void withBothFlagsOffThereAreNoCandidatesNoPhraseAndTheModelIsLeftAlone() {
		Rig rig = new Rig();
		try {
			long callsBefore = rig.source.forwardCalls();
			int loadsBefore = rig.door.modelSlot().loads();
			List<JsonRpcMessage> sent = new ArrayList<>();

			JsonNode answered = ask(rig,Boolean.FALSE, Boolean.FALSE, sent);

			assertTrue(answered.get("candidates").isArray(), "candidates must stay an array: " + answered);
			assertEquals(0, answered.get("candidates").size(), "no candidates with both off: " + answered);
			assertFalse(answered.has("phrase"), "no phrase with both off: " + answered);
			assertEquals(1, answered.get("requestId").asInt());
			assertTrue(answered.get("done").asBoolean());
			assertFalse(sentAWord(sent), "no word notification with both off: " + sent);
			assertEquals(callsBefore, rig.source.forwardCalls(), "the model was asked with both flags off");
			assertEquals(loadsBefore, rig.door.modelSlot().loads(), "the loader ran again with both flags off");
		} finally {
			rig.door.chatClosed(rig.connection);
		}
	}

	@Test
	void aRequestWithNoFlagsAnswersAsBeforeAndAsWithBothFlagsTrue() {
		Rig rig = new Rig();
		try {
			JsonNode none = ask(rig,null, null, new ArrayList<>());
			JsonNode both = ask(rig,Boolean.TRUE, Boolean.TRUE, new ArrayList<>());

			assertTrue(none.get("candidates").size() > 0, "candidates as the list gives them: " + none);
			assertNotNull(none.get("phrase"), "a phrase when the model gives one: " + none);
			assertEquals(none.get("candidates"), both.get("candidates"));
			assertEquals(none.get("phrase"), both.get("phrase"));
		} finally {
			rig.door.chatClosed(rig.connection);
		}
	}

	@Test
	void afterARequestWithTheModelFlagOffTheModelIsReleased() {
		Rig rig = new Rig();
		try {
			assertTrue(rig.door.modelSlot().isLoaded());
			CompletionModel loaded = rig.made.get(0);

			ask(rig,null, Boolean.FALSE, new ArrayList<>());

			assertFalse(rig.door.modelSlot().isLoaded(), "the slot must be empty after the model flag went off");
			assertThrows(IllegalStateException.class, loaded::words, "the loaded model must have been closed");
		} finally {
			rig.door.chatClosed(rig.connection);
		}
	}

	@Test
	void aRequestWithTheModelFlagOnAfterTheReleaseLoadsTheModelAgain() {
		Rig rig = new Rig();
		try {
			ask(rig,null, Boolean.FALSE, new ArrayList<>());
			int loadsBefore = rig.door.modelSlot().loads();

			JsonNode answered = ask(rig,null, Boolean.TRUE, new ArrayList<>());

			assertEquals(loadsBefore + 1, rig.door.modelSlot().loads(), "the loader must run once more");
			assertNotNull(answered.get("phrase"), "the reloaded model answers a phrase: " + answered);
		} finally {
			rig.door.chatClosed(rig.connection);
		}
	}
}
