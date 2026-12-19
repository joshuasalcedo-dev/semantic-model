package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.discovery.Discovery;
import io.joshuasalcedo.semantic.discovery.Observer;
import io.joshuasalcedo.semantic.discovery.VariableFinder;
import io.joshuasalcedo.semantic.discovery.VariableFinder.Part;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.VariableDefinition;
import io.joshuasalcedo.semantic.profiling.CollectionProfile;
import io.joshuasalcedo.semantic.profiling.Collections;
import io.joshuasalcedo.semantic.profiling.Duplicates;
import io.joshuasalcedo.semantic.profiling.PathNode;
import java.util.ArrayList;
import java.util.List;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;

/** Commands that describe what an input holds. */
final class DiscoveryCommands {

    private DiscoveryCommands() {}

    /** A command over an input's records. */
    abstract static class OverRecords extends Operation {
        @Mixin
        InputOptions in;

        @Mixin
        ListOptions list;

        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT", description = "A file or inline data; - reads stdin.")
        String input;

        InputOptions.Opened opened;

        /** What was read, once it has been. */
        private ObjectNode described;
        private java.util.Map<String, Integer> skipped = java.util.Map.of();

        void open() {
            opened = in.open(input, false, io(), spec, diagnostics);
        }

        ObjectNode described() {
            return described != null ? described : describe(opened);
        }

        /** Files of a folder that were left out, by reason. */
        java.util.Map<String, Integer> skipped() {
            return skipped;
        }

        /** The records of INPUT, which may be a folder. */
        Discovery.Result discover() {
            return discover(Observer.NONE);
        }

        Discovery.Result discover(Observer observer) {
            java.nio.file.Path folder = opened == null ? in.folder(input) : null;
            if (folder != null) {
                var read = in.read(folder, true, spec.commandLine(), diagnostics, observer);
                described = describe(folder, read);
                skipped = read.skipped();
                return read.discovery();
            }
            if (opened == null) {
                open();
            }
            try (Input source = opened.input()) {
                return Discovery.run(source, opened.format(), in.collections(spec.commandLine(), true), in.sample(), diagnostics,
                        observer);
            }
        }

        static void named(ObjectNode node, String collection) {
            if (!collection.isEmpty()) {
                node.put("collection", collection);
            }
        }

        ObjectNode summary(Discovery.Result found) {
            ObjectNode result = object();
            result.set("sampling", ModelJson.sampling(found.sampling()));
            result.put("rejected", found.rejected());
            ArrayNode collections = result.putArray("collections");
            found.collections().forEach((name, c) -> collections.addObject().put("name", name.isEmpty() ? "(records)" : name)
                    .put("records", c.records()).put("paths", c.root().descendants().size())
                    .put("exactCopies", c.duplicates().exactCopies()));
            return result;
        }
    }

    @Command(name = "collections", description = "List every group of like things: record sets, lists inside them at any depth, and"
            + " objects whose keys are data. Says how alike the items are, and which lists hold the same kind of thing.",
            footer = {"", "Examples:", "  semantic collections dataset.json --format table",
                    "  semantic collections response.json --recover", "  semantic profile response.json --collection data.items"})
    static final class ListCollections extends OverRecords {
        @Override
        public Integer call() {
            Discovery.Result found = discover();
            ObjectNode result = object();
            result.set("sampling", ModelJson.sampling(found.sampling()));
            ArrayNode out = result.putArray("collections");
            for (Collections.Summary c : Collections.of(found.collections())) {
                ObjectNode node = out.addObject().put("path", c.path()).put("of", c.of()).put("nested", c.nested()).put("items", c.items())
                        .put("lists", c.lists()).put("fewest", c.fewest()).put("most", c.most()).put("verdict", c.verdict())
                        .put("shapes", c.shapes()).put("sameShape", c.sameShape()).put("fields", c.fields()).put("shared", c.shared());
                if (c.variesBy() != null) {
                    node.put("variesBy", c.variesBy());
                }
                if (c.like() != null) {
                    node.put("like", c.like());
                }
            }
            result.put("note", "same: every item has the same fields. alike: most are shared. mixed: not one kind of thing."
                    + " like: the first collection with exactly the same fields");
            return emit(described(), result, "collections", list, Exit.OK);
        }
    }

