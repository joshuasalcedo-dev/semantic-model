package io.joshuasalcedo.semantic.cli;

import java.util.List;
import picocli.CommandLine.Option;

/** How much of a result's main list is written. */
final class ListOptions {

    @Option(names = "--limit", paramLabel = "N", defaultValue = "100",
            description = "Items to return at most (default ${DEFAULT-VALUE}). The result says how many there were.")
    int limit;

    @Option(names = "--fields", split = ",", paramLabel = "NAME", description = "Only these fields of each item.")
    List<String> fields;
}
