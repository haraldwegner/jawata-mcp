package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Step 3.6 W17: an older {@code _jawata/complete} request does not hold a newer one back, and its answer is dropped, never late:
 * the newest request of the door supersedes the older ones, which stop their phrase at the next word.
 */
class CompletionDoorSupersedeTest {

	private static final ObjectMapper JSON = new ObjectMapper();

	private static final String[] WORDS = {"\n", " actually", " is", " good", "."};

	/** The feed on which the first request is held inside the model. */
	private static final int HOLD_AT = 3;

	/**
	 * A stand-in next-token model giving every token the same probability. It counts its feeds, and when armed it holds the
	 * third feed (made by the first request) on a latch until the test releases it; a test double only.
	 */
	private static final class HoldingSource implements LogitSource {
		private final AtomicInteger feeds = new AtomicInteger();
		private final AtomicInteger feedsAfterHold = new AtomicInteger();
		private final CountDownLatch entered = new CountDownLatch(1);
		private final CountDownLatch release = new CountDownLatch(1);
		private volatile int holdAt;
		private volatile Thread held;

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
			int n = feeds.incrementAndGet();
			Thread current = Thread.currentThread();
			if (holdAt > 0 && n == holdAt) {
				held = current;
				entered.countDown();
				try {
					release.await(20, TimeUnit.SECONDS);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			} else if (current == held) {
				feedsAfterHold.incrementAndGet();
			}
			float[] probs = new float[WORDS.length];
			Arrays.fill(probs, 0.5f);
			return probs;
		}

		@Override
		public long forwardCalls() {
			return feeds.get();
		}
	}

	/** The stand-in connection the chats of these tests are opened and closed for. */
	private static final Object CONNECTION = new Object();

	private static CompletionDoor doorOver(HoldingSource source) {
		CompletionDoor door = new CompletionDoor(() -> null, () -> List.of());
		door.modelSlot().install(() -> new CompletionModel(new ModelWords(source)));
		door.chatOpened(CONNECTION);
		door.flagsChanged(CONNECTION, true, true);
		door.modelSlot().current(); // waits for the background load and its warm-up, so the count below starts after it
		source.feeds.set(0); // the warm-up of the chat opening is not a feed of a request; count from here
		return door;
	}

	private static JsonNode ask(CompletionDoor door, String before) {
		ObjectNode params = JSON.createObjectNode();
		params.put("before", before);
		params.put("typed", before);
		params.put("requestId", 1);
		return (JsonNode) door.answer(1, params, Channel.HOST).getResult();
	}

	/** Feeds one request makes alone on a fresh door: the cost of a whole phrase. */
	private static long feedsOfOneWholeRequest() {
		HoldingSource source = new HoldingSource();
		CompletionDoor door = doorOver(source);
		try {
			ask(door, "This is ");
			return source.forwardCalls();
		} finally {
			door.chatClosed(CONNECTION);
		}
	}

	@Test
	void aSingleRequestAnswersItsPhraseAsBefore() {
		HoldingSource source = new HoldingSource();
		CompletionDoor door = doorOver(source);
		try {
			JsonNode answered = ask(door, "This is ");
			assertNotNull(answered.get("phrase"), "a lone request must carry its phrase: " + answered);
			assertTrue(answered.get("phrase").isTextual());
		} finally {
			door.chatClosed(CONNECTION);
		}
	}

	@Test
	void twoRequestsThatDoNotOverlapGetTheirPhrases() {
		HoldingSource source = new HoldingSource();
		CompletionDoor door = doorOver(source);
		try {
			JsonNode first = ask(door, "This is ");
			JsonNode second = ask(door, "This is ");
			assertNotNull(first.get("phrase"), "the first request must carry its phrase: " + first);
			assertNotNull(second.get("phrase"), "the second request must carry its phrase: " + second);
		} finally {
			door.chatClosed(CONNECTION);
		}
	}

	@Test
	void anOlderRequestIsSupersededAndTheNewerOneAnsweredWithItsPhrase() throws Exception {
		long wholeRequest = feedsOfOneWholeRequest();
		HoldingSource source = new HoldingSource();
		CompletionDoor door = doorOver(source);
		ExecutorService pool = Executors.newCachedThreadPool();
		try {
			source.holdAt = HOLD_AT;
			Future<JsonNode> first = pool.submit(() -> ask(door, "This is "));
			assertTrue(source.entered.await(10, TimeUnit.SECONDS), "the first request must reach the model");

			Future<JsonNode> second = pool.submit(() -> ask(door, "This is "));
			Thread.sleep(300);
			long releasedAt = System.nanoTime();
			source.release.countDown();

			JsonNode secondAnswer = second.get(10, TimeUnit.SECONDS);
			long secondMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - releasedAt);
			JsonNode firstAnswer = first.get(10, TimeUnit.SECONDS);

			assertTrue(firstAnswer.has("candidates"), "the superseded answer must carry candidates: " + firstAnswer);
			assertFalse(firstAnswer.has("phrase"), "the superseded answer must carry no phrase: " + firstAnswer);
			assertNotNull(secondAnswer.get("phrase"), "the newest answer must carry its phrase: " + secondAnswer);

			assertTrue(source.feedsAfterHold.get() <= 1,
					"the superseded request must make at most one feed after the release, made " + source.feedsAfterHold.get());

			assertTrue(secondMillis < 3000, "the newest answer must not wait for the older one's remaining words: " + secondMillis + " ms");
			assertTrue(source.forwardCalls() < 2 * wholeRequest,
					"the overtaken phrase must stop early: " + source.forwardCalls() + " feeds against two whole requests of " + wholeRequest);
		} finally {
			source.release.countDown();
			pool.shutdownNow();
			door.chatClosed(CONNECTION);
		}
	}

	@Test
	void aRequestOvertakenInItsLastFeedAnswersWithoutAPhrase() throws Exception {
		long wholeRequest = feedsOfOneWholeRequest();
		HoldingSource source = new HoldingSource();
		CompletionDoor door = doorOver(source);
		ExecutorService pool = Executors.newCachedThreadPool();
		try {
			source.holdAt = (int) wholeRequest;
			Future<JsonNode> first = pool.submit(() -> ask(door, "This is "));
			assertTrue(source.entered.await(10, TimeUnit.SECONDS), "the first request must reach its last feed");

			Future<JsonNode> second = pool.submit(() -> ask(door, "This is "));
			Thread.sleep(300);
			source.release.countDown();

			JsonNode secondAnswer = second.get(10, TimeUnit.SECONDS);
			JsonNode firstAnswer = first.get(10, TimeUnit.SECONDS);

			assertTrue(firstAnswer.has("candidates"), "the overtaken answer must carry candidates: " + firstAnswer);
			assertFalse(firstAnswer.has("phrase"), "an answer overtaken in its last feed must carry no phrase: " + firstAnswer);
			assertNotNull(secondAnswer.get("phrase"), "the newest answer must carry its phrase: " + secondAnswer);
		} finally {
			source.release.countDown();
			pool.shutdownNow();
			door.chatClosed(CONNECTION);
		}
	}
}
