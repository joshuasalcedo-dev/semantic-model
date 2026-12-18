package io.joshuasalcedo.semantic.adapters;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.Confidence;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Arr;
import io.joshuasalcedo.semantic.model.Datum.Leaf;
import io.joshuasalcedo.semantic.model.Datum.Obj;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Evidence;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.Inference;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.Sampling;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.model.SemanticType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** The model's file format, {@code semantic-model/1}. Reading reports every problem instead of stopping at one. */
public final class ModelJson {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private ModelJson() {}

    public static ObjectNode write(SemanticModel model) {
        ObjectNode out = JSON.objectNode();
        out.put("contract", SemanticModel.CONTRACT).put("name", model.name());
        if (model.sampling() != null) {
            out.set("sampling", sampling(model.sampling()));
        }
        ArrayNode entities = out.putArray("entities");
        for (EntityDefinition e : model.entities()) {
            ObjectNode node = entities.addObject().put("name", e.name());
            text(node, "source", e.source());
            text(node, "description", e.description());
            node.put("basis", e.basis().id());
            ArrayNode properties = node.putArray("properties");
            e.properties().forEach(p -> properties.add(property(p)));
        }
        ArrayNode relationships = out.putArray("relationships");
        model.relationships().forEach(r -> relationships.add(relationship(r)));
        ArrayNode constraints = out.putArray("constraints");
        for (ConstraintDefinition c : model.constraints()) {
            ObjectNode node = constraints.addObject().put("kind", c.kind().id()).put("entity", c.entity());
            node.set("properties", strings(c.properties()));
            if (!c.values().isEmpty()) {
                node.set("values", strings(c.values()));
            }
            text(node, "expression", c.expression());
        }
        ArrayNode inferences = out.putArray("inferences");
        model.inferences().forEach(i -> inferences.add(inference(i)));
        if (!model.values().isEmpty()) {
            ArrayNode values = out.putArray("values");
            model.values().forEach(v -> values.addObject().put("type", v.type().id()).put("occurrences", v.occurrences())
                    .set("confidence", confidence(v.confidence())));
        }
        if (!model.observations().isEmpty()) {
            ObjectNode observations = out.putObject("observations");
            model.observations().forEach((entity, fields) -> {
                ArrayNode list = observations.putArray(entity);
                fields.forEach(f -> list.add(profile(f)));
            });
        }
        return out;
    }

    public static ObjectNode property(PropertyDefinition p) {
        ObjectNode node = JSON.objectNode().put("name", p.name());
        text(node, "source", p.source());
        node.put("type", p.type().id());
        if (p.semanticType() != null) {
            node.put("semanticType", p.semanticType().id());
            text(node, "valueObject", p.semanticType().valueObject());
        }
        if (p.repeated()) {
            node.put("repeated", true);
        }
        if (p.required() != null) {
            node.put("required", p.required());
        }
        if (p.length() != null) {
            node.put("length", p.length());
        }
        if (p.precision() != null) {
            node.put("precision", p.precision());
        }
        if (p.scale() != null) {
            node.put("scale", p.scale());
        }
        text(node, "default", p.defaultValue());
        text(node, "description", p.description());
        return node.put("basis", p.basis().id());
    }

    public static ObjectNode relationship(RelationshipDefinition r) {
        ObjectNode node = JSON.objectNode().put("name", r.name()).put("kind", r.kind().id()).put("from", r.from());
        if (!r.fromProperties().isEmpty()) {
            node.set("fromProperties", strings(r.fromProperties()));
        }
        node.put("to", r.to());
        if (!r.toProperties().isEmpty()) {
            node.set("toProperties", strings(r.toProperties()));
        }
        node.put("cardinality", r.cardinality()).put("basis", r.basis().id());
        support(node, r.confidence(), r.evidence(), r.limitations());
        return node;
    }

    public static ObjectNode inference(Inference i) {
        ObjectNode node = JSON.objectNode().put("kind", i.kind()).put("entity", i.entity());
        node.set("properties", strings(i.properties()));
        if (!i.values().isEmpty()) {
            node.set("values", strings(i.values()));
        }
        node.put("claim", i.claim());
        support(node, i.confidence(), i.evidence(), i.limitations());
        return node;
    }

    private static void support(ObjectNode node, Confidence confidence, List<Evidence> evidence, List<String> limitations) {
        if (confidence != null) {
            node.set("confidence", confidence(confidence));
        }
        if (!evidence.isEmpty()) {
            ArrayNode list = node.putArray("evidence");
            evidence.forEach(e -> list.addObject().put("fact", e.fact()).put("value", e.value()));
        }
        if (!limitations.isEmpty()) {
            node.set("limitations", strings(limitations));
        }
    }

