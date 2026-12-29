package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jawata.mcp.complete.CompletionModelSlot;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Step 3.6r C3: the completion model is loaded only while a chat is open, and never at start. */
class CompletionModelSlotTest {

	/** A loader that counts its runs, and whose handle counts its closes. */
	private static final class Counting {
		final AtomicInteger runs = new AtomicInteger();
		final AtomicInteger closes = new AtomicInteger();
		boolean closeThrows;

		Supplier<AutoCloseable> loader() {
			return () -> {
				runs.incrementAndGet();
				return () -> {
					closes.incrementAndGet();
					if (closeThrows) {
						throw new IllegalStateException("close fails");
					}
				};
			};
		}
	}

	@Test
	void constructingAndInstallingLoadsNothing() {
		Counting fake = new Counting();
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(fake.loader());
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		assertEquals(0, slot.loads());
		assertEquals(0, door.modelSlot().loads());
		assertEquals(0, fake.runs.get());
	}

	/** A slot and a door built and used for a request with no chat opened load nothing and hold no model. */
	@Test
	void aDoorNotAskedForTheModelNeverLoadsIt() {
		Counting fake = new Counting();
		CompletionDoor door = new CompletionDoor(null, null);
		door.modelSlot().install(fake.loader());
		ObjectNode params = new ObjectMapper().createObjectNode();
		params.put("before", "This is ");
		params.put("typed", "This is ");
		params.put("requestId", 1);
		params.put("stream", false);
		door.answer(1, params, Channel.HOST);
		assertEquals(0, door.modelSlot().loads());
		assertFalse(door.modelSlot().isLoaded());
		assertEquals(0, fake.runs.get());
	}

	@Test
	void chatOpenedLoadsOnceAndASecondOpenDoesNothing() {
		Counting fake = new Counting();
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(fake.loader());
		slot.chatOpened();
		assertEquals(1, slot.loads());
		assertTrue(slot.isLoaded());
		slot.chatOpened();
		assertEquals(1, slot.loads());
	}

	@Test
	void chatClosedClosesTheLoadedModelAndEmptiesTheSlot() {
		Counting fake = new Counting();
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(fake.loader());
		slot.chatOpened();
		slot.chatClosed();
		assertEquals(1, fake.closes.get());
		assertFalse(slot.isLoaded());
	}

	@Test
	void chatOpenedAfterCloseLoadsAgain() {
		Counting fake = new Counting();
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(fake.loader());
		slot.chatOpened();
		slot.chatClosed();
		slot.chatOpened();
		assertEquals(2, slot.loads());
		assertTrue(slot.isLoaded());
	}

	@Test
	void aSlotWithNoLoaderDoesNothingAndThrowsNothing() {
		CompletionModelSlot slot = new CompletionModelSlot();
		assertDoesNotThrow(() -> {
			slot.chatOpened();
			slot.chatClosed();
		});
		assertEquals(0, slot.loads());
		assertFalse(slot.isLoaded());
	}

	@Test
	void aCloseThatThrowsDoesNotMakeChatClosedThrow() {
		Counting fake = new Counting();
		fake.closeThrows = true;
		CompletionModelSlot slot = new CompletionModelSlot();
		slot.install(fake.loader());
		slot.chatOpened();
		assertDoesNotThrow(slot::chatClosed);
		assertFalse(slot.isLoaded());
	}

	@Test
	void aDoorWithNoLoaderInstalledLoadsNothingWhenAChatOpens() {
		CompletionDoor door = new CompletionDoor(null, null);
		Object connection = new Object();
		door.chatOpened(connection);
		try {
			assertEquals(0, door.modelSlot().loads());
		} finally {
			door.chatClosed(connection);
		}
	}
}
