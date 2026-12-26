package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RefreshRawAdditionsPrivateTest {

    @Test
    @DisplayName("refreshRawAdditions is private: the refresh is reached through giveOrder only")
    void refreshRawAdditionsIsPrivate() throws NoSuchMethodException {
        Method refresh = ProjectRecord.class.getDeclaredMethod("refreshRawAdditions");
        assertTrue(Modifier.isPrivate(refresh.getModifiers()),
                "refreshRawAdditions must be private, found modifiers: " + Modifier.toString(refresh.getModifiers()));
    }
}
