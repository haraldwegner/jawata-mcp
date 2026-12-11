package org.jawata.mcp.agent;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.protocol.JsonRpcMessage;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * What a test of the running server arranges so that a pending step is resumed under the run rule (sprint 28i, 1.5 (b2)): the project record
 * offered to the server, and the person's command {@code run} sent for a chat so that the chat's session holds a run. One copy for every
 * server test that needs it; the record and the boundary's supplier come from {@link ResumableRunFixture}.
 */
final class ServerRunFixture {

    /** The ids of the run commands sent, far from the ids the tests give their own requests. */
    private static final AtomicInteger NEXT_ID = new AtomicInteger(9000);

    private ServerRunFixture() {
    }

    /** Offers {@code record} to {@code server}, the supplier the server's {@link TurnBoundary} was built with, so both read the same record. */
    static void offer(AcpServer server, Supplier<ProjectRecord> record) {
        server.offerProjectRecord(record);
    }

    /**
     * Arranges that the chat {@code chat} holds a going run and answers its session: a chat with no run gets one, a paused run is resumed. It
     * sends no command and so starts no turn (since 1.5 C2b the command {@code run} starts a turn by itself); a test whose subject is the
     * command uses {@link #runCommandOn}.
     */
    static PrincipalSession runOn(AcpServer server, String chat) {
        PrincipalSession session = server.sessionById(chat);
        if (session.run() == null) {
            session.startRun();
        } else {
            session.run().resume();
        }
        return session;
    }

    /** Sends the person's command {@code run} for the chat {@code chat} on the person's channel, as the real command, and answers the chat's session. */
    static PrincipalSession runCommandOn(AcpServer server, String chat) {
        server.receive(JsonRpcMessage.request(NEXT_ID.incrementAndGet(), "_jawata/project/command",
            new ObjectMapper().createObjectNode().put("name", "run").put("sessionId", chat)), Channel.HOST);
        return server.sessionById(chat);
    }
}
