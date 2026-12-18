package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.vocabulary.Vocabulary;
import io.joshuasalcedo.semantic.vocabulary.Vocabulary.Owned;
import io.joshuasalcedo.semantic.vocabulary.Vocabulary.Property;
import io.joshuasalcedo.semantic.vocabulary.Vocabulary.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;

/** Look things up in the bundled Schema.org vocabulary. Names and meanings only: it says nothing about business rules. */
@Command(name = "schemaorg", description = "Search the bundled Schema.org vocabulary, offline.",
        subcommands = {SchemaOrgCommands.Search.class, SchemaOrgCommands.Describe.class, SchemaOrgCommands.Properties.class,
                SchemaOrgCommands.PropertyCommand.class, SchemaOrgCommands.Suggest.class, SchemaOrgCommands.MatchCommand.class})
final class SchemaOrgCommands implements Runnable {

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help.")
    boolean help;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "name a subcommand");
    }

    abstract static class Lookup extends Operation {
        private static final Pattern SENTENCE = Pattern.compile("(?<!e\\.g|i\\.e|etc|\\bvs)\\.\\s");
        private static final int SHORT = 200;

        @Mixin
        ListOptions list;

        @Option(names = "--full", description = "Full descriptions instead of their first sentence.")
        boolean full;

        /** Loaded on first use, so that --help stays quick. */
        Vocabulary vocabulary() {
            return Vocabulary.get();
        }

        ObjectNode result() {
            ObjectNode result = object();
            result.putObject("vocabulary").put("name", "Schema.org").put("version", vocabulary().version());
            return result;
        }

        String describe(String text) {
            if (full) {
                return text;
            }
            Matcher end = SENTENCE.matcher(text);
            String first = end.find() ? text.substring(0, end.start() + 1) : text;
            return first.length() <= SHORT ? first : first.substring(0, SHORT - 1) + "…";
        }

        int unknown(String what, String name) {
            ObjectNode result = result().put("found", false)
                    .put("reason", "Schema.org " + vocabulary().version() + " has no " + what + " '" + name + "'");
            ArrayNode similar = result.putArray("similar");
            vocabulary().similar(name, 5).forEach(similar::add);
            return emit(null, result, null, null, Exit.NEGATIVE);
        }

        ObjectNode property(Property p) {
            ObjectNode node = result().put("kind", "property").put("name", p.name()).put("description", describe(p.description()))
                    .put("url", "https://schema.org/" + p.name());
            node.set("expectedTypes", ModelJson.strings(p.ranges()));
            node.set("usedOn", ModelJson.strings(p.domains()));
            if (p.inverse() != null) {
                node.put("inverseOf", p.inverse());
            }
            if (p.supersededBy() != null) {
                node.put("supersededBy", p.supersededBy());
            }
            return node;
        }
    }

    @Command(name = "search", description = "Find types and properties by words in their name or description.",
            footer = {"", "Example:", "  semantic schemaorg search \"invoice\" --limit 5"})
    static final class Search extends Lookup {
        enum Kind { type, property }

        @Parameters(index = "0", arity = "1..*", paramLabel = "WORDS", description = "What to look for.")
        List<String> words;

        @Option(names = "--kind", paramLabel = "KIND", description = "Only type or property.")
        Kind kind;

        @Override
        public Integer call() {
            ObjectNode result = result();
            ArrayNode matches = result.putArray("matches");
            vocabulary().search(String.join(" ", words)).stream().filter(h -> kind == null || h.kind().equals(kind.name()))
                    .forEach(h -> matches.addObject().put("kind", h.kind()).put("name", h.name()).put("score", h.score())
                            .put("description", describe(h.description())).set("reasons", ModelJson.strings(h.reasons())));
            if (!spec.commandLine().getParseResult().hasMatchedOption("--limit")) {
                list.limit = 10; // ranked, so the first few are the answer
            }
            return emit(null, result, "matches", list, Exit.OK);
        }
    }

    @Command(name = "describe", description = "Describe one type or property.",
            footer = {"", "Example:", "  semantic schemaorg describe Invoice"})
    static final class Describe extends Lookup {
        @Parameters(index = "0", paramLabel = "NAME", description = "A type or a property.")
        String name;

        @Override
        public Integer call() {
            Optional<Type> type = vocabulary().type(name);
            Optional<Property> property = vocabulary().property(name);
            if (type.isEmpty() && property.isEmpty()) {
                return unknown("type or property", name);
            }
            // types start upper case and properties lower case, so an exact name decides between the two
            boolean asProperty = property.isPresent() && (type.isEmpty() || property.get().name().equals(name));
            return emit(null, asProperty ? property(property.get()) : type(type.get()), null, null, Exit.OK);
        }

        private ObjectNode type(Type t) {
            ObjectNode node = result().put("kind", "type").put("name", t.name()).put("description", describe(t.description()))
                    .put("url", "https://schema.org/" + t.name());
            node.set("parents", ModelJson.strings(t.parents()));
            node.set("lineage", ModelJson.strings(vocabulary().lineage(t.name())));
            node.set("subtypes", ModelJson.strings(vocabulary().subtypes(t.name())));
            if (!vocabulary().members(t.name()).isEmpty()) {
                node.set("members", ModelJson.strings(vocabulary().members(t.name())));
            }
            List<Owned> all = vocabulary().properties(t.name());
            List<String> own = all.stream().filter(o -> o.from().equals(t.name())).map(o -> o.property().name()).toList();
            node.set("ownProperties", ModelJson.strings(own));
            node.put("inheritedProperties", all.size() - own.size());
            if (t.supersededBy() != null) {
                node.put("supersededBy", t.supersededBy());
            }
            return node;
        }
    }

    @Command(name = "properties", description = "List a type's properties, its own first and then inherited ones.",
            footer = {"", "Examples:", "  semantic schemaorg properties Person --format table",
                    "  semantic schemaorg properties Person --select name,email,birthDate"})
    static final class Properties extends Lookup {
        @Parameters(index = "0", paramLabel = "TYPE", description = "A type.")
        String name;

        @Option(names = "--select", split = ",", paramLabel = "PROPERTY", description = "Only these properties.")
        List<String> select;

        @Option(names = "--own", description = "Leave inherited properties out.")
        boolean own;

        @Override
        public Integer call() {
            Optional<Type> found = vocabulary().type(name);
            if (found.isEmpty()) {
                return unknown("type", name);
            }
            String type = found.get().name();
            ObjectNode result = result().put("type", type);
            ArrayNode properties = result.putArray("properties");
            List<String> missing = new ArrayList<>(select == null ? List.of() : select);
            for (Owned o : vocabulary().properties(type)) {
                String property = o.property().name();
                boolean wanted = select == null || missing.removeIf(property::equalsIgnoreCase);
                if (wanted && (!own || o.from().equals(type))) {
                    ObjectNode node = properties.addObject().put("name", property).put("from", o.from());
                    node.set("expectedTypes", ModelJson.strings(o.property().ranges()));
                    node.put("description", describe(o.property().description()));
                }
            }
            missing.forEach(m -> diagnostics.warning("unknown-property", type + " has no property '" + m + "'", "--select"));
            return emit(null, result, "properties", list, missing.isEmpty() ? Exit.OK : Exit.NEGATIVE);
        }
    }

    @Command(name = "property", description = "Describe one property without naming a type.",
            footer = {"", "Example:", "  semantic schemaorg property paymentDueDate"})
    static final class PropertyCommand extends Lookup {
        @Parameters(index = "0", paramLabel = "NAME", description = "A property.")
        String name;

        @Override
        public Integer call() {
            Optional<Property> property = vocabulary().property(name);
            return property.isEmpty() ? unknown("property", name) : emit(null, property(property.get()), null, null, Exit.OK);
        }
    }

    abstract static class FromInput extends Lookup {
        static final String NOTE = "names and meanings only; none of this changes the model's rules";

        @Mixin
        InputOptions in;

        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT", description = "Data, a schema or a model; - reads stdin.")
        String input;

        @Option(names = "--name", paramLabel = "NAME", description = "Entity name for records without one.")
        String name;

        @Option(names = "--top", paramLabel = "N", defaultValue = "3", description = "Candidates for each (default ${DEFAULT-VALUE}).")
        int top;

        ModelSource.Loaded load() {
            if (top < 1) {
                throw new ParameterException(spec.commandLine(), "--top is 1 or more");
            }
            return ModelSource.load(input, in, name, io(), spec, diagnostics);
        }
    }

    @Command(name = "suggest", description = "Suggest Schema.org properties for each field of an input.",
            footer = {"", "Example:", "  semantic schemaorg suggest customers.csv --format table"})
    static final class Suggest extends FromInput {
        @Override
        public Integer call() {
            var loaded = load();
            ObjectNode result = result();
            ArrayNode suggestions = result.putArray("suggestions");
            for (EntityDefinition e : loaded.model().entities()) {
                for (var p : e.properties()) {
                    var matches = vocabulary().match(p).stream().limit(top).toList();
                    if (matches.isEmpty()) {
                        suggestions.addObject().put("entity", e.name()).put("property", p.name()).putNull("schemaProperty");
                    }
                    matches.forEach(m -> suggestions.addObject().put("entity", e.name()).put("property", p.name())
                            .put("schemaProperty", m.schemaProperty()).put("score", m.score()).set("reasons", ModelJson.strings(m.reasons())));
                }
            }
            result.put("note", NOTE);
            return emit(loaded.input(), result, "suggestions", list, Exit.OK);
        }
    }

    @Command(name = "match", description = "Rank Schema.org types for each entity of a model or an input.",
            footer = {"", "Example:", "  semantic schemaorg match model.json"})
    static final class MatchCommand extends FromInput {
        @Override
        public Integer call() {
            var loaded = load();
            ObjectNode result = result();
            ArrayNode matches = result.putArray("matches");
            for (EntityDefinition e : loaded.model().entities()) {
                vocabulary().match(e).stream().limit(top).forEach(m -> {
                    ObjectNode node = matches.addObject().put("entity", e.name()).put("type", m.type()).put("score", m.score());
                    node.set("reasons", ModelJson.strings(m.reasons()));
                    node.put("description", describe(m.description()));
                    ArrayNode properties = node.putArray("properties");
                    m.properties().forEach(p -> properties.addObject().put("property", p.property()).put("schemaProperty", p.schemaProperty()));
                });
            }
            result.put("note", NOTE);
            return emit(loaded.input(), result, "matches", list, Exit.OK);
        }
    }
}
