package io.joshuasalcedo.semantic.generation;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.model.SemanticType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** JSON Schema 2020-12, alone or as the components of an OpenAPI 3.1 document, which uses the same dialect. */
public final class JsonSchemaGenerator extends Generator {

    private final String references;

    private JsonSchemaGenerator(SemanticModel model, String references, List<String> assumptions) {
        super(model, assumptions);
        this.references = references;
    }

    /** The document, with what was assumed and what went wrong. */
    public record Document(ObjectNode json, Artifact artifact) {}

    public static Document jsonSchema(SemanticModel model, List<String> assumptions) {
        JsonSchemaGenerator g = new JsonSchemaGenerator(model, "#/$defs/", assumptions);
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema").put("title", model.name());
        ObjectNode schemas = g.schemas();
        Set<String> nested = model.relationships().stream().filter(r -> r.kind() == RelationshipDefinition.Kind.CONTAINS)
                .map(RelationshipDefinition::to).collect(Collectors.toSet());
        List<String> roots = model.entities().stream().map(EntityDefinition::name).filter(n -> !nested.contains(n)).toList();
        if (roots.size() == 1) {
            root.put("$ref", "#/$defs/" + pointer(roots.getFirst()));
        } else {
            g.warn("no-single-root", "the model has " + roots.size() + " top-level entities, so the schema only defines them;"
                    + " refer to one under $defs to validate with it", null);
        }
        root.set("$defs", schemas);
        return new Document(root, new Artifact("json-schema", "2020-12", null, assumptions, g.problems));
    }

    public static Document openApi(SemanticModel model, List<String> assumptions) {
        JsonSchemaGenerator g = new JsonSchemaGenerator(model, "#/components/schemas/", assumptions);
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("openapi", "3.1.0");
        root.putObject("info").put("title", model.name()).put("version", "0.1.0");
        root.putObject("paths");
        root.putObject("components").set("schemas", g.schemas());
        assumptions.add("a model describes data and no operations, so paths is empty");
        for (EntityDefinition e : model.entities()) {
            if (!e.name().matches("[A-Za-z0-9._-]+")) {
                g.fail("invalid-identifier", "an OpenAPI component name has only letters, digits, '.', '-' and '_'", e.name());
            }
        }
        return new Document(root, new Artifact("openapi", "3.1.0", null, assumptions, g.problems));
    }

    private static String pointer(String name) {
        return name.replace("~", "~0").replace("/", "~1");
    }

    private ObjectNode schemas() {
        ObjectNode out = JsonNodeFactory.instance.objectNode();
        Map<String, String> scope = scope();
        for (EntityDefinition e : model.entities()) {
            claim(scope, e.name(), e.name(), e.name());
            out.set(e.name(), entity(e));
        }
        return out;
    }

    private ObjectNode entity(EntityDefinition e) {
        ObjectNode schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        if (e.description() != null) {
            schema.put("description", e.description());
        }
        ObjectNode properties = schema.putObject("properties");
        ArrayNode required = JsonNodeFactory.instance.arrayNode();
        List<String> key = model.primaryKey(e.name());
        for (PropertyDefinition p : e.properties()) {
            if (properties.has(p.sourceName())) {
                fail("name-collision", "two properties are called '" + oneLine(p.sourceName()) + "'", e.name());
            }
            boolean always = Boolean.TRUE.equals(p.required()) || key.contains(p.name());
            properties.set(p.sourceName(), property(e, p, always));
            if (always) {
                required.add(p.sourceName());
            }
        }
        contained(e).filter(this::exists).forEach(r -> {
            if (properties.has(r.name())) {
                fail("name-collision", "a property and a nested entity are both called '" + oneLine(r.name()) + "'", e.name());
            }
            ObjectNode reference = JsonNodeFactory.instance.objectNode().put("$ref", references + pointer(r.to()));
            if (r.cardinality().equals("many")) {
                properties.putObject(r.name()).put("type", "array").set("items", reference);
            } else {
                properties.set(r.name(), reference);
                if (r.basis() == Basis.DECLARED && r.cardinality().equals("one")) {
                    required.add(r.name());
                }
            }
        });
        if (!required.isEmpty()) {
            schema.set("required", required);
        }
        return schema;
    }

    private ObjectNode property(EntityDefinition e, PropertyDefinition p, boolean required) {
        ObjectNode value = JsonNodeFactory.instance.objectNode();
        String type = switch (p.type()) {
            case STRING, DATE, TIME, TIMESTAMP, UUID, BINARY -> "string";
            case INTEGER -> "integer";
            case DECIMAL -> "number";
            case BOOLEAN -> "boolean";
            case JSON, UNKNOWN -> null;
        };
        // false means it may be left out; null means nobody said, so null itself is allowed
        boolean nullable = !required && p.required() == null;
        var choices = model.constraint(e.name(), p.name(), Kind.ENUM);
        if (type != null && nullable && !p.repeated()) {
            value.putArray("type").add(type).add("null");
        } else if (type != null) {
            value.put("type", type);
        }
        String format = format(p);
        if (format != null) {
            value.put("format", format);
        }
        if (p.length() != null) {
            value.put("maxLength", p.length());
        }
        choices.ifPresent(c -> {
            ArrayNode list = ModelJson.strings(c.values());
            if (nullable && !p.repeated()) {
                list.addNull();
            }
            value.set("enum", list);
        });
        for (Kind kind : List.of(Kind.MINIMUM, Kind.MAXIMUM)) {
            model.constraint(e.name(), p.name(), kind).ifPresent(c -> {
                try {
                    value.put(kind.id(), new BigDecimal(c.value()));
                } catch (NumberFormatException | NullPointerException ex) {
                    fail("invalid-constraint", "the limit is not a number", e.name() + "." + p.name());
                }
            });
        }
        model.constraint(e.name(), p.name(), Kind.PATTERN).ifPresent(c -> value.put("pattern", c.value()));
        ObjectNode out = value;
        if (p.repeated()) {
            out = JsonNodeFactory.instance.objectNode();
            if (nullable) {
                out.putArray("type").add("array").add("null");
            } else {
                out.put("type", "array");
            }
            out.set("items", value);
        }
        if (p.description() != null) {
            out.put("description", p.description());
        }
        List<String> notes = new ArrayList<>();
        if (p.semanticType() != null && format == null && !p.semanticType().id().equals(p.type().id())) {
            notes.add("looks like " + p.semanticType().id());
        }
        notes.addAll(suggestions(e, p));
        if (!notes.isEmpty()) {
            out.put("$comment", String.join("; ", notes));
        }
        return out;
    }

    /** A format for what the type itself says; a guessed meaning only becomes one once it is declared. */
    private static String format(PropertyDefinition p) {
        String byType = switch (p.type()) {
            case DATE -> "date";
            case TIME -> "time";
            case TIMESTAMP -> "date-time";
            case UUID -> "uuid";
            default -> null;
        };
        if (byType != null || p.semanticType() == null || p.basis() != Basis.DECLARED) {
            return byType;
        }
        return p.semanticType() == SemanticType.EMAIL ? "email" : p.semanticType() == SemanticType.URL ? "uri"
                : p.semanticType() == SemanticType.DOMAIN ? "hostname" : p.semanticType() == SemanticType.DURATION ? "duration" : null;
    }
}
