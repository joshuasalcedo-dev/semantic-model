package io.joshuasalcedo.semantic.generation;

import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** One Java source file: a class holding a record per entity. Declared required values are checked for null. */
public final class JavaGenerator extends Generator {

    private final String packageName;
    private final TreeSet<String> imports = new TreeSet<>();

    private JavaGenerator(SemanticModel model, String packageName, List<String> assumptions) {
        super(model, assumptions);
        this.packageName = packageName;
    }

    public static Artifact generate(SemanticModel model, String packageName, List<String> assumptions) {
        return new JavaGenerator(model, packageName, assumptions).run();
    }

    private Artifact run() {
        String outer = Names.java(Names.pascal(model.name()) + "Types");
        Map<String, String> scope = scope();
        claim(scope, outer, "the file's class", null);
        StringBuilder body = new StringBuilder();
        for (EntityDefinition e : model.entities()) {
            String name = typeName(e.name());
            claim(scope, name, e.name(), e.name());
            record(e, name, body);
        }
        StringBuilder out = new StringBuilder();
        if (packageName != null) {
            out.append("package ").append(packageName).append(";\n\n");
        }
        imports.forEach(i -> out.append("import ").append(i).append(";\n"));
        out.append(imports.isEmpty() ? "" : "\n").append("/** Generated for review. Suggestions in comments are not enforced. */\n")
                .append("public final class ").append(outer).append(" {\n\n    private ").append(outer).append("() {}\n")
                .append(body).append("}\n");
        return new Artifact("java", "16 or later", out.toString(), assumptions, problems);
    }

    /** Entities called String or List would hide the types their own fields use. */
    private static String typeName(String entity) {
        String name = Names.java(Names.pascal(entity));
        return java.util.Set.of("String", "Long", "Boolean", "List", "Objects", "BigDecimal", "LocalDate", "LocalTime",
                "OffsetDateTime", "UUID", "Object", "Record", "Override").contains(name) ? name + "Record" : name;
    }

    private String type(PropertyDefinition p) {
        return switch (p.type()) {
            case STRING, UNKNOWN, JSON -> "String";
            case INTEGER -> "Long";
            case DECIMAL -> imported("java.math.BigDecimal");
            case BOOLEAN -> "Boolean";
            case DATE -> imported("java.time.LocalDate");
            case TIME -> imported("java.time.LocalTime");
            case TIMESTAMP -> imported("java.time.OffsetDateTime");
            case UUID -> imported("java.util.UUID");
            case BINARY -> "byte[]";
        };
    }

    private String imported(String name) {
        imports.add(name);
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private void record(EntityDefinition e, String name, StringBuilder out) {
        List<String> components = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        List<String> required = new ArrayList<>();
        StringBuilder enums = new StringBuilder();
        Map<String, String> scope = scope();
        Map<String, String> types = scope();
        List<String> key = model.primaryKey(e.name());
        for (PropertyDefinition p : e.properties()) {
            String field = Names.java(Names.isIdentifier(p.name()) && !p.name().contains("_") ? p.name() : Names.camel(p.name()));
            claim(scope, field, p.name(), e.name());
            String type = model.constraint(e.name(), p.name(), Kind.ENUM).map(c -> enumeration(p, c, types, enums)).orElseGet(() -> type(p));
            components.add((p.repeated() ? imported("java.util.List") + "<" + type + ">" : type) + " " + field);
            List<String> about = new ArrayList<>();
            if (p.semanticType() != null && !p.semanticType().id().equals(p.type().id())) {
                about.add(p.semanticType().id() + (p.semanticType().valueObject() == null ? ""
                        : ", could be a " + p.semanticType().valueObject() + " value object"));
            }
            about.addAll(suggestions(e, p));
            if (!about.isEmpty()) {
                notes.add("@param " + field + " " + String.join("; ", about));
            }
            if (Boolean.TRUE.equals(p.required()) || key.contains(p.name())) {
                required.add(field);
            }
        }
        contained(e).filter(this::exists).forEach(r -> {
            String field = Names.java(Names.camel(r.name()));
            claim(scope, field, r.name(), e.name());
            String type = typeName(r.to());
            components.add((r.cardinality().equals("many") ? imported("java.util.List") + "<" + type + ">" : type) + " " + field);
        });
        if (components.size() > 255) {
            fail("too-many-properties", "a Java record holds at most 255", e.name());
        }
        out.append("\n    /**\n     * ").append(oneLine(e.description() == null ? e.name() + "." : e.description())).append('\n');
        notes.forEach(n -> out.append("     * ").append(oneLine(n)).append('\n'));
        out.append("     */\n    public record ").append(name).append("(\n            ")
                .append(String.join(",\n            ", components)).append(") {\n");
        if (!required.isEmpty()) {
            imported("java.util.Objects");
            out.append("\n        public ").append(name).append(" {\n");
            required.forEach(f -> out.append("            Objects.requireNonNull(").append(f).append(", \"").append(f).append("\");\n"));
            out.append("        }\n");
        }
        out.append(enums).append("    }\n");
    }

    /** An enum with the values as written, or String when they do not make distinct constant names. */
    private String enumeration(PropertyDefinition p, ConstraintDefinition c, Map<String, String> types, StringBuilder out) {
        String name = typeName(p.name());
        List<String> constants = c.values().stream().map(v -> Names.snake(v).toUpperCase(java.util.Locale.ROOT)).toList();
        boolean usable = constants.stream().allMatch(v -> v.matches("[A-Z][A-Z0-9_]*")) && constants.stream().distinct().count() == constants.size();
        if (!usable || types.putIfAbsent(name, p.name()) != null || model.entities().stream().anyMatch(e -> typeName(e.name()).equals(name))) {
            warn("enum-as-string", "its values or name do not make a Java enum, so it is a String", c.entity() + "." + p.name());
            return "String";
        }
        out.append("\n        public enum ").append(name).append(" {\n");
        for (int i = 0; i < constants.size(); i++) {
            out.append("            ").append(constants.get(i)).append("(\"").append(escape(c.values().get(i))).append("\")")
                    .append(i < constants.size() - 1 ? ",\n" : ";\n");
        }
        out.append("\n            private final String value;\n\n            ").append(name)
                .append("(String value) {\n                this.value = value;\n            }\n\n")
                .append("            public String value() {\n                return value;\n            }\n        }\n");
        return name;
    }

    private static String escape(String value) {
        StringBuilder out = new StringBuilder();
        for (char c : value.toCharArray()) {
            out.append(c == '"' || c == '\\' ? "\\" + c : c < 0x20 || c > 0x7e ? String.format("\\u%04x", (int) c) : String.valueOf(c));
        }
        return out.toString().replace("\\u000a", "\\n").replace("\\u000d", "\\r");
    }
}
