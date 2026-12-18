package io.joshuasalcedo.semantic.comparison;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** What changed between two models, and whether data and programs made for the first still work with the second. */
public final class ModelComparison {

    private final SemanticModel before;
    private final SemanticModel after;
    private final List<Change> changes = new ArrayList<>();

    private ModelComparison(SemanticModel before, SemanticModel after) {
        this.before = before;
        this.after = after;
    }

    public static List<Change> compare(SemanticModel before, SemanticModel after) {
        return new ModelComparison(before, after).run();
    }

    private List<Change> run() {
        Map<String, EntityDefinition> old = byKey(before);
        Map<String, EntityDefinition> now = byKey(after);
        Map<String, String> renamed = new HashMap<>(); // old entity name to new
        List<EntityDefinition> gone = new ArrayList<>();
        old.forEach((key, e) -> {
            EntityDefinition match = now.get(key);
            if (match == null) {
                gone.add(e);
                changes.add(Change.confirmed("entity-removed", e.name(), e.name(), null, "breaking", "nothing describes it any more"));
            } else {
                renamed.put(e.name(), match.name());
                entity(e, match);
            }
        });
        for (var entry : now.entrySet()) {
            if (old.containsKey(entry.getKey())) {
                continue;
            }
            EntityDefinition e = entry.getValue();
            changes.add(Change.confirmed("entity-added", e.name(), null, e.name(), "compatible", "nothing used it before"));
            gone.stream().filter(g -> overlap(g, e) >= 0.6).findFirst().ifPresent(g -> changes.add(Change.speculative(
                    "possible-rename", g.name(), g.name(), e.name(), "the removed and the added entity share most properties")));
        }
        constraints(renamed);
        relationships(renamed);
        return changes;
    }

    private static Map<String, EntityDefinition> byKey(SemanticModel model) {
        Map<String, EntityDefinition> out = new LinkedHashMap<>();
        model.entities().forEach(e -> out.putIfAbsent(Names.snake(Names.singular(e.name())), e));
        return out;
    }

    private static Set<String> names(EntityDefinition e) {
        return e.properties().stream().map(p -> Names.snake(p.name())).collect(Collectors.toSet());
    }

    private static double overlap(EntityDefinition a, EntityDefinition b) {
        Set<String> shared = new HashSet<>(names(a));
        shared.retainAll(names(b));
        return (double) shared.size() / Math.max(1, Math.max(a.properties().size(), b.properties().size()));
    }

    private void entity(EntityDefinition a, EntityDefinition b) {
        Map<String, PropertyDefinition> old = new LinkedHashMap<>();
        Map<String, PropertyDefinition> now = new LinkedHashMap<>();
        a.properties().forEach(p -> old.putIfAbsent(Names.snake(p.name()), p));
        b.properties().forEach(p -> now.putIfAbsent(Names.snake(p.name()), p));
        List<PropertyDefinition> removed = new ArrayList<>();
        old.forEach((key, p) -> {
            String path = a.name() + "." + p.name();
            PropertyDefinition match = now.get(key);
            if (match == null) {
                removed.add(p);
                changes.add(Change.confirmed("property-removed", path, p.type().id(), null, "breaking", "readers of it find nothing"));
                return;
            }
            property(path, a, p, b, match);
        });
        now.forEach((key, p) -> {
            if (old.containsKey(key)) {
                return;
            }
            boolean required = required(b, p);
            changes.add(Change.confirmed("property-added", b.name() + "." + p.name(), null, p.type().id(),
                    required && p.defaultValue() == null ? "breaking" : "compatible", required && p.defaultValue() == null
                            ? "it is required, and existing records do not have it" : "existing records remain valid without it"));
            removed.stream().filter(r -> r.type() == p.type() && similar(r.name(), p.name())).findFirst()
                    .ifPresent(r -> changes.add(Change.speculative("possible-rename", a.name() + "." + r.name(), r.name(), p.name(),
                            "removed and added with the same type and similar names; nothing in the input proves it")));
        });
    }

    private boolean required(EntityDefinition e, PropertyDefinition p) {
        SemanticModel model = after.entities().contains(e) ? after : before;
        return Boolean.TRUE.equals(p.required()) || model.primaryKey(e.name()).contains(p.name());
    }

