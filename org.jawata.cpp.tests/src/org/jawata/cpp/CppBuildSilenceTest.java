package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

class CppBuildSilenceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration BOUND = Duration.ofSeconds(2);

    private static Path unitOf(SampleCopy copy, String relative) {
        return copy.root().resolve(relative).toAbsolutePath().normalize();
    }

    private static ClangdSession sessionOn(ClangdStubFolder stub, SampleCopy copy) {
        ClangdInstall install = ClangdInstall.find(stub.pathValue()).install();
        return ClangdSession.start(install, copy.root(), copy.root().resolve("build"));
    }

    private static void awaitCount(ClangdStubFolder stub, String method, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (Collections.frequency(stub.received(), method) < count && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
    }

    @Test
    void aUnitAnotherOpenerHoldsOpenIsStillAnsweredWithItsOwnDiagnostics() throws Exception {
        for (int round = 0; round < 20; round++) {
            ClangdStubFolder stub = ClangdStubFolder.publishing("clangd version 23.1.8");
            SampleCopy copy = SampleCopy.fresh();
            copy.writeCompileDatabase();
            ClangdSession session = sessionOn(stub, copy);
            try {
                Path circle = unitOf(copy, "src/circle.cpp");
                String uri = circle.toUri().toString();
                CountDownLatch published = new CountDownLatch(1);
                session.addNotificationListener(message -> {
                    if ("textDocument/publishDiagnostics".equals(message.path("method").asText())
                        && uri.equals(message.path("params").path("uri").asText())) {
                        published.countDown();
                    }
                });
                ObjectNode textDocument = MAPPER.createObjectNode();
                textDocument.put("uri", uri);
                textDocument.put("languageId", "cpp");
                textDocument.put("version", 1);
                textDocument.put("text", Files.readString(circle));
                ObjectNode params = MAPPER.createObjectNode();
                params.set("textDocument", textDocument);
                session.notify("textDocument/didOpen", params);
                assertTrue(published.await(5, TimeUnit.SECONDS), "the other opener's version 1 was not published");
                CppBuild build = new CppBuild(session, new IncludeGraph(), BOUND);
                List<CppBuild.Problem> problems = build.check(List.of(circle)).problems().get(circle);
                assertTrue(problems.isEmpty(), "expected the unit's own empty answer in round " + round + ", got " + problems);
            } finally {
                session.close();
                copy.delete();
            }
        }
    }

    @Test
    void aSilentStubStillGivesOneErrorForTheUnitWithTheBoundInTheSentence() throws Exception {
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 23.1.8");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdSession session = sessionOn(stub, copy);
        try {
            Path square = unitOf(copy, "src/square.cpp");
            List<CppBuild.Problem> problems = new CppBuild(session, new IncludeGraph(), BOUND)
                .check(List.of(square)).problems().get(square);
            assertEquals(1, problems.size());
            assertEquals("clangd gave no answer for " + square + " within 2 s.", problems.get(0).message());
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void eachUnitNobodyHoldsIsOpenedOnceAndClosedAfterItsAnswer() throws Exception {
        ClangdStubFolder stub = ClangdStubFolder.publishing("clangd version 23.1.8");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdSession session = sessionOn(stub, copy);
        try {
            Path circle = unitOf(copy, "src/circle.cpp");
            Path square = unitOf(copy, "src/square.cpp");
            new CppBuild(session, new IncludeGraph(), BOUND).check(List.of(circle, square));
            awaitCount(stub, "textDocument/didClose", 4);
            assertEquals(1, Collections.frequency(stub.receivedUris(), circle.toUri().toString()));
            assertEquals(1, Collections.frequency(stub.receivedUris(), square.toUri().toString()));
            assertEquals(2, Collections.frequency(stub.received(), "textDocument/didOpen"));
            assertEquals(4, Collections.frequency(stub.received(), "textDocument/didClose"));
        } finally {
            session.close();
            copy.delete();
        }
    }

    @Test
    void noDidOpenThatCppBuildSendsCarriesVersionOne() throws Exception {
        ClangdStubFolder stub = ClangdStubFolder.publishing("clangd version 23.1.8");
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        ClangdSession session = sessionOn(stub, copy);
        try {
            Path circle = unitOf(copy, "src/circle.cpp");
            Path square = unitOf(copy, "src/square.cpp");
            new CppBuild(session, new IncludeGraph(), BOUND).check(List.of(circle, square));
            awaitCount(stub, "textDocument/didClose", 2);
            List<String> versions = stub.receivedVersions();
            assertEquals(2, versions.size());
            assertFalse(versions.contains("1"), "a didOpen carried version 1: " + versions);
        } finally {
            session.close();
            copy.delete();
        }
    }
}
