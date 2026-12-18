package io.joshuasalcedo.semantic.model;

import java.util.List;

/** A rule somebody stated: in DDL, in a schema, or in a model file. */
public record ConstraintDefinition(Kind kind, String entity, List<String> properties, List<String> values,
                                   String expression) {

    public enum Kind {
        PRIMARY_KEY("primaryKey"), UNIQUE("unique"), ENUM("enum"), MINIMUM("minimum"), MAXIMUM("maximum"),
        PATTERN("pattern"), CHECK("check");

        private final String id;

        Kind(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static java.util.Optional<Kind> of(String id) {
            return java.util.Arrays.stream(values()).filter(k -> k.id.equals(id)).findFirst();
        }
    }

    public static ConstraintDefinition key(Kind kind, String entity, List<String> properties) {
        return new ConstraintDefinition(kind, entity, List.copyOf(properties), List.of(), null);
    }

    public String value() {
        return values.isEmpty() ? null : values.getFirst();
    }
}
