package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.field.ClientDirectory;
import org.jawata.mcp.field.FieldEvent;
import org.jawata.mcp.field.FieldPile;
import org.jawata.mcp.field.FieldRecorder;
import org.jawata.mcp.learn.EventTap;
import org.jawata.mcp.learn.SessionLedger;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Sprint 28i, R1.1 stage 5 repair, step M3 (architect F2: every pre-ticket refusal returns through one exit): a call the access policy, the
 * unpaid precedent charge or the failed acceptance refuses is a finished call like any other. It lands exactly one shape in the field pile,
 * naming the tool and carrying the refusal's code, and the pile never holds a part of the call's arguments.
 */
class EveryRefusalReachesTheFieldPileTest {

    /** A tap that records into the given pile, as the application wires it, with no learner store. */
    private static EventTap tapRecordingInto(FieldPile pile) {
        ClientDirectory clients = new ClientDirectory();
        clients.record(RefusedCall.SESSION, "claude-code");
        EventTap tap = new EventTap(new SessionLedger(), null);
        tap.setFieldRecorder(new FieldRecorder(pile, clients, "3.11.0"));
        return tap;
    }

    @ParameterizedTest
    @EnumSource(RefusedCall.class)
    void aRefusedCallLandsExactlyOneShapeNamingTheToolWithTheCode(RefusedCall refusal, @TempDir Path dir) throws Exception {
        FieldPile pile = new FieldPile(dir.resolve("pile"));
        RefusedCall.Provoked provoked = refusal.provoke(dir, tapRecordingInto(pile));
        assertEquals(provoked.code(), provoked.response().getError().getCode(), "the call was refused with the expected code");

        List<FieldEvent> shapes = pile.fold().stream().filter(event -> event.shapeKey().startsWith(provoked.tool())).toList();

        assertEquals(1, shapes.size(), "the refused call lands exactly one shape of its tool in the pile: " + pile.fold());
        assertTrue(shapes.get(0).shapeKey().contains(provoked.code()), "the shape carries the code: " + shapes.get(0).shapeKey());
        assertFalse(shapes.get(0).ok());
    }

    @ParameterizedTest
    @EnumSource(RefusedCall.class)
    void thePileHoldsNoPartOfTheRefusedCallsArguments(RefusedCall refusal, @TempDir Path dir) throws Exception {
        FieldPile pile = new FieldPile(dir.resolve("pile"));
        RefusedCall.Provoked provoked = refusal.provoke(dir, tapRecordingInto(pile));

        assertTrue(pile.fold().stream().anyMatch(event -> event.shapeKey().startsWith(provoked.tool())),
            "the refused call is in the pile, so the absence below is not vacuous: " + pile.fold());
        String text = Files.readString(dir.resolve("pile").resolve(FieldPile.FILE_NAME));
        assertFalse(text.contains(provoked.secret()), "the call's arguments appear nowhere in the pile: " + text);
    }
}
