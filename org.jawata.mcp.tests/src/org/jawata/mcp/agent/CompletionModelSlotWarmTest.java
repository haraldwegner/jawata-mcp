package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.CompletionModelSlot;
import org.jawata.mcp.complete.LogitSource;
import org.jawata.mcp.complete.ModelWords;
import org.junit.jupiter.api.Test;

/** W4 speed fix 2: a chat opening warms a loaded completion model with one empty request, and a failing warm-up keeps it loaded. */
class CompletionModelSlotWarmTest {

	/** A stand-in language model over four words that counts how often it was fed, and can be told to throw when fed. */
	private static final class FedSource implements LogitSource {
		private static final String[] WORDS = {"the", "actually", "this", "and"};
		private final boolean throwsWhenFed;
		private long calls;

		FedSource(boolean throwsWhenFed) {
			this.throwsWhenFed = throwsWhenFed;
		}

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
			if (throwsWhenFed) {
				throw new IllegalStateException("stand-in refuses to feed");
			}
			return new float[] {0.4f, 0.3f, 0.2f, 0.1f};
		}

		@Override
		public long forwardCalls() {
			return calls;
		}
	}

	/** A chat opening feeds the loaded model once: the warm-up asks for the empty text and the empty prefix. */
	@Test
	void chatOpenedFeedsTheLoadedModelOnce() {
		FedSource source = new FedSource(false);
		CompletionModel model = new CompletionModel(new ModelWords(source));
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(() -> model);

		slot.chatOpened();
		slot.current(); // waits for the background load and its warm-up

		assertEquals(1, source.forwardCalls());
	}

	/** A model whose stand-in throws when fed is still loaded, and the load counts once. */
	@Test
	void aWarmUpThatThrowsStillLeavesTheModelLoaded() {
		FedSource source = new FedSource(true);
		CompletionModel model = new CompletionModel(new ModelWords(source));
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(() -> model);

		slot.chatOpened();

		assertTrue(slot.isLoaded());
		assertEquals(1, slot.loads());
	}

	/** A loaded object that is not a completion model is loaded, and the warm-up asks it nothing. */
	@Test
	void aLoadedObjectThatIsNotAModelIsLoadedAndNotWarmed() {
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(() -> () -> { });

		slot.chatOpened();

		assertTrue(slot.isLoaded());
		assertEquals(1, slot.loads());
	}
}
