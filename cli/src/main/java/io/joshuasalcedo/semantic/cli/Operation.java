package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.model.Diagnostic;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** One operation: it reads, works, writes one result and returns an exit code. */
abstract class Operation implements Callable<Integer> {

    static final String CONTRACT = "semantic-result/1";

    @Spec
    CommandSpec spec;

    @Mixin
    OutputOptions output;

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help.")
    boolean help;

    final Diagnostics diagnostics = new Diagnostics();

    Io io() {
        return ((SemanticCommand) spec.root().userObject()).io();
    }

    static ObjectNode object() {
        return JsonNodeFactory.instance.objectNode();
    }

    /** What was read, without the path or the content. */
    static ObjectNode describe(InputOptions.Opened opened) {
        ObjectNode node = object().put("source", opened.input().source());
        if (opened.input().fileName() != null) {
            node.put("name", opened.input().fileName());
        }
        node.put("format", opened.format().format().id()).put("formatBasis", opened.format().basis());
        if (!opened.format().alternatives().isEmpty()) {
            ArrayNode list = node.putArray("alternatives");
            opened.format().alternatives().stream().map(InputFormat::id).forEach(list::add);
        }
        var extracted = opened.input().extracted();
        if (extracted != null) {
            node.putObject("extracted").put("by", extracted.by()).put("parts", extracted.parts()).put("withoutText", extracted.withoutText());
        }
        return node.put("bytesRead", opened.input().bytesRead()).put("truncated", opened.input().truncated());
    }

    static ObjectNode describe(java.nio.file.Path folder, io.joshuasalcedo.semantic.discovery.Folder.Result read) {
        java.nio.file.Path name = folder.toAbsolutePath().normalize().getFileName();
        ObjectNode node = object().put("source", "folder");
        if (name != null) {
            node.put("name", name.toString());
        }
        node.put("format", read.formats().size() == 1 ? read.formats().keySet().iterator().next() : "several").put("formatBasis", "content")
                .put("bytesRead", read.bytes()).put("truncated", !read.discovery().sampling().complete() && read.discovery().sampling().method().equals("truncated"))
                .put("files", read.files());
        ObjectNode formats = node.putObject("formats");
        read.formats().forEach(formats::put);
        ObjectNode skipped = node.putObject("skipped");
        read.skipped().forEach(skipped::put);
        return node;
    }

    /** The operation's name as typed, without the executable: {@code schemaorg search}. */
    String operation() {
        String name = spec.qualifiedName(" ");
        return name.substring(name.indexOf(' ') + 1);
    }

    /**
     * Writes the result in the format asked for.
     *
     * @param list the name of the result's main list, which tables show and --limit and --fields apply to, or null
     */
    int emit(ObjectNode input, ObjectNode result, String list, ListOptions options, int exit) {
        if (list != null && options != null) {
            trim(result, list, options);
        }
        ObjectNode envelope = object().put("contract", CONTRACT).put("operation", operation());
        if (input != null) {
            envelope.set("input", input);
        }
        envelope.set("result", result);
        ArrayNode notes = envelope.putArray("diagnostics");
        List<Diagnostic> all = diagnostics.all();
        for (Diagnostic d : all) {
            ObjectNode node = notes.addObject().put("severity", d.severity().name().toLowerCase(java.util.Locale.ROOT))
                    .put("code", d.code()).put("message", d.message());
            if (d.location() != null) {
                node.put("location", d.location());
            }
        }
        var format = output.format == null ? OutputOptions.Format.json : output.format;
        boolean color = io().color() && !output.noColor && output.file == null && System.getenv("NO_COLOR") == null;
        Renderer.write(switch (format) {
            case json -> Renderer.json(envelope, output.pretty);
            case yaml -> Renderer.yaml(envelope);
            case table -> Renderer.table(result, list, color);
            case text -> Renderer.text(result);
        }, output, io());
        report(all);
        return exit;
    }

    /** Warnings and errors go to stderr as well, so nobody who only looks at the result misses them in a log. */
    void report(List<Diagnostic> all) {
        if (!output.quiet) {
            all.stream().filter(d -> d.severity() != Diagnostic.Severity.INFO).forEach(d -> io().err().println(d));
        }
    }

    private void trim(ObjectNode result, String list, ListOptions options) {
        if (options.limit < 0) {
            throw new picocli.CommandLine.ParameterException(spec.commandLine(), "--limit is 0 or more");
        }
        if (!(result.get(list) instanceof ArrayNode items)) {
            return;
        }
        // a command that stopped collecting has already said how many there are
        long total = result.has("total") ? result.get("total").asLong() : items.size();
        while (items.size() > options.limit) {
            items.remove(items.size() - 1);
        }
        result.put("total", total).put("returned", items.size());
        if (options.fields == null) {
            return;
        }
        java.util.Set<String> unknown = new java.util.LinkedHashSet<>(options.fields);
        for (int i = 0; i < items.size(); i++) {
            ObjectNode item = (ObjectNode) items.get(i);
            ObjectNode kept = object();
            for (String field : options.fields) {
                if (item.has(field)) {
                    kept.set(field, item.get(field));
                    unknown.remove(field);
                }
            }
            items.set(i, kept);
        }
        if (!items.isEmpty()) {
            unknown.forEach(f -> diagnostics.warning("unknown-field", "no item has a field '" + f + "'", "--fields"));
        }
    }
}
