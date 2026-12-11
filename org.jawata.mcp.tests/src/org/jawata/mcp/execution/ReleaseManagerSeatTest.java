package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.learn.ReleaseOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i 1.9 (a), I6a1: the release manager is a worker seat under main whose hire the person's release order alone decides, whatever the mode.
 * The rule is keyed on the seat's name, so a seat file that gives the seat another parent cannot dodge it.
 */
class ReleaseManagerSeatTest {

    private static final Set<String> CODE_CHANGING = Set.of("rename_symbol", "extract");

    @TempDir
    Path folder;

    private static ReleaseOrder order(ReleaseOrder.State state) {
        return new ReleaseOrder("", Instant.parse("2026-12-11T10:00:00Z"), ReleaseOrder.How.TYPED_WORD, state);
    }

    private static Optional<String> viaTheGrant(String key, String seat, Optional<ReleaseOrder> held) {
        return PrincipalGrant.refuseHire(key, seat, Optional.of(SeatTree.Role.WORKER), held);
    }

    @Test
    @DisplayName("the signed tree and a tree from a seat file folder both give release-manager the parent main and the role worker; a seat file may change the parent, and the order rule still decides by name")
    void theSeatIsInBothRoutesAndTheRuleIsByName() throws IOException {
        Files.writeString(folder.resolve("architect.md"), "---\nname: architect\ntools: [inspect]\n---\nbody\n");
        SeatTree standard = SeatTree.standard();
        SeatTree fromFiles = SeatTree.in(folder, CODE_CHANGING).tree();

        assertAll(
            () -> assertEquals(Optional.of("main"), standard.parentOf("release-manager")),
            () -> assertEquals(Optional.of(SeatTree.Role.WORKER), standard.roleOf("release-manager")),
            () -> assertEquals(Optional.of("main"), fromFiles.parentOf("release-manager")),
            () -> assertEquals(Optional.of(SeatTree.Role.WORKER), fromFiles.roleOf("release-manager")),
            () -> assertTrue(standard.mayHire("main", "release-manager")),
            () -> assertFalse(standard.mayHire("pm", "release-manager")));

        Files.writeString(folder.resolve("release-manager.md"), "---\nname: release-manager\nparent: pm\n---\nbody\n");
        SeatTree moved = SeatTree.in(folder, CODE_CHANGING).tree();
        assertAll(
            () -> assertEquals(Optional.of("pm"), moved.parentOf("release-manager"), "a seat file changes the parent"),
            () -> assertTrue(ReleaseManagerSeat.refuseHire(Optional.empty()).isPresent(), "the order rule still decides by the seat's name"),
            () -> assertTrue(ReleaseManagerSeat.refuseHire(Optional.of(order(ReleaseOrder.State.USED))).isPresent()));
    }

    @Test
    @DisplayName("no order held: the hire is refused, the reason says a release order is needed, that none is held, and how the person gives one")
    void noOrderHeldRefusesAndSaysSo() {
        String reason = ReleaseManagerSeat.refuseHire(Optional.empty()).orElse("");

        assertAll(
            () -> assertTrue(reason.contains("a release order is needed"), reason),
            () -> assertTrue(reason.contains("none is held"), reason),
            () -> assertTrue(reason.contains("release word"), reason),
            () -> assertTrue(reason.contains("release view"), reason));
    }

    @Test
    @DisplayName("a USED order and an ENDED order each refuse the hire and the reason names the state")
    void aUsedOrAnEndedOrderRefusesAndNamesTheState() {
        String used = ReleaseManagerSeat.refuseHire(Optional.of(order(ReleaseOrder.State.USED))).orElse("");
        String ended = ReleaseManagerSeat.refuseHire(Optional.of(order(ReleaseOrder.State.ENDED))).orElse("");

        assertAll(
            () -> assertTrue(used.contains("a release order is needed") && used.contains("USED"), used),
            () -> assertFalse(used.contains("ENDED"), used),
            () -> assertTrue(ended.contains("a release order is needed") && ended.contains("ENDED"), ended),
            () -> assertFalse(ended.contains("USED"), ended),
            () -> assertTrue(used.contains("release word") && ended.contains("release view"), used + " / " + ended));
    }

    @Test
    @DisplayName("an OPEN order allows the hire")
    void anOpenOrderAllowsTheHire() {
        assertEquals(Optional.empty(), ReleaseManagerSeat.refuseHire(Optional.of(order(ReleaseOrder.State.OPEN))));
    }

    @Test
    @DisplayName("the parent rule stays the tree's own: the pm and a worker are refused the seat even with an open order, main is not")
    void theParentRuleIsTheTrees() {
        Hirer hirer = new Hirer(SeatTree.standard(), Map.of(), Set.of());

        assertAll(
            () -> assertTrue(hirer.refuseKnown("pm", "release-manager").orElse("").contains("its hirer is main")),
            () -> assertTrue(hirer.refuseKnown("developer", "release-manager").isPresent()),
            () -> assertEquals(Optional.empty(), hirer.refuseKnown("main", "release-manager")));
    }

    @Test
    @DisplayName("in Team and in Single the grant answers the order's answer for the release-manager; another worker seat stays refused in Single and allowed in Team")
    void theModeDoesNotDecideTheReleaseManager() {
        String key = "principal-i6a1-release-manager-test";
        Optional<ReleaseOrder> open = Optional.of(order(ReleaseOrder.State.OPEN));
        Optional<ReleaseOrder> none = Optional.empty();
        try {
            for (Mode mode : Mode.values()) {
                PrincipalGrant.set(key, mode);
                assertAll(mode.name(),
                    () -> assertEquals(ReleaseManagerSeat.refuseHire(none), viaTheGrant(key, ReleaseManagerSeat.NAME, none)),
                    () -> assertTrue(viaTheGrant(key, ReleaseManagerSeat.NAME, none).isPresent()),
                    () -> assertEquals(Optional.empty(), viaTheGrant(key, ReleaseManagerSeat.NAME, open)));
            }
            PrincipalGrant.set(key, Mode.SINGLE);
            assertAll(
                () -> assertEquals(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.WORKER)), viaTheGrant(key, "developer", open)),
                () -> assertTrue(viaTheGrant(key, "developer", open).orElse("").contains("autocontinue is off"), "another worker seat is still refused in Single"));
            PrincipalGrant.set(key, Mode.TEAM);
            assertAll(
                () -> assertEquals(Optional.empty(), viaTheGrant(key, "developer", none), "another worker seat is still allowed in Team"));
            assertEquals(Optional.empty(), PrincipalGrant.refuseHire("principal-i6a1-nobody", ReleaseManagerSeat.NAME, Optional.of(SeatTree.Role.WORKER), open),
                "a key no chat registered is refused nothing by the mode, and an open order allows");
        } finally {
            PrincipalGrant.remove(key);
        }
    }
}
