package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

/** Step 3.6r C3b: the door counts open chats, so the model is released only when the last chat closes. */
class CompletionDoorChatCountTest {

	/** A loader that counts its runs, and whose handle counts its closes. */
	private static final class Counting {
		final AtomicInteger runs = new AtomicInteger();
		final AtomicInteger closes = new AtomicInteger();

		Supplier<AutoCloseable> loader() {
			return () -> {
				runs.incrementAndGet();
				return () -> closes.incrementAndGet();
			};
		}
	}

	@Test
	void aDoorWithNoChatOpenedHasLoadedNothing() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		assertEquals(0, door.modelSlot().loads());
		assertEquals(0, fake.runs.get());
	}

	@Test
	void oneChatOpenedLoadsOnce() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		door.chatOpened();
		assertEquals(1, door.modelSlot().loads());
		assertEquals(1, fake.runs.get());
		assertTrue(door.modelSlot().isLoaded());
	}

	@Test
	void twoOpenedThenOneClosedKeepsTheModelLoaded() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		door.chatOpened();
		door.chatOpened();
		door.chatClosed();
		assertEquals(0, fake.closes.get());
		assertTrue(door.modelSlot().isLoaded());
	}

	@Test
	void theSecondClosedReleasesTheModel() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		door.chatOpened();
		door.chatOpened();
		door.chatClosed();
		door.chatClosed();
		assertEquals(1, fake.closes.get());
		assertFalse(door.modelSlot().isLoaded());
	}

	@Test
	void aChatOpenedAfterAllClosedLoadsAgain() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		door.chatOpened();
		door.chatOpened();
		door.chatClosed();
		door.chatClosed();
		door.chatOpened();
		assertEquals(2, door.modelSlot().loads());
		assertTrue(door.modelSlot().isLoaded());
	}

	@Test
	void aChatClosedWithNoChatOpenedThrowsNothingAndChangesNothing() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		assertDoesNotThrow(() -> door.chatClosed());
		assertEquals(0, door.modelSlot().loads());
		assertEquals(0, fake.runs.get());
		assertEquals(0, fake.closes.get());
	}
}
