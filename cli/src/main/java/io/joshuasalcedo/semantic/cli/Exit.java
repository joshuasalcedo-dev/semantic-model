package io.joshuasalcedo.semantic.cli;

/** Exit codes, the same for every command. Documented in README.md and tool.yaml. */
final class Exit {

    static final int OK = 0;
    /** The command worked and its answer is no: invalid, not found, not parseable, a difference that was asked about. */
    static final int NEGATIVE = 1;
    /** The command line is wrong. */
    static final int USAGE = 2;
    /** The input is missing, unreadable, malformed or over a limit. */
    static final int INPUT = 3;
    /** The result could not be written. */
    static final int OUTPUT = 4;
    /** A defect in this tool. */
    static final int INTERNAL = 70;

    private Exit() {}
}
