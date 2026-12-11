package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i 1.9 I4c1a: PersonsWords.gaveTheOrder(caller, exactText) says whether the last message the person typed to the principal presenting this key,
 * stripped, is exactly this text. It is what stays of the typed-word path once the stored release word is gone (the irreversible git words use it).
 */
class PersonsWordsGaveTheOrderTest {

    @Test
    @DisplayName("the last message, with whitespace around it, is the order when it is exactly the text")
    void theExactTextWithSurroundingWhitespaceIsTheOrder() {
        String key = "gave-the-order-exact-" + System.nanoTime();
        for (String typed : List.of("/force-push", "  /force-push  ", "\n/force-push\n", "\t/force-push \n")) {
            PersonsWords.said(key, typed);
            assertTrue(PersonsWords.gaveTheOrder(key, "/force-push"), "'" + typed.strip() + "' was exactly the order and was not taken as it");
        }
    }

    @Test
    @DisplayName("any other text is not the order: a part of it, more words around it, another case, a message that only mentions it")
    void anyOtherTextIsNotTheOrder() {
        String key = "gave-the-order-other-" + System.nanoTime();
        for (String typed : List.of("force-push", "/force-push now", "do not /force-push", "/force-pushed", "/FORCE-PUSH", "/force-push v1.2.3", "go on", "")) {
            PersonsWords.said(key, typed);
            assertFalse(PersonsWords.gaveTheOrder(key, "/force-push"), "'" + typed + "' is not exactly the order and was taken as it");
        }
    }

    @Test
    @DisplayName("what another key said is not this key's order, and a key that said nothing gave none")
    void anotherKeyDidNotGiveTheOrder() {
        String speaker = "gave-the-order-speaker-" + System.nanoTime();
        String other = "gave-the-order-listener-" + System.nanoTime();
        PersonsWords.said(speaker, "/force-push");
        assertTrue(PersonsWords.gaveTheOrder(speaker, "/force-push"), "CONTROL: the key that typed the order did not give it");
        assertFalse(PersonsWords.gaveTheOrder(other, "/force-push"), "another key's order was taken as this key's");
        assertFalse(PersonsWords.gaveTheOrder(null, "/force-push"), "a missing key gave the order");
    }

    @Test
    @DisplayName("a later message replaces the order: after it the order is no longer given")
    void aLaterMessageIsNoLongerTheOrder() {
        String key = "gave-the-order-later-" + System.nanoTime();
        PersonsWords.said(key, "/force-push");
        assertTrue(PersonsWords.gaveTheOrder(key, "/force-push"), "CONTROL: the order was not given before the later message");
        PersonsWords.said(key, "not yet, carry on");
        assertFalse(PersonsWords.gaveTheOrder(key, "/force-push"), "an older message still counted as the order after a later one");
    }
}