    @Command(name = "discover", description = "Find the structure of an input: records, nesting, arrays, constants, probable"
            + " meanings, sensitive fields and duplicates.",
            footer = {"", "Examples:", "  semantic discover customers.csv", "  semantic discover dataset.json --format table"})
    static final class Discover extends OverRecords {
        @Override
        public Integer call() {
            Discovery.Result found = discover();
            ObjectNode result = summary(found);
            ArrayNode findings = result.putArray("findings");
            found.collections().forEach((name, c) -> findings(name, c, findings));
            ArrayNode duplicates = result.putArray("duplicates");
            found.collections().forEach((name, c) -> {
                groups(name, "exact", c.duplicates().exact(), duplicates);
                groups(name, "suspected", c.duplicates().suspected(), duplicates);
                if (!c.duplicates().complete()) {
                    diagnostics.warning("duplicates-partial", "only the first 500000 records were compared for duplicates", null);
                }
            });
            return emit(described(), result, "findings", list, Exit.OK);
        }

        private static void groups(String name, String certainty, List<Duplicates.Group> groups, ArrayNode out) {
            for (Duplicates.Group g : groups.stream().limit(50).toList()) {
                ObjectNode node = out.addObject().put("certainty", certainty).put("basis", g.basis());
                named(node, name);
                ArrayNode records = node.putArray("records");
                g.records().forEach(records::add);
            }
        }

        private static void findings(String name, CollectionProfile c, ArrayNode out) {
            for (PathNode node : c.root().descendants()) {
                FieldProfile p = node.profile(false);
                var o = p.observation();
                if (node.arrays() > 0) {
                    add(out, name, "array", node, node.minItems() + " to " + node.maxItems() + " items"
                            + (node.items() != null && node.items().objects() > 0 ? ", each a record" : ""));
                }
                if (node.objects() > 0 && !node.path().endsWith("[]")) {
                    add(out, name, "nested", node, node.children().size() + " fields, in " + node.objects() + " of " + o.observations());
                }
                if (o.usable() == 0) {
                    if (node.arrays() + node.objects() == 0) {
                        add(out, name, "empty", node, "no usable value in " + o.observations());
                    }
                    continue;
                }
                if (p.distinct() == 1 && o.usable() > 1) {
                    add(out, name, "constant", node, "the same value in all " + o.usable());
                }
                if (p.semanticType() != null) {
                    add(out, name, "meaning", node, p.semanticType().id() + " in " + Math.round(p.semanticShare() * 100) + "% of values");
                }
                if (p.sensitivity() != null) {
                    add(out, name, "sensitive", node, p.sensitivity());
                }
                if (o.usable() > 1 && p.distinct() == o.usable() && p.distinctExact() && p.type() != PhysicalType.DECIMAL) {
                    add(out, name, "unique", node, "no repeats in " + o.usable() + " values of this sample");
                }
                if (o.usable() < o.observations() && node.arrays() + node.objects() == 0) {
                    add(out, name, "incomplete", node, o.missing() + " missing, " + o.nulls() + " null, " + o.blanks()
                            + " blank of " + o.observations());
                }
                p.notes().forEach(n -> add(out, name, "note", node, n));
            }
        }

        private static void add(ArrayNode out, String collection, String kind, PathNode path, String detail) {
            ObjectNode node = out.addObject().put("kind", kind);
            named(node, collection);
            node.put("path", path.path()).put("detail", detail);
        }
    }

    @Command(name = "profile", description = "Count what each field holds: presence, nulls, blanks, distinct values, ranges,"
            + " types and patterns.",
            footer = {"", "Examples:", "  semantic profile transactions.jsonl",
                    "  semantic profile customers.csv --format table --fields path,type,usable,observations,distinct"})
    static final class Profile extends OverRecords {
        @Option(names = "--show-values", description = "Show frequent values and ranges of sensitive or mostly distinct fields too.")
        boolean showValues;

        @Override
        public Integer call() {
            Discovery.Result found = discover();
            ObjectNode result = summary(found);
            ArrayNode fields = result.putArray("fields");
            found.collections().forEach((name, c) -> c.fields(showValues).forEach(f -> {
                ObjectNode node = fields.addObject();
                named(node, name);
                node.setAll(ModelJson.profile(f));
            }));
            result.put("denominators", "observations is how often the parent was there: records for a top-level field, array elements"
                    + " for a nested one. uniqueness = distinct / usable, coverage = usable / observations");
            return emit(described(), result, "fields", list, Exit.OK);
        }
    }

