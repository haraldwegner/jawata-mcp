package org.jawata.mcp.execution;

/** What Codex's program says over ACP: nothing the neutral adapter does not already answer. */
final class CodexAcpAdapter implements AcpAdapter {

    @Override
    public String brain() {
        return "codex";
    }

    /** The studio installs no hook for Codex's program, so none judges its calls. */
    @Override
    public boolean carriesHookGuard() {
        return false;
    }

    /** Whatever the seat, Codex's hire runs in the CLI's read-only sandbox, and the dialect passes no read-only flag of its own. */
    @Override
    public Writes writesOf(boolean editsFiles, boolean planMode, java.util.List<String> readers) {
        return new Writes(false, false, java.util.List.of(), "read-only");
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
