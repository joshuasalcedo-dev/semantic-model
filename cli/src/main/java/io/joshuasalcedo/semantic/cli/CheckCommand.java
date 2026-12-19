package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import io.joshuasalcedo.semantic.checking.Checker;
import io.joshuasalcedo.semantic.checking.Finding;
import io.joshuasalcedo.semantic.discovery.Discovery;
import io.joshuasalcedo.semantic.model.Diagnostic.Severity;
import java.util.List;
import java.util.Locale;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(name = "check", description = "Say what needs attention before data is used: secrets, copies, gaps, values that do not"
        + " fit, unclear dates and references that lead nowhere. The worst comes first. Values are never shown.",
        footer = {"", "Examples:", "  semantic check customers.csv --format table", "  semantic check exports --fail-on warning"})
final class CheckCommand extends DiscoveryCommands.OverRecords {

    enum FailOn { error, warning, any }

    @Option(names = "--fail-on", paramLabel = "WHAT", description = "Exit with 1 on an error, on a warning or error, or on any finding.")
    FailOn failOn;

    @Override
    public Integer call() {
        Checker checker = new Checker();
        Discovery.Result found = discover(checker);
        unread(checker, found);
        List<Finding> findings = checker.findings(found);
        if (found.collections().values().stream().anyMatch(c -> !c.duplicates().complete())) {
            diagnostics.warning("duplicates-partial", "only the first 500000 records were compared for duplicates", null);
        }
        long errors = count(findings, Severity.ERROR);
        long warnings = count(findings, Severity.WARNING);
        ObjectNode result = summary(found).put("errors", errors).put("warnings", warnings)
                .put("infos", count(findings, Severity.INFO));
        ArrayNode out = result.putArray("findings");
        for (Finding f : findings) {
            ObjectNode node = out.addObject().put("severity", f.severity().name().toLowerCase(Locale.ROOT)).put("code", f.code());
            named(node, f.collection());
            if (f.path() != null) {
                node.put("path", f.path());
            }
            node.put("finding", f.message()).put("count", f.count());
            if (!f.places().isEmpty()) {
                node.set("places", ModelJson.strings(f.places()));
            }
        }
        boolean fail = failOn != null && switch (failOn) {
            case error -> errors > 0;
            case warning -> errors + warnings > 0;
            case any -> !findings.isEmpty();
        };
        return emit(described(), result, "findings", list, fail ? Exit.NEGATIVE : Exit.OK);
    }

    private void unread(Checker checker, Discovery.Result found) {
        if (opened != null && opened.format().format() == InputFormat.TEXT && !opened.format().basis().equals("option")) {
            checker.unread("no-fields", "read as plain text, so only secrets were looked for; if it has columns, say where with"
                    + " --columns or --delimiter", found.sampling().read());
        }
        skipped().forEach((reason, files) -> checker.unread("skipped-files", files + " files were not read: " + reason, files));
        int crossing = diagnostics.count("crossing-value");
        if (crossing > 0) {
            checker.unread("crossing-value", crossing + " records have a value that goes on into the next column; check --columns", crossing);
        }
    }

    private static long count(List<Finding> findings, Severity severity) {
        return findings.stream().filter(f -> f.severity() == severity).count();
    }
}