    @Command(name = "columns", description = "List the fields with their types and meanings, one line each.",
            footer = {"", "Example:", "  semantic columns orders.tsv --format table"})
    static final class Columns extends OverRecords {
        @Override
        public Integer call() {
            Discovery.Result found = discover();
            ObjectNode result = object();
            result.set("sampling", ModelJson.sampling(found.sampling()));
            ArrayNode columns = result.putArray("columns");
            found.collections().forEach((name, c) -> c.fields(false).forEach(f -> {
                ObjectNode node = columns.addObject();
                named(node, name);
                node.put("path", f.path()).put("type", f.type().id())
                        .put("semanticType", f.semanticType() == null ? null : f.semanticType().id())
                        .put("usable", f.observation().usable()).put("observations", f.observation().observations())
                        .put("distinct", f.distinct()).put("sensitivity", f.sensitivity());
            }));
            return emit(described(), result, "columns", list, Exit.OK);
        }
    }

    /** Reads messages: lines of text, paragraphs, or one field of records. */
    abstract static class OverMessages extends OverRecords {
        enum Split { line, paragraph }

        private static final int MAX_MESSAGES = 5_000;

        @Option(names = "--messages", paramLabel = "SPLIT", defaultValue = "line",
                description = "In plain text, one message per line or per paragraph (default ${DEFAULT-VALUE}).")
        Split split;

        @Option(names = "--field", paramLabel = "PATH", description = "In records, the top-level field that holds the message.")
        String field;

        List<String> messages() {
            List<String> out = new ArrayList<>();
            boolean[] more = new boolean[1];
            boolean text = opened.format().format() == InputFormat.TEXT;
            if (!text && field == null) {
                throw new InputException("no-field", "this is " + opened.format().format().id()
                        + " with fields; name the one that holds the message with --field, or pass --input-format text");
            }
            int most = in.sample == null ? MAX_MESSAGES : Math.min(in.sample, MAX_MESSAGES);
            try (Input source = opened.input()) {
                if (text && split == Split.paragraph) {
                    List<String> all = java.util.Arrays.stream(source.readAll().replace("\r\n", "\n").split("\n[ \t]*\n\\s*"))
                            .map(String::strip).filter(p -> !p.isEmpty()).toList();
                    out.addAll(all.subList(0, Math.min(most, all.size())));
                    more[0] = all.size() > most;
                } else {
                    Readers.read(source, opened.format(), in.readers(spec.commandLine()), diagnostics, (c, record, line) -> {
                        if (out.size() >= most) {
                            more[0] = true;
                            return false;
                        }
                        if (((Datum.Obj) record).fields().get(text ? "text" : field) instanceof Datum.Leaf l && !l.isNull() && !l.isBlank()) {
                            out.add(l.text());
                        }
                        return true;
                    });
                }
            }
            if (more[0]) {
                diagnostics.warning("sampled", "only the first " + most + " messages were compared", null);
            }
            if (out.isEmpty()) {
                throw new InputException("empty", text ? "the input has no text" : "no record has text in the field '" + field + "'");
            }
            return out;
        }
    }

    @Command(name = "patterns", description = "Show the shapes values take, or the templates lines of text follow.",
            footer = {"", "Examples:", "  semantic patterns replies.txt", "  semantic patterns customers.csv --format table"})
    static final class Patterns extends OverMessages {
        @Override
        public Integer call() {
            boolean folder = in.folder(input) != null;
            if (folder && field != null) {
                throw new ParameterException(spec.commandLine(), "--field works on one input, not on a folder");
            }
            if (!folder) {
                open();
            }
            ObjectNode result = object();
            ArrayNode patterns = result.putArray("patterns");
            if (!folder && (opened.format().format() == InputFormat.TEXT || field != null)) {
                templates(result, patterns);
            } else {
                Discovery.Result found = discover();
                result.set("sampling", ModelJson.sampling(found.sampling()));
                result.put("notation", "9 is a digit, A an upper case letter, a+ lower case letters, anything else is itself");
                found.collections().forEach((name, c) -> c.fields(false).forEach(f -> f.patterns().forEach((shape, n) -> {
                    ObjectNode node = patterns.addObject();
                    named(node, name);
                    node.put("path", f.path()).put("pattern", shape).put("count", n)
                            .put("share", Math.round(1000.0 * n / f.observation().usable()) / 1000.0);
                })));
            }
            return emit(described(), result, "patterns", list, Exit.OK);
        }