    public static ObjectNode confidence(Confidence c) {
        return JSON.objectNode().put("level", c.level()).put("score", c.score());
    }

    public static ObjectNode sampling(Sampling s) {
        ObjectNode node = JSON.objectNode().put("method", s.method()).put("analyzed", s.analyzed()).put("read", s.read());
        if (s.population() == null) {
            node.putNull("population").put("note", "reading stopped early: counts describe the sample, not the whole input");
        } else {
            node.put("population", s.population());
        }
        return node.put("complete", s.complete());
    }

    public static ObjectNode profile(FieldProfile f) {
        ObjectNode node = JSON.objectNode().put("path", f.path()).put("type", f.type().id());
        if (f.semanticType() != null) {
            node.put("semanticType", f.semanticType().id()).put("semanticShare", f.semanticShare());
        }
        var o = f.observation();
        node.put("observations", o.observations()).put("present", o.present()).put("missing", o.missing())
                .put("null", o.nulls()).put("blank", o.blanks()).put("usable", o.usable())
                .put("coverage", round(o.coverage()));
        boolean scalar = o.usable() > 0;
        if (scalar) {
            node.put("distinct", f.distinct()).put("distinctExact", f.distinctExact()).put("duplicates", f.duplicates())
                    .put("uniqueness", round(f.uniqueness()));
        }
        text(node, "minimum", f.minimum());
        text(node, "maximum", f.maximum());
        if (scalar) {
            node.put("minLength", f.minLength()).put("maxLength", f.maxLength());
        }
        node.set("types", counts(f.types()));
        if (scalar) {
            node.set("patterns", counts(f.patterns()));
        }
        if (!f.frequent().isEmpty()) {
            node.set("frequent", counts(f.frequent()));
        }
        text(node, "dateOrder", f.dateOrder());
        text(node, "sensitivity", f.sensitivity());
        text(node, "withheld", f.withheld());
        if (!f.notes().isEmpty()) {
            node.set("notes", strings(f.notes()));
        }
        return node;
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }

    /** Counts as a list, so the order means something in every language. */
    private static ArrayNode counts(Map<String, Long> counts) {
        ArrayNode list = JSON.arrayNode();
        counts.forEach((value, n) -> list.addObject().put("value", value).put("count", n));
        return list;
    }

    public static ArrayNode strings(Collection<String> values) {
        ArrayNode list = JSON.arrayNode();
        values.forEach(list::add);
        return list;
    }

    private static void text(ObjectNode node, String name, String value) {
        if (value != null) {
            node.put(name, value);
        }
    }

    // ---------- reading ----------

    /** Reads a bare model, or the result of another command that holds one. Problems are added as errors. */
    public static SemanticModel read(Datum document, Diagnostics problems) {
        Datum d = document;
        if (d instanceof Obj o && o.fields().get("result") instanceof Obj inner) {
            d = inner;
        }
        if (!(d instanceof Obj root)) {
            throw new InputException("not-a-model", "a model is an object with a contract and entities");
        }
        String contract = string(root, "contract");
        if (!SemanticModel.CONTRACT.equals(contract)) {
            throw new InputException("contract", contract == null ? "the model has no contract; expected " + SemanticModel.CONTRACT
                    : "this model's contract is not " + SemanticModel.CONTRACT);
        }
        List<EntityDefinition> entities = new ArrayList<>();
        for (Obj e : objects(root, "entities", problems)) {
            String name = required(e, "name", "entities", problems);
            List<PropertyDefinition> properties = new ArrayList<>();
            for (Obj p : objects(e, "properties", problems)) {
                properties.add(readProperty(p, name, problems));
            }
            entities.add(new EntityDefinition(name, string(e, "source"), string(e, "description"), basis(e), properties));
        }
        List<RelationshipDefinition> relationships = new ArrayList<>();
        for (Obj r : objects(root, "relationships", problems)) {
            String name = required(r, "name", "relationships", problems);
            String cardinality = string(r, "cardinality");
            if (cardinality != null && !List.of("one", "zero-or-one", "many").contains(cardinality)) {
                problems.add(Diagnostic.error("invalid-cardinality", "cardinality is one, zero-or-one or many", "relationship " + name));
            }
            relationships.add(new RelationshipDefinition(name, "contains".equals(string(r, "kind"))
                    ? RelationshipDefinition.Kind.CONTAINS : RelationshipDefinition.Kind.REFERENCE,
                    required(r, "from", "relationship " + name, problems), list(r, "fromProperties"),
                    required(r, "to", "relationship " + name, problems), list(r, "toProperties"),
                    cardinality == null ? "zero-or-one" : cardinality, basis(r), readConfidence(r), evidence(r),
                    list(r, "limitations")));
        }
        List<ConstraintDefinition> constraints = new ArrayList<>();
        for (Obj c : objects(root, "constraints", problems)) {
            String kind = required(c, "kind", "constraints", problems);
            var known = ConstraintDefinition.Kind.of(kind);
            if (known.isEmpty()) {
                problems.add(Diagnostic.error("invalid-constraint", "there is no constraint kind '" + kind + "'", null));
                continue;
            }
            constraints.add(new ConstraintDefinition(known.get(), required(c, "entity", "constraints", problems),
                    list(c, "properties"), list(c, "values"), string(c, "expression")));
        }
        List<Inference> inferences = new ArrayList<>();
        for (Obj i : objects(root, "inferences", problems)) {
            Confidence confidence = readConfidence(i);
            inferences.add(new Inference(required(i, "kind", "inferences", problems), required(i, "entity", "inferences", problems),
                    list(i, "properties"), list(i, "values"), string(i, "claim") == null ? "" : string(i, "claim"),
                    confidence == null ? new Confidence(0) : confidence, evidence(i), list(i, "limitations")));
        }
        String name = string(root, "name");
        return new SemanticModel(name == null ? "Model" : name, entities, relationships, constraints, inferences,
                List.of(), Map.of(), null);
    }

