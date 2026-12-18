package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import java.util.Set;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** Propose a model from data. Suggestions stay suggestions until somebody accepts them. */
final class InferCommands {

    private InferCommands() {}

    abstract static class Inferring extends Operation {
        @Mixin
        InputOptions in;

        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT",
                description = "A file or inline data; - reads stdin. For data that is the word of a subcommand use --input or --.")
        String input;

        @Option(names = "--name", paramLabel = "NAME", description = "Entity name for records without one (default: from the file name).")
        String name;

        @Option(names = "--rules", paramLabel = "FILE",
                description = "A model, schema or DDL file with rules you state. They win over suggestions and stay marked as declared.")
        String rules;

        ModelSource.Loaded load() {
            var loaded = ModelSource.load(input, in, name, io(), spec, diagnostics);
            return new ModelSource.Loaded(loaded.input(), loaded.schema(),
                    ModelSource.withRules(loaded.model(), rules, in.limits(spec.commandLine()), diagnostics), loaded.only());
        }

        /** Only these parts of the model, and the part tables show. */
        int part(Set<String> parts, String list) {
            var loaded = load();
            ObjectNode result = ModelJson.write(loaded.model());
            result.retain(parts); // without its contract: a part is not a model
            return emit(loaded.input(), result, list, null, Exit.OK);
        }
    }

    @Command(name = "infer", description = "Propose a model: entities, properties, types, relationships and constraints, each with its"
            + " evidence. The result can be given to generate, validate and compare.",
            subcommands = {Entity.class, Relationships.class, Constraints.class},
            footer = {"", "Examples:", "  semantic infer records.txt", "  semantic infer customers.csv | semantic generate sql -",
                    "  semantic infer customers.csv --rules rules.json"})
    static final class Infer extends Inferring {
        @Override
        public Integer call() {
            var loaded = load();
            return emit(loaded.input(), ModelJson.write(loaded.model()), "entities", null, Exit.OK);
        }
    }

    @Command(name = "entity", description = "Propose entities and their properties.",
            footer = {"", "Example:", "  semantic infer entity customers.csv"})
    static final class Entity extends Inferring {
        @Override
        public Integer call() {
            return part(Set.of("name", "sampling", "entities"), "entities");
        }
    }

    @Command(name = "relationships", description = "Propose nesting and references between entities.",
            footer = {"", "Example:", "  semantic infer relationships dataset.json --format table"})
    static final class Relationships extends Inferring {
        @Override
        public Integer call() {
            return part(Set.of("name", "sampling", "relationships"), "relationships");
        }
    }

    @Command(name = "constraints", description = "Suggest nullability, enumerations and candidate keys, apart from declared rules.",
            footer = {"", "Example:", "  semantic infer constraints transactions.csv --format table"})
    static final class Constraints extends Inferring {
        @Override
        public Integer call() {
            return part(Set.of("name", "sampling", "constraints", "inferences"), "inferences");
        }
    }
}
