package io.joshuasalcedo.semantic.cli;

import java.nio.file.Path;
import picocli.CommandLine.Option;

/** How a result is written. */
final class OutputOptions {

    enum Format { json, yaml, table, text }

    @Option(names = "--format", paramLabel = "FORMAT", description = "json (default), yaml, table or text.")
    Format format;

    @Option(names = {"-o", "--output"}, paramLabel = "FILE", description = "Write the result to a file instead of stdout.")
    Path file;

    @Option(names = "--force", description = "Let --output replace an existing file.")
    boolean force;

    @Option(names = "--pretty", description = "Indent JSON.")
    boolean pretty;

    @Option(names = "--quiet", description = "Write no diagnostics to stderr. They stay in the result.")
    boolean quiet;

    @Option(names = "--no-color", description = "Never colour a table, even on a terminal.")
    boolean noColor;
}
