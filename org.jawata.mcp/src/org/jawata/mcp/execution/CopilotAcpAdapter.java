package org.jawata.mcp.execution;

/** What Copilot's program says over ACP: nothing the neutral adapter does not already answer. */
final class CopilotAcpAdapter implements AcpAdapter {

    @Override
    public String brain() {
        return "copilot";
    }

    /** The studio installs no hook for Copilot's program, so none judges its calls. */
    @Override
    public boolean carriesHookGuard() {
        return false;
    }

    /**
     * Copilot's program takes no session option that leaves out the instruction files it loads for a person (AGENTS.md and related
     * files); its own start has a switch for it. Read from the help of GitHub Copilot CLI 1.0.121 on 2026-12-14: "--no-custom-instructions
     * Disable loading of custom instructions from AGENTS.md and related files", listed also when the program is asked for its help
     * together with {@code --acp}. What it saves a hire is not measured (D13 item 3).
     */
    @Override
    public java.util.List<String> hireSwitches() {
        return java.util.List.of("--no-custom-instructions");
    }

    /** Whatever the seat, Copilot's hire is started read-only: its dialect is built with the read-only default. */
    @Override
    public Writes writesOf(boolean editsFiles, boolean planMode, java.util.List<String> readers) {
        return new Writes(true, false, java.util.List.of(), "");
    }

    /**
     * The CLI's own headless default denial is what refuses a write: measured 6 of 6 with this hire's {@code --deny-tool} flags and 3 of 3
     * without them. The flags state the intent and do not create the bound, and the answer says so.
     */
    @Override
    public WriteContainment writeContainment(AcpAdapter.Writes writes) {
        if (writes.readOnly()) {
            return WriteContainment.mechanism("the CLI's own headless default denial of write"
                + " (measured: permission_denied in 6 of 6 runs, and in a control with and"
                + " without this hire's --deny-tool flags neither wrote — so the flags state the"
                + " intent rather than create the bound)");
        }
        return WriteContainment.none("--deny-tool is not passed, by explicit request; the CLI's"
            + " headless default denied the write in the measured control run without the flags,"
            + " which this hire does not rely on");
    }
}
