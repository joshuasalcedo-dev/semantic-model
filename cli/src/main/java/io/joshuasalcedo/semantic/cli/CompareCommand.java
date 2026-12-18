package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.comparison.Change;
import io.joshuasalcedo.semantic.comparison.ModelComparison;
import io.joshuasalcedo.semantic.comparison.RecordComparison;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;

@Command(name = "compare", aliases = "diff", description = "Compare two models, schemas, data sets or records, and say what could break.",
        footer = {"", "One of the two may be - for stdin. Input options apply to both.", "", "Examples:",
                "  semantic compare before.json after.json", "  semantic diff schema-v1.sql schema-v2.sql --format table --fail-on breaking"})
final class CompareCommand extends Operation {

    enum FailOn { breaking, any }

    @Mixin
    InputOptions in;

    @Mixin
    ListOptions list;

    @Parameters(index = "0", paramLabel = "BEFORE", description = "The earlier one.")
    String before;

    @Parameters(index = "1", paramLabel = "AFTER", description = "The later one.")
    String after;

    @Option(names = "--fail-on", paramLabel = "WHAT", description = "Exit with 1 on breaking changes, or on any confirmed change.")
    FailOn failOn;

    @Option(names = "--show-values", description = "Show sensitive values when comparing two records.")
    boolean showValues;

    @Override
    public Integer call() {
        if (before.equals("-") && after.equals("-")) {
            throw new ParameterException(spec.commandLine(), "only one of the two can be stdin");
        }
        if (in.named != null) {
            throw new ParameterException(spec.commandLine(), "compare takes its two inputs as arguments, not with --input");
        }
        // one name for both, or two files with different names would look like two entities
        var a = ModelSource.load(before, in, "Record", io(), spec, diagnostics);
        var b = ModelSource.load(after, in, "Record", io(), spec, diagnostics);
        List<Change> changes = new ArrayList<>();
        String kind;
        if (a.only() != null && b.only() != null) {
            kind = "record";
            changes.addAll(RecordComparison.compare(a.only(), b.only(), showValues));
        } else {
            boolean schemas = a.schema() && b.schema();
            kind = schemas ? "schema" : "data";
            changes.addAll(ModelComparison.compare(a.model(), b.model()));
            changes.addAll(ModelComparison.drift(a.model(), b.model()));
            values(a.model(), b.model(), changes);
            if (!schemas) {
                diagnostics.info("sampled", "at least one side was inferred from data, so a difference may be one of samples");
            }
        }
        long breaking = changes.stream().filter(c -> c.compatibility().equals("breaking")).count();
        long confirmed = changes.stream().filter(c -> c.certainty().equals("confirmed")).count();
        ObjectNode result = object().put("comparing", kind).put("identical", changes.isEmpty()).put("confirmed", confirmed)
                .put("speculative", changes.size() - confirmed).put("breaking", breaking);
        ArrayNode out = result.putArray("changes");
        changes.forEach(c -> out.addObject().put("kind", c.kind()).put("path", c.path()).put("before", c.before()).put("after", c.after())
                .put("certainty", c.certainty()).put("compatibility", c.compatibility()).put("reason", c.reason()));
        ObjectNode input = object();
        input.set("before", a.input());
        input.set("after", b.input());
        boolean fail = failOn == FailOn.breaking && breaking > 0 || failOn == FailOn.any && confirmed > 0;
        return emit(input, result, "changes", list, fail ? Exit.NEGATIVE : Exit.OK);
    }

    /** Two plain texts have no model; the kinds of values in them can still be compared. */
    private static void values(SemanticModel a, SemanticModel b, List<Change> changes) {
        Map<String, long[]> counts = new LinkedHashMap<>();
        a.values().forEach(v -> counts.computeIfAbsent(v.type().id(), k -> new long[2])[0] = v.occurrences());
        b.values().forEach(v -> counts.computeIfAbsent(v.type().id(), k -> new long[2])[1] = v.occurrences());
        counts.forEach((type, n) -> {
            if (n[0] != n[1]) {
                changes.add(new Change("value-count-changed", type, String.valueOf(n[0]), String.valueOf(n[1]), "confirmed",
                        "review", "how often the text has one"));
            }
        });
    }
}