    /** Names that share a word, or most of their letters. */
    private static boolean similar(String a, String b) {
        Set<String> words = new HashSet<>(List.of(Names.snake(a).split("_")));
        words.retainAll(java.util.Arrays.stream(Names.snake(b).split("_")).filter(w -> w.length() > 2).collect(Collectors.toSet()));
        return !words.isEmpty() || Names.distance(Names.snake(a), Names.snake(b)) * 2 <= Math.max(a.length(), b.length());
    }

    private void property(String path, EntityDefinition ea, PropertyDefinition a, EntityDefinition eb, PropertyDefinition b) {
        if (!a.name().equals(b.name())) {
            changes.add(Change.confirmed("spelling-changed", path, a.name(), b.name(), "review", "only the case or separators differ"));
        }
        boolean sampled = a.basis() == Basis.INFERRED || b.basis() == Basis.INFERRED;
        if (a.type() != b.type() || a.repeated() != b.repeated()) {
            boolean unknown = a.type() == PhysicalType.UNKNOWN || b.type() == PhysicalType.UNKNOWN;
            boolean wider = a.repeated() == b.repeated() && (a.type() == PhysicalType.INTEGER && b.type() == PhysicalType.DECIMAL
                    || a.type() == PhysicalType.DATE && b.type() == PhysicalType.TIMESTAMP);
            String reason = unknown ? "one side had no values to tell the type from" : wider ? "every old value fits the new type;"
                    + " readers that expect the narrower one may not cope" : "old values may not fit, and readers expect the old type";
            changes.add(Change.confirmed("type-changed", path, type(a), type(b), unknown || wider ? "review" : "breaking",
                    sampled ? reason + "; judged from samples" : reason));
        }
        if (a.semanticType() != b.semanticType() && a.semanticType() != null && b.semanticType() != null) {
            changes.add(Change.speculative("meaning-changed", path, a.semanticType().id(), b.semanticType().id(), "the values look like something else"));
        }
        boolean wasRequired = required(ea, a);
        boolean isRequired = required(eb, b);
        if (wasRequired != isRequired) {
            changes.add(Change.confirmed("nullability-changed", path, wasRequired ? "required" : "optional",
                    isRequired ? "required" : "optional", isRequired ? "breaking" : "review", isRequired
                            ? "existing records without it become invalid" : "readers may now meet records without it"));
        } else if (a.basis() == Basis.INFERRED && b.basis() == Basis.INFERRED) {
            String was = suggested(before, ea.name(), a.name());
            String is = suggested(after, eb.name(), b.name());
            if (was != null && is != null && !was.equals(is)) {
                changes.add(Change.speculative("nullability-drift", path, was, is, "the samples differ; no rule was declared"));
            }
        }
        if (a.length() != null || b.length() != null) {
            long was = a.length() == null ? Long.MAX_VALUE : a.length();
            long is = b.length() == null ? Long.MAX_VALUE : b.length();
            if (was != is && a.type() == b.type()) {
                changes.add(Change.confirmed("length-changed", path, a.length() == null ? "unlimited" : a.length(),
                        b.length() == null ? "unlimited" : b.length(), is < was ? "breaking" : "compatible",
                        is < was ? "longer existing values no longer fit" : "existing values still fit"));
            }
        }
        if (a.type() == b.type() && (!java.util.Objects.equals(a.precision(), b.precision()) || !java.util.Objects.equals(a.scale(), b.scale()))) {
            changes.add(Change.confirmed("precision-changed", path, digits(a), digits(b), narrower(a, b) ? "breaking" : "compatible",
                    narrower(a, b) ? "existing values may be rounded or refused" : "existing values still fit"));
        }
        if (a.basis() == Basis.DECLARED && b.basis() == Basis.DECLARED && !java.util.Objects.equals(a.defaultValue(), b.defaultValue())) {
            changes.add(Change.confirmed("default-changed", path, a.defaultValue(), b.defaultValue(), "review", "new records that leave it out differ"));
        }
    }

