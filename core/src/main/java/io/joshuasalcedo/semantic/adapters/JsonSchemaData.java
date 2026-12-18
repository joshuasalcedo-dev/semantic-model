package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Arr;
import io.joshuasalcedo.semantic.model.Datum.Leaf;
import io.joshuasalcedo.semantic.model.Datum.Obj;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.model.SemanticType;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Reads the object types of a JSON Schema or of an OpenAPI document's components. Only local references resolve. */
final class JsonSchemaData {

    private final Diagnostics diagnostics;
    private final Map<String, Obj> definitions = new LinkedHashMap<>();
    private final List<EntityDefinition> entities = new ArrayList<>();
    private final List<RelationshipDefinition> relationships = new ArrayList<>();
    private final List<ConstraintDefinition> constraints = new ArrayList<>();

    private JsonSchemaData(Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
    }

    static SemanticModel read(Datum document, boolean openApi, String name, Diagnostics diagnostics) {
        if (!(document instanceof Obj root)) {
            throw new InputException("malformed", "a schema document has to be an object");
        }
        JsonSchemaData reader = new JsonSchemaData(diagnostics);
        if (openApi) {
            object(root, "components").flatMap(c -> object(c, "schemas")).or(() -> object(root, "definitions"))
                    .ifPresent(reader::define);
            if (root.fields().get("paths") instanceof Obj paths && !paths.fields().isEmpty()) {
                diagnostics.info("paths-not-read", "only component schemas are read; schemas written inside paths are not");
            }
        } else {
            if (root.fields().get("properties") instanceof Obj) {
                String title = ModelJson.string(root, "title");
                reader.definitions.put(Names.entity(title == null ? name : title), root);
            }
            object(root, "$defs").ifPresent(reader::define);
            object(root, "definitions").ifPresent(reader::define);
        }
        new ArrayList<>(reader.definitions.entrySet()).forEach(e -> reader.entity(e.getKey(), e.getValue()));
        if (reader.entities.isEmpty()) {
            diagnostics.add(Diagnostic.error("no-entities", "the document defines no object type with properties", null));
        }
        return new SemanticModel(name, reader.entities, reader.relationships, reader.constraints, List.of(), List.of(),
                Map.of(), null);
    }

    private void define(Obj schemas) {
        schemas.fields().forEach((name, schema) -> {
            if (schema instanceof Obj o) {
                definitions.putIfAbsent(name, o);
            }
        });
    }

    private static Optional<Obj> object(Obj o, String name) {
        return o.fields().get(name) instanceof Obj inner ? Optional.of(inner) : Optional.empty();
    }

    private void entity(String name, Obj schema) {
        Map<String, Datum> fields = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        collect(schema, fields, required, 0);
        if (fields.isEmpty()) {
            return; // a named scalar or enumeration: read where it is referenced
        }
        List<PropertyDefinition> properties = new ArrayList<>();
        entities.add(new EntityDefinition(name, null, ModelJson.string(schema, "description"), Basis.DECLARED, properties));
        fields.forEach((field, definition) -> {
            if (definition instanceof Obj o) {
                property(name, field, o, required.contains(field), properties);
            }
        });
        for (String r : required) {
            if (!fields.containsKey(r)) {
                diagnostics.add(Diagnostic.error("unknown-property", "'" + r + "' is required but not defined", name));
            }
        }
    }

    private void collect(Obj schema, Map<String, Datum> fields, List<String> required, int depth) {
        if (depth > 10) {
            return;
        }
        if (schema.fields().get("allOf") instanceof Arr all) {
            for (Datum part : all.items()) {
                if (part instanceof Obj o) {
                    collect(resolve(o), fields, required, depth + 1);
                }
            }
        }
        object(schema, "properties").ifPresent(p -> fields.putAll(p.fields()));
        required.addAll(ModelJson.list(schema, "required"));
    }

