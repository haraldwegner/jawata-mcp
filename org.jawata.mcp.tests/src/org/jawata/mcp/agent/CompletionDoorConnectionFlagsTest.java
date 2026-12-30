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
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i A1: the door owns the two completion flags per connection. A request is answered by the flags of the connection it
 * comes from; the request's own {@code useList} and {@code useModel} fields are ignored, and a request never releases the model.
 */
class CompletionDoorConnectionFlagsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A stand-in next-token model giving every vocabulary token the same probability. */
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

    /** One door over the stand-in model with two open chats, A and B, whose flags the test sets. */
    private static final class Rig {
        final Object a = new Object();
        final Object b = new Object();
        final CompletionDoor door;

        Rig() {
            List<String> names = List.of("accountant");
            door = new CompletionDoor(() -> null, () -> names);
            door.modelSlot().install(() -> new CompletionModel(new ModelWords(new UniformSource())));
            door.chatOpened(a);
            door.chatOpened(b);
        }

        void closeBothChats() {
            door.chatClosed(a);
            door.chatClosed(b);
        }
    }

    /** Answers a streaming request from a connection; the two old fields are written only when not null. */
    private static JsonNode ask(CompletionDoor door, Object connection, Boolean useList, Boolean useModel) {
        ObjectNode params = JSON.createObjectNode();
        params.put("before", "This is ");
        params.put("typed", "This is ");
        params.put("requestId", 1);
        if (useList != null) {
            params.put("useList", useList.booleanValue());
        }
        if (useModel != null) {
            params.put("useModel", useModel.booleanValue());
        }
        JsonRpcMessage message = door.answer(1, params, Channel.HOST, m -> { }, connection);
        return (JsonNode) message.getResult();
    }

    @Test
    void aRequestFromTheConnectionWhoseModelIsOffReleasesNoModelAnotherConnectionWants() {
        Rig rig = new Rig();
        try {
            rig.door.flagsChanged(rig.a, true, false);
            rig.door.flagsChanged(rig.b, true, true);
            assertEquals(1, rig.door.modelSlot().loads(), "B's flags message loads the model once");
            assertTrue(rig.door.modelSlot().isLoaded());

            JsonNode fromA = ask(rig.door, rig.a, null, null);

            assertFalse(fromA.has("phrase"), "no model text for the connection whose model is off: " + fromA);
            assertTrue(rig.door.modelSlot().isLoaded(), "A's request must not release the model B wants");
            assertEquals(1, rig.door.modelSlot().loads(), "the model was not loaded again");
            assertNotNull(ask(rig.door, rig.b, null, null).get("phrase"), "B still gets its model text");
        } finally {
            rig.closeBothChats();
        }
    }

    @Test
    void theListFlagIsPerConnectionAndAnAnswerWithoutFieldsFollowsIt() {
        Rig rig = new Rig();
        try {
            rig.door.flagsChanged(rig.a, false, true);
            rig.door.flagsChanged(rig.b, true, true);

            JsonNode fromA = ask(rig.door, rig.a, null, null);
            JsonNode fromB = ask(rig.door, rig.b, null, null);

            assertTrue(fromA.get("candidates").isArray(), "candidates stay an array: " + fromA);
            assertEquals(0, fromA.get("candidates").size(), "the list is off for A: " + fromA);
            assertTrue(fromB.get("candidates").size() > 0, "the list is on for B: " + fromB);
        } finally {
            rig.closeBothChats();
        }
    }

    @Test
    void theOldRequestFieldsAreIgnoredForAConnectionWhoseFlagsSayOn() {
        Rig rig = new Rig();
        try {
            rig.door.flagsChanged(rig.a, true, true);
            rig.door.flagsChanged(rig.b, true, true);
            assertEquals(1, rig.door.modelSlot().loads());

            JsonNode answered = ask(rig.door, rig.a, Boolean.FALSE, Boolean.FALSE);

            assertTrue(answered.get("candidates").size() > 0, "useList false in the request changes nothing: " + answered);
            assertNotNull(answered.get("phrase"), "useModel false in the request changes nothing: " + answered);
            assertTrue(rig.door.modelSlot().isLoaded(), "the request fields release nothing");
            assertEquals(1, rig.door.modelSlot().loads());
        } finally {
            rig.closeBothChats();
        }
    }

    @Test
    void theOldRequestFieldsDoNotSwitchOnWhatTheConnectionsFlagsSayOff() {
        Rig rig = new Rig();
        try {
            rig.door.flagsChanged(rig.a, false, false);
            rig.door.flagsChanged(rig.b, true, true);

            JsonNode answered = ask(rig.door, rig.a, Boolean.TRUE, Boolean.TRUE);

            assertEquals(0, answered.get("candidates").size(), "useList true in the request does not override the flags: " + answered);
            assertFalse(answered.has("phrase"), "useModel true in the request does not override the flags: " + answered);
        } finally {
            rig.closeBothChats();
        }
    }

    @Test
    void aConnectionTheDoorNeverHadFlagsForCountsAsOnForBoth() {
        Rig rig = new Rig();
        try {
            rig.door.flagsChanged(rig.a, false, false);
            Object stranger = new Object();

            JsonNode answered = ask(rig.door, stranger, null, null);
            JsonNode withNull = ask(rig.door, null, null, null);

            assertTrue(answered.get("candidates").size() > 0, "list on by default: " + answered);
            assertNotNull(answered.get("phrase"), "model on by default: " + answered);
            assertTrue(withNull.get("candidates").size() > 0, "a request with no connection counts as on: " + withNull);
            assertNotNull(withNull.get("phrase"), "a request with no connection counts as on: " + withNull);
        } finally {
            rig.closeBothChats();
        }
    }
}
