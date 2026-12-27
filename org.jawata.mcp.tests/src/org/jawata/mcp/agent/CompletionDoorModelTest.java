package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Step 3.6 W6a2: the completion door answers from the loaded model only when the list shows no candidate. */
class CompletionDoorModelTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	/** A stand-in language model over four words that counts how often it was asked for logits. */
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

	@AfterEach
	void releaseShared() {
		CompletionDoor.shared().modelSlot().install(null);
	}

	private static CompletionDoor doorWithNames(String... names) {
		List<String> list = List.of(names);
		return new CompletionDoor(() -> null, () -> list);
	}

	private static CompletionModel modelOf(CountingSource source) {
		return new CompletionModel(new ModelWords(source));
	}

	/** Answers a completion request from the host and returns the candidates array. */
	private static JsonNode candidates(CompletionDoor door, String before, String prefix) {
		ObjectNode params = JSON.createObjectNode();
		params.put("before", before);
		if (prefix != null) {
			params.put("prefix", prefix);
		}
		JsonRpcMessage message = door.answer(1, params, Channel.HOST);
		return ((JsonNode) message.getResult()).get("candidates");
	}

	private static JsonNode asArray(List<String> words) {
		return JSON.valueToTree(words);
	}

	@Test
	void aShownCandidateKeepsTheListAndAsksTheModelNothing() {
		CountingSource source = new CountingSource();
		CompletionDoor door = doorWithNames("accountant");
		door.modelSlot().install(() -> modelOf(source));
		door.chatOpened();
		JsonNode loaded = candidates(door, "This is ", "ac");

		CompletionDoor plain = doorWithNames("accountant");
		JsonNode list = candidates(plain, "This is ", "ac");

		assertEquals(list, loaded);
		assertEquals(0L, source.forwardCalls());
		door.chatClosed();
	}

	@Test
	void aListWithNoShownCandidateAnswersTheModel() {
		CountingSource source = new CountingSource();
		CompletionDoor door = doorWithNames();
		CompletionModel model = modelOf(source);
		door.modelSlot().install(() -> model);
		door.chatOpened();

		JsonNode answered = candidates(door, "This is ", "ac");
		List<String> expected = model.words().candidates("This is ", "ac", CompletionDoor.CANDIDATE_LIMIT);

		assertEquals(asArray(expected), answered);
		door.chatClosed();
	}

	@Test
	void withNothingLoadedTheAnswerIsTheList() {
		CompletionDoor door = doorWithNames("accountant");
		door.chatOpened();
		JsonNode answered = candidates(door, "This is ", "ac");
		assertTrue(answered.isArray());
		assertTrue(answered.toString().contains("accountant"));
		door.chatClosed();
	}

	@Test
	void afterTheChatClosesTheAnswerIsTheListAgain() {
		CountingSource source = new CountingSource();
		CompletionDoor door = doorWithNames("accountant");
		door.modelSlot().install(() -> modelOf(source));
		door.chatOpened();
		door.chatClosed();

		JsonNode answered = candidates(door, "This is ", "ac");
		assertTrue(answered.toString().contains("accountant"));
		assertFalse(door.modelSlot().isLoaded());
	}

	@Test
	void aLoaderThatIsNotAModelLeavesTheAnswerTheList() {
		CompletionDoor door = doorWithNames("accountant");
		door.modelSlot().install(() -> () -> { });
		door.chatOpened();
		JsonNode answered = candidates(door, "This is ", "ac");
		assertTrue(answered.toString().contains("accountant"));
		door.chatClosed();
	}

	@Test
	void installModelLoaderLoadsNothing() {
		CompletionDoor.installModelLoader();
		assertFalse(CompletionDoor.shared().modelSlot().isLoaded());
		assertEquals(0, CompletionDoor.shared().modelSlot().loads());
	}

	@Test
	void theBundledModelAnswersAnUnlistedPrefix() throws Exception {
		Path weights = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
		Assumptions.assumeTrue(Files.isRegularFile(weights.resolve("model.safetensors")),
				"weights not found in " + weights);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(CompletionModel::openBundled);
		door.chatOpened();
		JsonNode answered = candidates(door, "This is ", "ac");
		List<String> words = new ArrayList<>();
		answered.forEach(node -> words.add(node.asText()));
		assertTrue(words.contains("actually"), "candidates were " + words);
		door.chatClosed();
		assertFalse(door.modelSlot().isLoaded());
	}
}
