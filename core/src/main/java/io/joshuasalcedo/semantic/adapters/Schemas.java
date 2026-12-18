package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.SemanticModel;

/** Reads any format that describes a structure into a model. */
public final class Schemas {

    private Schemas() {}

    public static SemanticModel read(Input input, InputFormat format, String name, Limits limits, Diagnostics diagnostics) {
        String text = input.readAll();
        if (format == InputFormat.SQL) {
            return SqlDdl.read(text, name, diagnostics);
        }
        Datum document = document(text, limits, diagnostics);
        return switch (format) {
            case MODEL -> ModelJson.read(document, diagnostics);
            case JSON_SCHEMA -> JsonSchemaData.read(document, false, name, diagnostics);
            case OPENAPI -> JsonSchemaData.read(document, true, name, diagnostics);
            default -> throw new InputException("not-a-schema", "a " + format.id() + " input does not describe a structure");
        };
    }

    private static Datum document(String text, Limits limits, Diagnostics diagnostics) {
        if (text.stripLeading().startsWith("{")) {
            return JsonData.parse(text, limits, diagnostics);
        }
        var documents = YamlData.read(text, limits, diagnostics);
        if (documents.size() != 1) {
            throw new InputException("malformed", "expected one document and found " + documents.size());
        }
        return documents.getFirst();
    }
}