    private static boolean narrower(PropertyDefinition a, PropertyDefinition b) {
        if (b.precision() == null) {
            return false;
        }
        int scaleA = a.scale() == null ? 0 : a.scale();
        int scaleB = b.scale() == null ? 0 : b.scale();
        return a.precision() == null || scaleB < scaleA || b.precision() - scaleB < a.precision() - scaleA;
    }

    private static String digits(PropertyDefinition p) {
        return p.precision() == null ? "any" : p.precision() + "," + (p.scale() == null ? 0 : p.scale());
    }

    private static String type(PropertyDefinition p) {
        return p.type().id() + (p.repeated() ? "[]" : "");
    }

    private static String suggested(SemanticModel model, String entity, String property) {
        return model.inferences().stream().filter(i -> i.entity().equals(entity) && i.properties().equals(List.of(property)))
                .map(io.joshuasalcedo.semantic.model.Inference::kind).filter(k -> k.equals("required") || k.equals("nullable")).findFirst().orElse(null);
    }

    private record RuleKey(Kind kind, String entity, TreeSet<String> properties, String expression) {}

    private static Map<RuleKey, ConstraintDefinition> rules(SemanticModel model) {
        Map<RuleKey, ConstraintDefinition> out = new LinkedHashMap<>();
        for (ConstraintDefinition c : model.constraints()) {
            TreeSet<String> names = new TreeSet<>(c.properties().stream().map(Names::snake).toList());
            out.putIfAbsent(new RuleKey(c.kind(), Names.snake(Names.singular(c.entity())), names,
                    c.kind() == Kind.CHECK ? c.expression() : null), c);
        }
        return out;
    }

    private void constraints(Map<String, String> renamed) {
        Map<RuleKey, ConstraintDefinition> old = rules(before);
        Map<RuleKey, ConstraintDefinition> now = rules(after);
        old.forEach((key, c) -> {
            ConstraintDefinition match = now.get(key);
            String path = path(c);
            if (match == null && renamed.containsKey(c.entity())) {
                changes.add(Change.confirmed("constraint-removed", path, c.kind().id(), null, "review",
                        "existing records stay valid; readers that rely on the rule may not cope"));
            } else if (match != null && !c.values().equals(match.values())) {
                values(path, c, match);
            }
        });
        now.forEach((key, c) -> {
            if (!old.containsKey(key) && renamed.containsValue(c.entity())) {
                changes.add(Change.confirmed("constraint-added", path(c), null, c.kind().id(), "breaking", "existing records may break the new rule"));
            }
        });
    }

    private static String path(ConstraintDefinition c) {
        return c.entity() + (c.properties().isEmpty() ? "" : "." + String.join(", ", c.properties()));
    }

    private void values(String path, ConstraintDefinition a, ConstraintDefinition b) {
        if (a.kind() == Kind.ENUM) {
            Set<String> lost = new TreeSet<>(a.values());
            lost.removeAll(b.values());
            Set<String> gained = new TreeSet<>(b.values());
            gained.removeAll(a.values());
            if (!lost.isEmpty()) {
                changes.add(Change.confirmed("enum-values-removed", path, String.join(", ", lost), null, "breaking", "existing records may have them"));
            }
            if (!gained.isEmpty()) {
                changes.add(Change.confirmed("enum-values-added", path, null, String.join(", ", gained), "review", "readers may not expect them"));
            }
            return;
        }
        boolean tighter = true;
        if (a.kind() != Kind.PATTERN) {
            int order = new java.math.BigDecimal(b.value()).compareTo(new java.math.BigDecimal(a.value()));
            tighter = a.kind() == Kind.MINIMUM ? order > 0 : order < 0;
        }
        changes.add(Change.confirmed("constraint-changed", path, a.kind().id() + " " + a.value(), b.kind().id() + " " + b.value(),
                tighter ? "breaking" : "compatible", tighter ? "existing records may break the new rule" : "the new rule allows more"));
    }

    private static String key(RelationshipDefinition r) {
        return r.kind() + ":" + Names.snake(r.from()) + ":" + Names.snake(r.kind() == RelationshipDefinition.Kind.CONTAINS
                ? r.name() : String.join(",", r.fromProperties()));
    }

