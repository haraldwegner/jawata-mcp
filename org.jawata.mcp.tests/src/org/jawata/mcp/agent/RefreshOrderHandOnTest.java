package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 C2c R1: an order for a refresh is handed on at the turn boundary exactly as an order for phases is: the order's own hand-on text, and
 * in Team the mode's order line after a newline. The shape is compared with the shape of the PHASES order of the same session; the words differ.
 */
class RefreshOrderHandOnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static PrincipalSession inSingle(String id) {
        return new PrincipalSession(id, "/w", false);
    }

    private static PrincipalSession inTeam(String id) {
        PrincipalSession session = new PrincipalSession(id, "/w", false);
        session.setMode(Channel.HOST, Mode.TEAM);
        return session;
    }

    private static TurnBoundary idleOver(ProjectRecord record) {
        return new TurnBoundary(session -> List.of(), new AttemptLedger(), session -> false, session -> Optional.empty(), () -> record);
    }

    /** What the boundary hands on for the one order of that kind in a fresh record, with the order it handed on. */
    private static String handedOn(String kind, PrincipalSession session, Order[] given) {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h");
        record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", kind).put("subject", "PHASES".equals(kind) ? "28h" : ""));
        TurnBoundary.Verdict verdict = idleOver(record).atTurnEnd(session);
        assertEquals("HAND_ON", verdict.kind().name(), verdict.text());
        given[0] = record.orders().get(0);
        return verdict.text();
    }

    @Test
    @DisplayName("in a Single session a REFRESH order is handed on as its handOnText followed by what the mode says for a PHASES order, and is in work")
    void inSingleAsAPhasesOrderIs() {
        Order[] refresh = new Order[1];
        Order[] phases = new Order[1];

        String refreshText = handedOn("REFRESH", inSingle("refresh-1"), refresh);
        String phasesText = handedOn("PHASES", inSingle("refresh-2"), phases);

        String refreshTail = refreshText.substring(refresh[0].handOnText().length());
        String phasesTail = phasesText.substring(phases[0].handOnText().length());
        assertAll(
            () -> assertTrue(refreshText.startsWith(refresh[0].handOnText()), refreshText),
            () -> assertTrue(phasesText.startsWith(phases[0].handOnText()), phasesText),
            () -> assertEquals(phasesTail, refreshTail, "the same lines after the order's own text"),
            () -> assertTrue(refreshText.contains(Order.Kind.REFRESH.words("")), "the words of the kind are handed on: " + refreshText));
    }

    @Test
    @DisplayName("in a Team session a REFRESH order is handed on as its handOnText, a newline and the mode's order line for the order's id, as a PHASES order is")
    void inTeamAsAPhasesOrderIs() {
        Order[] refresh = new Order[1];
        Order[] phases = new Order[1];

        String refreshText = handedOn("REFRESH", inTeam("refresh-3"), refresh);
        String phasesText = handedOn("PHASES", inTeam("refresh-4"), phases);

        String refreshTail = refreshText.substring(refresh[0].handOnText().length());
        String phasesTail = phasesText.substring(phases[0].handOnText().length());
        assertAll(
            () -> assertTrue(refreshText.startsWith(refresh[0].handOnText() + "\n"), refreshText),
            () -> assertEquals(Mode.TEAM.orderLine(refresh[0].id()), refreshTail.substring(1), "the mode's order line for the order's id"),
            () -> assertEquals(phasesTail, refreshTail, "the same lines as for a PHASES order"));
    }
}
