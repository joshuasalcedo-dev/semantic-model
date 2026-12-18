package io.joshuasalcedo.semantic.cli;

import java.io.InputStream;
import java.io.PrintStream;

/**
 * Where a command reads and writes. The shell and the tests hand in their own.
 *
 * @param terminal whether a person is at the other end of both stdin and stdout
 * @param color    whether stdout may be coloured
 */
public record Io(InputStream in, PrintStream out, PrintStream err, boolean terminal, boolean color) {}