    private void relationships(Map<String, String> renamed) {
        Map<String, RelationshipDefinition> old = new LinkedHashMap<>();
        Map<String, RelationshipDefinition> now = new LinkedHashMap<>();
        before.relationships().forEach(r -> old.putIfAbsent(key(r), r));
        after.relationships().forEach(r -> now.putIfAbsent(key(r), r));
        old.forEach((key, r) -> {
            String path = r.from() + "." + r.name();
            RelationshipDefinition match = now.get(key);
            boolean guess = r.kind() == RelationshipDefinition.Kind.REFERENCE && (r.basis() == Basis.INFERRED
                    || match != null && match.basis() == Basis.INFERRED);
            if (match == null) {
                if (renamed.containsKey(r.from())) {
                    changes.add(guess ? Change.speculative("relationship-removed", path, r.to(), null, "it was only suggested by a sample")
                            : Change.confirmed("relationship-removed", path, r.to(), null, "breaking", "nothing links the two any more"));
                }
                return;
            }
            if (!Names.snake(Names.singular(r.to())).equals(Names.snake(Names.singular(match.to())))) {
                changes.add(Change.confirmed("relationship-target-changed", path, r.to(), match.to(), "breaking", "existing links point elsewhere"));
            }
            if (!r.cardinality().equals(match.cardinality())) {
                boolean shape = r.cardinality().equals("many") || match.cardinality().equals("many");
                changes.add(Change.confirmed("cardinality-changed", path, r.cardinality(), match.cardinality(),
                        shape ? "breaking" : "review", shape ? "one became a list, or a list became one" : "whether it is always there changed"));
            }
        });
        now.forEach((key, r) -> {
            if (!old.containsKey(key) && renamed.containsValue(r.from())) {
                String path = r.from() + "." + r.name();
                changes.add(r.kind() == RelationshipDefinition.Kind.REFERENCE && r.basis() == Basis.INFERRED
                        ? Change.speculative("relationship-added", path, null, r.to(), "suggested by a sample")
                        : Change.confirmed("relationship-added", path, null, r.to(),
                        r.kind() == RelationshipDefinition.Kind.REFERENCE ? "review" : "compatible",
                        r.kind() == RelationshipDefinition.Kind.REFERENCE ? "existing values have to exist in the target" : "existing records remain valid without it"));
            }
        });
    }

    /** How the observed values moved: coverage by ten points or more, types, ranges and categories. */
    public static List<Change> drift(SemanticModel before, SemanticModel after) {
        List<Change> out = new ArrayList<>();
        before.observations().forEach((entity, fields) -> {
            Map<String, FieldProfile> now = after.observations().getOrDefault(entity, List.of()).stream()
                    .collect(Collectors.toMap(FieldProfile::path, f -> f, (a, b) -> a));
            for (FieldProfile a : fields) {
                FieldProfile b = now.get(a.path());
                if (b == null) {
                    continue;
                }
                String path = entity + "." + a.path();
                if (Math.abs(a.observation().coverage() - b.observation().coverage()) >= 0.1) {
                    out.add(Change.speculative("coverage-drift", path, percent(a), percent(b), "share of records with a usable value"));
                }
                if (a.minimum() != null && b.minimum() != null && !(a.minimum() + a.maximum()).equals(b.minimum() + b.maximum())) {
                    out.add(Change.speculative("range-drift", path, a.minimum() + " to " + a.maximum(), b.minimum() + " to " + b.maximum(), "smallest and largest value"));
                }
                if (a.type() == PhysicalType.STRING && b.type() == PhysicalType.STRING && a.distinct() <= 10 && b.distinct() <= 10
                        && !a.frequent().isEmpty() && !b.frequent().isEmpty() && !a.frequent().keySet().equals(b.frequent().keySet())) {
                    out.add(Change.speculative("category-drift", path, String.join(", ", new TreeSet<>(a.frequent().keySet())),
                            String.join(", ", new TreeSet<>(b.frequent().keySet())), "values seen"));
                }
            }
        });
        return out;
    }

    private static String percent(FieldProfile f) {
        return Math.round(f.observation().coverage() * 100) + "%";
    }
}