    /** The definition a reference names; "" when it does not resolve, null when the schema is not a reference. */
    private String target(Obj schema) {
        String ref = ModelJson.string(schema, "$ref");
        if (ref == null) {
            return null;
        }
        String name = !ref.startsWith("#/") ? null
                : ref.substring(ref.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
        if (name == null || !definitions.containsKey(name)) {
            diagnostics.add(Diagnostic.error("unresolved-reference", name == null
                    ? "a reference outside this document is not followed" : "there is no definition '" + name + "'", null));
            return "";
        }
        return name;
    }

    private Obj resolve(Obj schema) {
        String target = target(schema);
        return target == null || target.isEmpty() ? schema : definitions.get(target);
    }

    private static boolean isObject(Obj schema) {
        return schema.fields().get("properties") instanceof Obj || schema.fields().get("allOf") instanceof Arr;
    }

    private void property(String entity, String name, Obj written, boolean required, List<PropertyDefinition> properties) {
        Obj schema = written;
        boolean nullable = false;
        for (String choice : List.of("anyOf", "oneOf")) {
            if (schema.fields().get(choice) instanceof Arr options) {
                List<Obj> kept = options.items().stream().filter(Obj.class::isInstance).map(Obj.class::cast)
                        .filter(o -> !"null".equals(ModelJson.string(o, "type"))).toList();
                nullable |= kept.size() < options.items().size();
                if (kept.size() != 1) {
                    diagnostics.warning("union-type", "a choice between types is read as json", entity + "." + name);
                    add(name, PhysicalType.JSON, null, false, presence(required, nullable), new Obj(Map.of()), properties);
                    return;
                }
                schema = kept.getFirst();
            }
        }
        boolean many = types(schema).contains("array");
        Obj element = many ? object(schema, "items").orElse(new Obj(Map.of())) : schema;
        nullable |= types(schema).contains("null") || "true".equals(ModelJson.string(schema, "nullable"));
        String target = target(element);
        Obj resolved = target == null || target.isEmpty() ? element : definitions.get(target);
        if (!isObject(resolved)) {
            Map<String, Datum> facets = new LinkedHashMap<>(resolved.fields());
            facets.putAll(written.fields());
            add(name, physical(resolved), semantic(resolved), many, presence(required, nullable),
                    new Obj(facets), properties);
            constraints(entity, name, resolved);
            return;
        }
        String nested = target;
        if (nested == null) {
            nested = Names.entity(many ? name : Names.pascal(name));
            if (definitions.containsKey(nested) || has(nested)) {
                nested = entity + nested;
            }
            entity(nested, resolved);
        }
        relationships.add(new RelationshipDefinition(name, RelationshipDefinition.Kind.CONTAINS, entity, List.of(), nested,
                List.of(), many ? "many" : required && !nullable ? "one" : "zero-or-one", Basis.DECLARED, null, List.of(), List.of()));
    }

    /** False when it may be left out, null when it may be there and be null. */
    private static Boolean presence(boolean required, boolean nullable) {
        return nullable ? null : (Boolean) required;
    }

    private boolean has(String entity) {
        return entities.stream().anyMatch(e -> e.name().equals(entity));
    }

    private static List<String> types(Obj schema) {
        String one = ModelJson.string(schema, "type");
        return one != null ? List.of(one) : ModelJson.list(schema, "type");
    }

    private static void add(String name, PhysicalType type, SemanticType semantic, boolean repeated, Boolean required,
                            Obj schema, List<PropertyDefinition> properties) {
        String length = repeated ? null : ModelJson.string(schema, "maxLength");
        String initial = schema.fields().get("default") instanceof Leaf l && !l.isNull()
                ? l.kind() == Datum.Kind.STRING ? "'" + l.text().replace("'", "''") + "'" : l.text() : null;
        properties.add(new PropertyDefinition(name, null, type, semantic, repeated, required,
                length != null && length.matches("\\d{1,9}") ? Integer.valueOf(length) : null, null, null, initial,
                ModelJson.string(schema, "description"), Basis.DECLARED));
    }

    private void constraints(String entity, String name, Obj schema) {
        List<String> choices = ModelJson.list(schema, "enum").stream().filter(c -> !c.isEmpty()).toList();
        if (!choices.isEmpty()) {
            constraints.add(new ConstraintDefinition(Kind.ENUM, entity, List.of(name), choices, null));
        }
        for (Kind kind : List.of(Kind.MINIMUM, Kind.MAXIMUM, Kind.PATTERN)) {
            String value = ModelJson.string(schema, kind.id());
            if (value != null) {
                constraints.add(new ConstraintDefinition(kind, entity, List.of(name), List.of(value), null));
            }
        }
    }

    private static PhysicalType physical(Obj schema) {
        String format = ModelJson.string(schema, "format");
        String type = types(schema).stream().filter(t -> !t.equals("null")).findFirst()
                .orElse(schema.fields().get("enum") instanceof Arr ? "string" : "");
        return switch (type) {
            case "integer" -> PhysicalType.INTEGER;
            case "number" -> PhysicalType.DECIMAL;
            case "boolean" -> PhysicalType.BOOLEAN;
            case "object" -> PhysicalType.JSON;
            case "string" -> switch (format == null ? "" : format) {
                case "date" -> PhysicalType.DATE;
                case "date-time" -> PhysicalType.TIMESTAMP;
                case "time" -> PhysicalType.TIME;
                case "uuid" -> PhysicalType.UUID;
                case "byte", "binary" -> PhysicalType.BINARY;
                default -> PhysicalType.STRING;
            };
            default -> PhysicalType.UNKNOWN;
        };
    }

    private static SemanticType semantic(Obj schema) {
        String format = ModelJson.string(schema, "format");
        return switch (format == null ? "" : format) {
            case "email", "idn-email" -> SemanticType.EMAIL;
            case "uri", "url", "iri" -> SemanticType.URL;
            case "ipv4", "ipv6" -> SemanticType.IP_ADDRESS;
            case "hostname" -> SemanticType.DOMAIN;
            case "duration" -> SemanticType.DURATION;
            case "date" -> SemanticType.DATE;
            case "date-time" -> SemanticType.TIMESTAMP;
            case "uuid" -> SemanticType.UUID;
            default -> null;
        };
    }
}