        /** A message like no other shows no pattern, so it is only counted. */
        private void templates(ObjectNode result, ArrayNode patterns) {
            List<String> messages = messages();
            int matched = 0;
            for (VariableFinder.Template t : VariableFinder.find(messages)) {
                if (t.messages().size() < 2) {
                    continue;
                }
                matched += t.messages().size();
                StringBuilder shape = new StringBuilder();
                for (Part p : t.parts()) {
                    shape.append(switch (p) {
                        case Part.Text x -> x.text();
                        case Part.Slot s -> {
                            var type = t.variables().get(s.variable()).type();
                            yield "{" + (type == null ? "text" : type.id()) + "}";
                        }
                    });
                }
                patterns.addObject().put("pattern", shape.toString()).put("count", t.messages().size())
                        .put("share", Math.round(1000.0 * t.messages().size() / messages.size()) / 1000.0);
            }
            result.put("messages", messages.size()).put("unmatched", messages.size() - matched);
        }
    }

    @Command(name = "variables", description = "Compare repeated messages and find the parts that change.",
            footer = {"", "Examples:", "  semantic variables replies.txt", "  semantic variables replies.txt --open \"{{\" --close \"}}\"",
                    "  semantic variables tickets.jsonl --field reply"})
    static final class Variables extends OverMessages {
        @Option(names = "--open", paramLabel = "TEXT", description = "What starts a placeholder in the template (default: a dollar sign and an opening brace).")
        String open = "${";

        @Option(names = "--close", paramLabel = "TEXT", description = "What ends a placeholder (default: a closing brace).")
        String close = "}";

        @Option(names = "--show-values", description = "Include each message's values. They may be private.")
        boolean showValues;

        @Override
        public Integer call() {
            if (open.isEmpty()) {
                throw new ParameterException(spec.commandLine(), "--open cannot be empty");
            }
            open();
            List<String> messages = messages();
            ObjectNode result = object().put("messages", messages.size());
            ArrayNode templates = result.putArray("templates");
            VariableFinder.find(messages).forEach(t -> template(t, templates.addObject()));
            result.put("offsets", "spans are Unicode code points within their message, from 0, end exclusive; messages count from 1");
            if (messages.size() == 1) {
                diagnostics.warning("one-message", "one message shows nothing changing; its recognised values are offered as candidates", null);
            }
            return emit(described(), result, "templates", list, Exit.OK);
        }

        private void template(VariableFinder.Template t, ObjectNode node) {
            StringBuilder text = new StringBuilder();
            ArrayNode parts = node.arrayNode();
            for (Part p : t.parts()) {
                switch (p) {
                    case Part.Text x -> {
                        text.append(x.text());
                        parts.addObject().put("text", x.text());
                        if (x.text().contains(open)) {
                            diagnostics.warning("delimiter-in-text",
                                    "the messages contain the placeholder's opening text; choose another with --open", null);
                        }
                    }
                    case Part.Slot s -> {
                        String name = t.variables().get(s.variable()).name();
                        text.append(open).append(name).append(close);
                        parts.addObject().put("variable", name);
                    }
                }
            }
            node.put("template", text.toString()).put("matched", t.messages().size()).put("rebuildsEveryMessage", t.rebuilds());
            ArrayNode numbers = node.putArray("messages");
            t.messages().forEach(numbers::add);
            node.set("parts", parts);
            ArrayNode variables = node.putArray("variables");
            for (VariableDefinition v : t.variables()) {
                ObjectNode out = variables.addObject().put("name", v.name()).put("type", v.type() == null ? "text" : v.type().id());
                if (v.resolved() != null) {
                    out.put("resolved", v.resolved());
                }
                out.put("optional", v.optional()).put("distinct", v.distinct());
                out.set("confidence", ModelJson.confidence(v.confidence()));
                ArrayNode spans = out.putArray("spans");
                v.spans().stream().limit(list.limit).forEach(s -> {
                    ObjectNode span = spans.addObject().put("message", s.message()).put("start", s.start()).put("end", s.end());
                    if (showValues) {
                        span.put("value", s.text());
                    }
                });
            }
        }
    }
}
