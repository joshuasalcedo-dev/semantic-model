package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.adapters.Schemas;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.validation.ModelValidator;
import io.joshuasalcedo.semantic.validation.RecordValidator;
import java.util.List;
import java.util.Locale;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;

@Command(name = "validate", description = "Check a value, a model, records or a schema. Exits with 1 when something is invalid.",
        subcommands = {ValueCommands.ValidateValue.class, ValidateCommands.Model.class, ValidateCommands.Record.class,
                ValidateCommands.Schema.class})
final class ValidateCommands implements Runnable {

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help.")
    boolean help;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "name what to validate");
    }

    /** A model file and a schema are checked the same way, once read. */
    abstract static class Structure extends Operation {
        @Mixin
        InputOptions in;

        @Mixin
        ListOptions list;

        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT", description = "The file; - reads stdin.")
        String input;

        int check(List<InputFormat> accepted, String what) {
            var opened = in.open(input, false, io(), spec, diagnostics);
            InputFormat format = opened.format().format();
            if (!accepted.contains(format)) {
                throw new InputException("not-a-" + what, "this looks like " + format.id() + "; pass --input-format if it is "
                        + String.join(" or ", accepted.stream().map(InputFormat::id).toList()));
            }
            SemanticModel model;
            try (Input source = opened.input()) {
                model = Schemas.read(source, format, "Model", in.limits(spec.commandLine()), diagnostics);
            }
            boolean empty = diagnostics.count("no-entities") > 0; // already said while reading
            ModelValidator.validate(model).stream().filter(f -> !empty || !f.code().equals("no-entities")).forEach(diagnostics::add);
            List<Diagnostic> problems = diagnostics.all().stream().filter(d -> d.severity() != Diagnostic.Severity.INFO).toList();
            long errors = problems.stream().filter(d -> d.severity() == Diagnostic.Severity.ERROR).count();
            ObjectNode result = object().put("valid", errors == 0).put("errors", errors).put("warnings", problems.size() - errors)
                    .put("entities", model.entities().size()).put("relationships", model.relationships().size())
                    .put("constraints", model.constraints().size());
            ArrayNode findings = result.putArray("problems");
            problems.forEach(d -> findings.addObject().put("severity", d.severity().name().toLowerCase(Locale.ROOT))
                    .put("code", d.code()).put("at", d.location()).put("message", d.message()));
            return emit(describe(opened), result, "problems", list, errors == 0 ? Exit.OK : Exit.NEGATIVE);
        }
    }

    @Command(name = "model", description = "Check that a model file is consistent with itself.",
            footer = {"", "Example:", "  semantic validate model model.json"})
    static final class Model extends Structure {
        @Override
        public Integer call() {
            return check(List.of(InputFormat.MODEL), "model");
        }
    }

    @Command(name = "schema", description = "Check SQL DDL, a JSON Schema or an OpenAPI document: names, keys and references.",
            footer = {"", "Example:", "  semantic validate schema database.sql"})
    static final class Schema extends Structure {
        @Override
        public Integer call() {
            return check(List.of(InputFormat.SQL, InputFormat.JSON_SCHEMA, InputFormat.OPENAPI), "schema");
        }
    }

    @Command(name = "record", description = "Check records against a model's types and declared rules.",
            footer = {"", "stdin holds the records; the model is always a file.", "", "Examples:",
                    "  semantic validate record customer.json --model model.json",
                    "  semantic validate record - --model database.sql --entity Customer < customers.csv"})
    static final class Record extends Operation {
        @Mixin
        InputOptions in;

        @Mixin
        ListOptions list;

        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT", description = "The records; - reads stdin.")
        String input;

        @Option(names = "--model", required = true, paramLabel = "FILE", description = "A model, SQL DDL, JSON Schema or OpenAPI file.")
        String model;

        @Option(names = "--entity", paramLabel = "NAME", description = "Which entity the records are.")
        String entity;

        @Option(names = "--strict", description = "A field the model does not have is a violation.")
        boolean strict;

        @Override
        public Integer call() {
            if (model.equals("-")) {
                throw new ParameterException(spec.commandLine(), "stdin holds the records; --model is a file");
            }
            RecordValidator validator = new RecordValidator(rules(), entity, strict);
            var opened = in.open(input, false, io(), spec, diagnostics);
            long most = in.sample == null ? in.maxRecords : Math.min(in.sample, in.maxRecords);
            boolean[] stopped = new boolean[1];
            try (Input source = opened.input()) {
                Readers.read(source, opened.format(), in.readers(spec.commandLine()), diagnostics, (collection, record, line) -> {
                    if (validator.records() >= most) {
                        stopped[0] = true;
                        return false;
                    }
                    validator.accept(collection, record, line);
                    return true;
                });
            }
            validator.finish();
            validator.unchecked().forEach(u -> diagnostics.warning("rule-not-checked", "a CHECK expression is not evaluated", u));
            if (stopped[0]) {
                diagnostics.warning("truncated", "later records were not checked", null);
            }
            long malformed = diagnostics.count("malformed-record");
            if (validator.records() == 0) {
                throw new InputException("empty", malformed > 0 ? "none of the records could be read" : "the input has no records");
            }
            long total = validator.counts().values().stream().mapToLong(Long::longValue).sum();
            ObjectNode result = object().put("valid", total + malformed == 0).put("records", validator.records())
                    .put("invalidRecords", validator.invalid()).put("malformed", malformed)
                    .put("complete", !stopped[0] && !opened.input().truncated()).put("total", total);
            ObjectNode counts = result.putObject("counts");
            validator.counts().forEach(counts::put);
            ArrayNode violations = result.putArray("violations");
            validator.violations().forEach(v -> {
                ObjectNode node = violations.addObject().put("record", v.record());
                if (v.line() > 0) {
                    node.put("line", v.line());
                }
                node.put("code", v.code()).put("entity", v.entity()).put("path", v.path()).put("message", v.message());
            });
            return emit(describe(opened), result, "violations", list, total + malformed == 0 ? Exit.OK : Exit.NEGATIVE);
        }

        private SemanticModel rules() {
            SemanticModel rules = ModelSource.readSchema(model, "Model", in.limits(spec.commandLine()), diagnostics);
            ModelValidator.validate(rules).forEach(diagnostics::add);
            if (diagnostics.all().stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR)) {
                report(diagnostics.all());
                throw new InputException("invalid-model", "the model has errors; see: semantic validate model");
            }
            return rules;
        }
    }
}