    private static PropertyDefinition readProperty(Obj p, String entity, Diagnostics problems) {
        String name = required(p, "name", entity, problems);
        String at = entity + "." + name;
        String type = string(p, "type");
        PhysicalType physical = PhysicalType.of(type == null ? "unknown" : type).orElse(null);
        if (physical == null) {
            problems.add(Diagnostic.error("invalid-type", "there is no type '" + type + "'", at));
            physical = PhysicalType.UNKNOWN;
        }
        String meaning = string(p, "semanticType");
        SemanticType semantic = meaning == null ? null : SemanticType.of(meaning).orElse(null);
        if (meaning != null && semantic == null) {
            problems.add(Diagnostic.error("invalid-semantic-type", "there is no semantic type '" + meaning + "'", at));
        }
        return new PropertyDefinition(name, string(p, "source"), physical, semantic, "true".equals(string(p, "repeated")),
                string(p, "required") == null ? null : Boolean.valueOf(string(p, "required")), integer(p, "length", at, problems),
                integer(p, "precision", at, problems), integer(p, "scale", at, problems), string(p, "default"),
                string(p, "description"), basis(p));
    }

    /** Somebody who writes a model by hand is declaring it, so that is what a missing basis means. */
    private static Basis basis(Obj o) {
        return "inferred".equals(string(o, "basis")) ? Basis.INFERRED : Basis.DECLARED;
    }

    private static Confidence readConfidence(Obj o) {
        try {
            return o.fields().get("confidence") instanceof Obj c && string(c, "score") != null
                    ? new Confidence(Double.parseDouble(string(c, "score"))) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<Evidence> evidence(Obj o) {
        return o.fields().get("evidence") instanceof Arr a ? a.items().stream().filter(Obj.class::isInstance).map(Obj.class::cast)
                .map(e -> Evidence.of(string(e, "fact"), string(e, "value"))).toList() : List.of();
    }

    private static Integer integer(Obj o, String name, String at, Diagnostics problems) {
        String text = string(o, name);
        if (text == null) {
            return null;
        }
        try {
            int value = Integer.parseInt(text);
            if (value >= 0) {
                return value;
            }
        } catch (NumberFormatException e) {
            // reported below with the negative ones
        }
        problems.add(Diagnostic.error("invalid-" + name, name + " has to be a whole number, zero or more", at));
        return null;
    }

    private static String required(Obj o, String name, String at, Diagnostics problems) {
        String value = string(o, name);
        if (value == null || value.isBlank()) {
            problems.add(Diagnostic.error("missing-" + name, "'" + name + "' is missing", at));
            return "";
        }
        return value;
    }

    static String string(Obj o, String name) {
        return o.fields().get(name) instanceof Leaf l && !l.isNull() ? l.text() : null;
    }

    static List<String> list(Obj o, String name) {
        return o.fields().get(name) instanceof Arr a ? a.items().stream().filter(Leaf.class::isInstance)
                .map(i -> ((Leaf) i).text()).toList() : List.of();
    }

    private static List<Obj> objects(Obj o, String name, Diagnostics problems) {
        Datum value = o.fields().get(name);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof Arr a) || !a.items().stream().allMatch(Obj.class::isInstance)) {
            problems.add(Diagnostic.error("invalid-" + name, "'" + name + "' has to be a list of objects", null));
            return List.of();
        }
        return a.items().stream().map(Obj.class::cast).toList();
    }
}
