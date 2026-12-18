package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import io.joshuasalcedo.semantic.generation.Acceptance;
import io.joshuasalcedo.semantic.generation.Artifact;
import io.joshuasalcedo.semantic.generation.JavaGenerator;
import io.joshuasalcedo.semantic.generation.JsonSchemaGenerator;
import io.joshuasalcedo.semantic.generation.MermaidGenerator;
import io.joshuasalcedo.semantic.generation.SqlGenerator;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.List;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;

/** Write source for review. Nothing generated is ever run, and no database is ever touched. */
@Command(name = "generate", description = "Generate SQL, Java, JSON Schema, OpenAPI, a Mermaid diagram or a model, for review.",
        subcommands = {GenerateCommands.Sql.class, GenerateCommands.Java.class, GenerateCommands.JsonSchema.class,
                GenerateCommands.OpenApi.class, GenerateCommands.Mermaid.class, GenerateCommands.Model.class})
final class GenerateCommands implements Runnable {

    enum Level { low, medium, high }

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help.")
    boolean help;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "name what to generate");
    }

    abstract static class Generating extends Operation {
        @Mixin
        InputOptions in;

        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT", description = "A model, a schema or data; - reads stdin.")
        String input;

        @Option(names = "--name", paramLabel = "NAME", description = "Entity name for records without one (default: from the file name).")
        String name;

        @Option(names = "--rules", paramLabel = "FILE", description = "A model, schema or DDL file with rules you state.")
        String rules;

        @Option(names = "--accept-suggestions", paramLabel = "LEVEL",
                description = "Turn suggestions of at least this confidence (low, medium, high) into rules. Without it they are comments.")
        Level accept;

        @Option(names = "--envelope", description = "Write JSON with the source, its assumptions and its warnings, instead of the bare source.")
        boolean envelope;

        final List<String> assumptions = new ArrayList<>();

        @Override
        public Integer call() {
            var loaded = ModelSource.load(input, in, name, io(), spec, diagnostics);
            SemanticModel model = ModelSource.withRules(loaded.model(), rules, in.limits(spec.commandLine()), diagnostics);
            if (model.entities().isEmpty()) {
                report(diagnostics.all());
                throw new InputException("no-entities", "there is nothing to generate from: the input has no records or entities");
            }
            if (model.entities().stream().anyMatch(e -> e.basis() == Basis.INFERRED)) {
                assumptions.add("entities and types were inferred from " + (model.sampling() == null ? "a sample"
                        : model.sampling().analyzed() + " records"));
            }
            return write(loaded, accept == null ? model : Acceptance.accept(model, accept.name(), assumptions));
        }

        abstract int write(ModelSource.Loaded loaded, SemanticModel model);

        /** Source goes out only when it is whole: with errors there is none, and the exit code says so. */
        int finish(ModelSource.Loaded loaded, Artifact artifact, ObjectNode document) {
            artifact.problems().forEach(diagnostics::add);
            boolean failed = diagnostics.all().stream().anyMatch(d -> d.severity() == Diagnostic.Severity.ERROR);
            int exit = failed ? Exit.NEGATIVE : Exit.OK;
            if (envelope) {
                ObjectNode result = object().put("kind", artifact.kind()).put("dialect", artifact.dialect()).put("generated", !failed);
                if (!failed && document != null) {
                    result.set("document", document);
                } else if (!failed) {
                    result.put("source", artifact.content());
                }
                ArrayNode list = result.putArray("assumptions");
                artifact.assumptions().forEach(list::add);
                return emit(loaded.input(), result, null, null, exit);
            }
            if (!failed) {
                Renderer.write(document == null ? artifact.content() : output.format == OutputOptions.Format.yaml
                        ? Renderer.yaml(document) : Renderer.json(document, output.pretty), output, io());
            }
            if (!output.quiet) {
                artifact.assumptions().forEach(a -> io().err().println("assumption: " + a));
            }
            report(diagnostics.all());
            return exit;
        }
    }

    @Command(name = "sql", description = "A PostgreSQL schema proposal: CREATE TABLE and foreign keys. Not a migration.",
            footer = {"", "Examples:", "  semantic generate sql customers.csv",
                    "  semantic generate sql orders.json --surrogate-keys --accept-suggestions medium"})
    static final class Sql extends Generating {
        @Option(names = "--surrogate-keys", description = "Give a table without a declared key a generated id.")
        boolean surrogateKeys;

        @Override
        int write(ModelSource.Loaded loaded, SemanticModel model) {
            return finish(loaded, SqlGenerator.generate(model, surrogateKeys, assumptions), null);
        }
    }

    @Command(name = "java", description = "Java records, one per entity, in one source file.",
            footer = {"", "Example:", "  semantic generate java records.json --package com.example.model"})
    static final class Java extends Generating {
        @Option(names = "--package", paramLabel = "NAME", description = "The package of the file.")
        String packageName;

        @Override
        int write(ModelSource.Loaded loaded, SemanticModel model) {
            if (packageName != null && !java.util.Arrays.stream(packageName.split("\\.", -1))
                    .allMatch(p -> Names.isIdentifier(p) && Names.java(p).equals(p))) {
                throw new ParameterException(spec.commandLine(), "'" + packageName + "' is not a Java package name");
            }
            return finish(loaded, JavaGenerator.generate(model, packageName, assumptions), null);
        }
    }

    @Command(name = "json-schema", description = "A JSON Schema (2020-12).",
            footer = {"", "Example:", "  semantic generate json-schema customers.csv --pretty"})
    static final class JsonSchema extends Generating {
        @Override
        int write(ModelSource.Loaded loaded, SemanticModel model) {
            var document = JsonSchemaGenerator.jsonSchema(model, assumptions);
            return finish(loaded, document.artifact(), document.json());
        }
    }

    @Command(name = "openapi", description = "An OpenAPI 3.1 document with the entities as component schemas.",
            footer = {"", "Example:", "  semantic generate openapi model.json --format yaml"})
    static final class OpenApi extends Generating {
        @Override
        int write(ModelSource.Loaded loaded, SemanticModel model) {
            var document = JsonSchemaGenerator.openApi(model, assumptions);
            return finish(loaded, document.artifact(), document.json());
        }
    }

    @Command(name = "mermaid", description = "A Mermaid entity relationship diagram. Dotted lines are suggestions.",
            footer = {"", "Example:", "  semantic generate mermaid database.sql"})
    static final class Mermaid extends Generating {
        @Override
        int write(ModelSource.Loaded loaded, SemanticModel model) {
            return finish(loaded, MermaidGenerator.generate(model, assumptions), null);
        }
    }

    @Command(name = "model", description = "The model itself, ready to edit and to give to other commands.",
            footer = {"", "Example:", "  semantic generate model records.jsonl --pretty --output model.json"})
    static final class Model extends Generating {
        @Override
        int write(ModelSource.Loaded loaded, SemanticModel model) {
            return finish(loaded, new Artifact("model", SemanticModel.CONTRACT, null, assumptions, List.of()), ModelJson.write(model));
        }
    }
}
