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

	/** The stand-in connection whose chat a test opens and closes. */
	private final Object connection = new Object();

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
	void aTypedLettersAskTheModelAndKeepTheNameFirst() {
		CountingSource source = new CountingSource();
		CompletionDoor door = doorWithNames("accountant");
		door.modelSlot().install(() -> modelOf(source));
		door.chatOpened(connection);
		JsonNode loaded = candidates(door, "This is ", "ac");

		assertEquals("accountant", loaded.get(0).asText());
		assertTrue(source.forwardCalls() >= 1L);
		door.chatClosed(connection);
	}

	@Test
	void aListWithNoShownCandidateAnswersTheModel() {
		CountingSource source = new CountingSource();
		CompletionDoor door = doorWithNames();
		CompletionModel model = modelOf(source);
		door.modelSlot().install(() -> model);
		door.chatOpened(connection);

		JsonNode answered = candidates(door, "This is ", "ac");
		List<String> expected = model.words().candidates("This is ", "ac", CompletionDoor.CANDIDATE_LIMIT);

		for (int i = 0; i < expected.size(); i++) {
			assertEquals(expected.get(i), answered.get(i).asText());
		}
		door.chatClosed(connection);
	}

	@Test
	void withNothingLoadedTheAnswerIsTheList() {
		CompletionDoor door = doorWithNames("accountant");
		door.chatOpened(connection);
		JsonNode answered = candidates(door, "This is ", "ac");
		assertTrue(answered.isArray());
		assertTrue(answered.toString().contains("accountant"));
		door.chatClosed(connection);
	}

	@Test
	void afterTheChatClosesTheAnswerIsTheListAgain() {
		CountingSource source = new CountingSource();
		CompletionDoor door = doorWithNames("accountant");
		door.modelSlot().install(() -> modelOf(source));
		door.chatOpened(connection);
		door.chatClosed(connection);

		JsonNode answered = candidates(door, "This is ", "ac");
		assertTrue(answered.toString().contains("accountant"));
		assertFalse(door.modelSlot().isLoaded());
	}

	@Test
	void aLoaderThatIsNotAModelLeavesTheAnswerTheList() {
		CompletionDoor door = doorWithNames("accountant");
		door.modelSlot().install(() -> () -> { });
		door.chatOpened(connection);
		JsonNode answered = candidates(door, "This is ", "ac");
		assertTrue(answered.toString().contains("accountant"));
		door.chatClosed(connection);
	}

	@Test
	void installModelLoaderLoadsNothing() {
		// the load count is the JVM's, not this test's: other classes' loads on the shared door stay in it, so compare the counts
		int before = CompletionDoor.shared().modelSlot().loads();
		CompletionDoor.installModelLoader();
		assertFalse(CompletionDoor.shared().modelSlot().isLoaded());
		assertEquals(before, CompletionDoor.shared().modelSlot().loads());
	}

	@Test
	void theBundledModelAnswersAnUnlistedPrefix() throws Exception {
		Path weights = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
		Assumptions.assumeTrue(Files.isRegularFile(weights.resolve("model.safetensors")),
				"weights not found in " + weights);
		CompletionDoor door = doorWithNames();
		door.modelSlot().install(CompletionModel::openBundled);
		door.chatOpened(connection);
		JsonNode answered = candidates(door, "This is ", "ac");
		List<String> words = new ArrayList<>();
		answered.forEach(node -> words.add(node.asText()));
		assertTrue(words.contains("actually"), "candidates were " + words);
		door.chatClosed(connection);
		assertFalse(door.modelSlot().isLoaded());
	}

	/** C21: with the English words present, the engine's own door still offers the model's "actually" for "This is ac". */
	@Test
	void theEngineDoorOffersActuallyForThisIsAc() throws Exception {
		Path weights = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
		Assumptions.assumeTrue(Files.isRegularFile(weights.resolve("model.safetensors")),
				"weights not found in " + weights);
		CompletionDoor door = new CompletionDoor(() -> null, () -> List.of("acme"));
		door.modelSlot().install(CompletionModel::openBundled);
		door.chatOpened(connection);
		JsonNode answered = candidates(door, "This is ", "ac");
		List<String> words = new ArrayList<>();
		answered.forEach(node -> words.add(node.asText()));
		assertTrue(words.contains("actually"), "candidates were " + words);
		door.chatClosed(connection);
	}

	/** C21: the list holds at most 20 candidates, a project name comes first and the model's "actually" comes before the plain English words. */
	@Test
	void theOrderIsProjectNameThenModelThenEnglish() throws Exception {
		Path weights = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
		Assumptions.assumeTrue(Files.isRegularFile(weights.resolve("model.safetensors")),
				"weights not found in " + weights);
		CompletionDoor door = new CompletionDoor(() -> null, () -> List.of("acme"));
		door.modelSlot().install(CompletionModel::openBundled);
		door.chatOpened(connection);
		JsonNode answered = candidates(door, "This is ", "ac");
		List<String> words = new ArrayList<>();
		answered.forEach(node -> words.add(node.asText()));
		assertTrue(words.size() <= 20, "at most 20 candidates, was " + words.size());
		assertEquals("acme", words.get(0), "the project name comes first: " + words);
		assertTrue(words.indexOf("actually") > 0 && words.indexOf("actually") <= 2,
				"the model's candidate comes right after the name: " + words);
		door.chatClosed(connection);
	}

	/** Step 3.6 C21 order: the project's name first, then his own word, then the model's candidate, then plain English words. */
	@Test
	void hisWordComesAfterTheNameAndBeforeTheModel() throws Exception {
		Path weights = Path.of(System.getProperty("user.dir"), "build", "weights-cache");
		Assumptions.assumeTrue(Files.isRegularFile(weights.resolve("model.safetensors")),
				"weights not found in " + weights);
		String savedSwitch = System.getProperty(org.jawata.mcp.knowledge.TranscriptStore.ENABLED_PROPERTY);
		System.clearProperty(org.jawata.mcp.knowledge.TranscriptStore.ENABLED_PROPERTY);
		org.jawata.mcp.knowledge.H2ExperienceStore store = org.jawata.mcp.knowledge.H2ExperienceStore.openMemory();
		try {
			org.jawata.mcp.knowledge.TranscriptStore lane = new org.jawata.mcp.knowledge.TranscriptStore(store);
			hisWordSaid(lane, 1, "accept");
			hisWordSaid(lane, 2, "accept");
			CompletionDoor door = new CompletionDoor(() -> lane, () -> List.of("acme"));
			door.modelSlot().install(CompletionModel::openBundled);
			door.chatOpened(connection);
			JsonNode answered = candidates(door, "This is ", "ac");
			List<String> words = new ArrayList<>();
			answered.forEach(node -> words.add(node.asText()));
			assertTrue(words.size() <= 20, "at most 20 candidates, was " + words.size());
			assertEquals("acme", words.get(0), "the project name comes first: " + words);
			assertEquals("accept", words.get(1), "his own word comes after the name: " + words);
			assertEquals("actually", words.get(2), "the model's candidate comes after his word: " + words);
			door.chatClosed(connection);
		} finally {
			store.close();
			if (savedSwitch == null) {
				System.clearProperty(org.jawata.mcp.knowledge.TranscriptStore.ENABLED_PROPERTY);
			} else {
				System.setProperty(org.jawata.mcp.knowledge.TranscriptStore.ENABLED_PROPERTY, savedSwitch);
			}
		}
	}

	/** Stores one message of his, the way the transcript reader stores it: the agent's reply is a fixed text. */
	private static void hisWordSaid(org.jawata.mcp.knowledge.TranscriptStore lane, int turn, String his) {
		assertEquals(org.jawata.mcp.knowledge.TranscriptStore.Appended.STORED,
				lane.append(new org.jawata.mcp.knowledge.TranscriptStore.Turn("s1", "k" + turn,
						java.time.Instant.parse("2026-10-17T10:00:00Z").plusSeconds(turn), "claude-code", "turn", his,
						"the agent said this", List.of())));
	}
}
