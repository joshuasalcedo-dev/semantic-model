package io.joshuasalcedo.semantic.adapters;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

public enum InputFormat {
    TEXT("text"), KEY_VALUE("key-value"), CSV("csv"), TSV("tsv"), DELIMITED("delimited"), FIXED_WIDTH("fixed-width"), JSON("json"),
    JSONL("jsonl"), YAML("yaml"), XML("xml"), SQL("sql"), MODEL("model"), JSON_SCHEMA("json-schema"), OPENAPI("openapi");

    private final String id;

    InputFormat(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /** Whether it describes a structure rather than holding records. */
    public boolean isSchema() {
        return this == SQL || this == MODEL || this == JSON_SCHEMA || this == OPENAPI;
    }

    public static Optional<InputFormat> of(String id) {
        return Arrays.stream(values()).filter(f -> f.id.equalsIgnoreCase(id)).findFirst();
    }

    public static List<String> ids() {
        return Arrays.stream(values()).map(InputFormat::id).toList();
    }
}
