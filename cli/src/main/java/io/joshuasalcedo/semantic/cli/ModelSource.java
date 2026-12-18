package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.Limits;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.adapters.Schemas;
import io.joshuasalcedo.semantic.discovery.Discovery;
import io.joshuasalcedo.semantic.discovery.Folder;
import io.joshuasalcedo.semantic.discovery.Observer;
import io.joshuasalcedo.semantic.inference.Inferencer;
import io.joshuasalcedo.semantic.inference.Rules;
import io.joshuasalcedo.semantic.model.Confidence;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.Sampling;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.model.ValueDefinition;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Model.CommandSpec;

/** Gets a model out of any input: read when it describes a structure, inferred when it holds data. */
final class ModelSource {

    /**
     * @param input  what was read, as results describe it
     * @param schema whether it described a structure, so that nothing had to be inferred
     * @param only   the record itself, when the input held exactly one
     */
    record Loaded(ObjectNode input, boolean schema, SemanticModel model, Datum only) {}

    private ModelSource() {}

    static Loaded load(String positional, InputOptions in, String name, Io io, CommandSpec spec, Diagnostics diagnostics) {
        Path folder = in.folder(positional);
        if (folder != null) {
            Folder.Result read = in.read(folder, false, spec.commandLine(), diagnostics, Observer.NONE);
            return new Loaded(Operation.describe(folder, read), false, infer(read.discovery(), name != null ? name : "record", diagnostics), null);
        }
        var opened = in.open(positional, false, io, spec, diagnostics);
        try (Input input = opened.input()) {
            InputFormat format = opened.format().format();
            String called = name != null ? name : stem(input.fileName());
            if (format.isSchema()) {
                SemanticModel model = Schemas.read(input, format, Names.entity(called), in.limits(spec.commandLine()), diagnostics);
                return new Loaded(Operation.describe(opened), true, model, null);
            }
            if (format == InputFormat.TEXT) {
                SemanticModel model = values(opened, in, called, spec, diagnostics);
                return new Loaded(Operation.describe(opened), false, model, null);
            }
            Discovery.Result found = Discovery.run(input, opened.format(), in.collections(spec.commandLine(), false), in.sample(), diagnostics);
            SemanticModel model = infer(found, called, diagnostics);
            Datum only = found.sampling().analyzed() == 1 && found.collections().containsKey("")
                    ? found.collections().get("").first() : null;
            return new Loaded(Operation.describe(opened), false, model, only);
        }
    }

    private static SemanticModel infer(Discovery.Result found, String name, Diagnostics diagnostics) {
        if (found.sampling().analyzed() == 0) {
            throw new InputException("empty", "the input has no records");
        }
        return Inferencer.infer(found, name, diagnostics);
    }

    /** {@code customers.2026.csv} is about customers. */
    static String stem(String fileName) {
        if (fileName == null || fileName.startsWith(".")) {
            return "record";
        }
        int dot = fileName.indexOf('.');
        return dot < 0 ? fileName : fileName.substring(0, dot);
    }

    private static SemanticModel values(InputOptions.Opened opened, InputOptions in, String name, CommandSpec spec, Diagnostics diagnostics) {
        List<String> lines = new ArrayList<>();
        boolean[] stopped = new boolean[1];
        long most = Math.min(in.maxRecords, in.sample == null ? Long.MAX_VALUE : in.sample);
        Readers.read(opened.input(), opened.format(), in.readers(spec.commandLine()), diagnostics, (c, record, line) -> {
            if (lines.size() >= most) {
                stopped[0] = true;
                return false;
            }
            lines.add(((Datum.Leaf) ((Datum.Obj) record).fields().get("text")).text());
            return true;
        });
        List<ValueDefinition> values = new ArrayList<>();
        ValueCommands.count(lines).forEach((type, c) -> values.add(new ValueDefinition(type, (long) c[0],
                new Confidence(Math.round(c[1] / c[0] * 1000) / 1000.0))));
        diagnostics.warning("no-structure", "free text has no record structure to infer entities from; only the kinds of"
                + " values in it are reported. For repeated messages try: semantic variables", null);
        return new SemanticModel(Names.entity(name), List.of(), List.of(), List.of(), List.of(), values, Map.of(),
                new Sampling(stopped[0] ? "head" : "all", lines.size(), lines.size(), stopped[0] || opened.input().truncated() ? null : (long) lines.size()));
    }

    /** Lays the rules in a file over a model. */
    static SemanticModel withRules(SemanticModel model, String file, Limits limits, Diagnostics diagnostics) {
        if (file == null) {
            return model;
        }
        return Rules.apply(model, readSchema(file, "rules", limits, diagnostics), diagnostics);
    }

    static SemanticModel readSchema(String file, String name, Limits limits, Diagnostics diagnostics) {
        try (Input input = Input.file(file, null, limits.maxBytes())) {
            var detected = io.joshuasalcedo.semantic.adapters.FormatDetector.detect(input, null, null);
            if (!detected.format().isSchema()) {
                throw new InputException("not-a-schema", file + " looks like " + detected.format().id()
                        + " and not like a model, a JSON Schema, OpenAPI or SQL");
            }
            return Schemas.read(input, detected.format(), name, limits, diagnostics);
        }
    }
}
