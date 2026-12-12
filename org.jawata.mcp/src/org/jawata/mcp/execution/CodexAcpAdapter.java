package org.jawata.mcp.execution;

/** What Codex's program says over ACP: nothing the neutral adapter does not already answer. */
final class CodexAcpAdapter implements AcpAdapter {

    @Override
    public String brain() {
        return "codex";
    }

    /** The CLI's own sandbox, observed rejecting an attempted apply_patch — a mechanism while read-only. */
    @Override
    public WriteContainment writeContainment(AcpAdapter.Writes writes) {
        if ("read-only".equals(writes.sandbox())) {
            return WriteContainment.mechanism("--sandbox read-only: the CLI's own sandbox, observed"
                + " rejecting an attempted apply_patch");
        }
        return WriteContainment.none("--sandbox " + writes.sandbox() + " permits writes, by explicit request");
    }
}
