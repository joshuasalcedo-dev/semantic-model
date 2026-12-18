package io.joshuasalcedo.semantic.validation;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Checks that a model is consistent with itself. It cannot say whether the model is right about the world. */
public final class ModelValidator {

    private final SemanticModel model;
    private final List<Diagnostic> findings = new ArrayList<>();

    private ModelValidator(SemanticModel model) {
        this.model = model;
    }

    public static List<Diagnostic> validate(SemanticModel model) {
        return new ModelValidator(model).run();
    }

    private void error(String code, String message, String at) {
        findings.add(Diagnostic.error(code, message, at));
    }

    private void warn(String code, String message, String at) {
        findings.add(Diagnostic.warning(code, message, at));
    }

    private List<Diagnostic> run() {
        if (model.entities().isEmpty()) {
            error("no-entities", "the model has no entities", null);
        }
        Map<String, String> names = new HashMap<>();
        for (EntityDefinition e : model.entities()) {
            name(names, e.name(), "entity", null);
            if (e.properties().isEmpty() && model.relationships().stream().noneMatch(r -> r.from().equals(e.name()))) {
                warn("empty-entity", "the entity has no properties", e.name());
            }
            Map<String, String> properties = new HashMap<>();
            for (PropertyDefinition p : e.properties()) {
                name(properties, p.name(), "property", e.name());
                if (p.scale() != null && p.precision() != null && p.scale() > p.precision()) {
                    error("invalid-scale", "scale is larger than precision", e.name() + "." + p.name());
                }
            }
            model.relationships().stream().filter(r -> r.from().equals(e.name()) && r.kind() == RelationshipDefinition.Kind.CONTAINS)
                    .forEach(r -> name(properties, r.name(), "nested entity", e.name()));
            if (model.constraints(e.name(), Kind.PRIMARY_KEY).count() > 1) {
                error("several-primary-keys", "an entity has one primary key", e.name());
            }
        }
        model.constraints().forEach(this::constraint);
        model.relationships().forEach(this::relationship);
        return findings;
    }

    private void name(Map<String, String> scope, String name, String what, String in) {
        if (name.isBlank()) {
            return; // reported when it was read
        }
        String at = in == null ? name : in + "." + name;
        if (Names.snake(name).isEmpty()) {
            error("invalid-name", "a " + what + " name needs a letter or a digit", at);
            return;
        }
        if (!Names.isIdentifier(name)) {
            warn("invalid-name", "not an identifier, so generated source spells the " + what + " differently", at);
        }
        String before = scope.putIfAbsent(Names.snake(name), name);
        if (before != null && before.equals(name)) {
            error("duplicate-" + what.replace(' ', '-'), "the name is used twice", at);
        } else if (before != null) {
            error("name-collision", "'" + before + "' and '" + name + "' become the same name in SQL and Java", at);
        }
    }

    private Optional<PropertyDefinition> property(String entity, String name) {
        return model.entity(entity).flatMap(e -> e.property(name)
                .or(() -> e.properties().stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst()));
    }

    private void constraint(ConstraintDefinition c) {
        if (model.entity(c.entity()).isEmpty()) {
            error("missing-entity", "a " + c.kind().id() + " rule names an entity the model does not have", c.entity());
            return;
        }
        if (c.properties().isEmpty() && c.kind() != Kind.CHECK) {
            error("invalid-constraint", "a " + c.kind().id() + " rule names no property", c.entity());
        }
        if (new HashSet<>(c.properties()).size() < c.properties().size()) {
            error("invalid-constraint", "a " + c.kind().id() + " rule names a property twice", c.entity());
        }
        for (String name : c.properties()) {
            String at = c.entity() + "." + name;
            Optional<PropertyDefinition> found = property(c.entity(), name);
            if (found.isEmpty()) {
                error("unknown-property", "a " + c.kind().id() + " rule names a property the entity does not have", at);
                continue;
            }
            PhysicalType type = found.get().type();
            switch (c.kind()) {
                case PRIMARY_KEY -> {
                    if (Boolean.FALSE.equals(found.get().required())) {
                        error("contradiction", "part of the primary key, yet declared optional", at);
                    }
                }
                case ENUM -> {
                    if (c.values().isEmpty()) {
                        error("invalid-constraint", "the enumeration has no values", at);
                    } else if (new HashSet<>(c.values()).size() < c.values().size()) {
                        error("invalid-constraint", "the enumeration has a value twice", at);
                    }
                }
                case MINIMUM, MAXIMUM -> limit(c, type, at);
                case PATTERN -> {
                    try {
                        java.util.regex.Pattern.compile(c.value() == null ? "(" : c.value());
                    } catch (java.util.regex.PatternSyntaxException e) {
                        error("invalid-constraint", "the pattern is not a valid regular expression", at);
                    }
                }
                default -> { }
            }
        }
    }

    private void limit(ConstraintDefinition c, PhysicalType type, String at) {
        if (type != PhysicalType.INTEGER && type != PhysicalType.DECIMAL && type != PhysicalType.UNKNOWN) {
            error("invalid-constraint", "a " + c.kind().id() + " needs a number, and the property is " + type.id(), at);
        }
        if (c.value() == null || !c.value().matches("-?\\d+(?:\\.\\d+)?")) {
            error("invalid-constraint", "the " + c.kind().id() + " is not a number", at);
            return;
        }
        if (c.kind() == Kind.MINIMUM && c.properties().size() == 1) {
            model.constraint(c.entity(), c.properties().getFirst(), Kind.MAXIMUM).map(ConstraintDefinition::value)
                    .filter(v -> v.matches("-?\\d+(?:\\.\\d+)?"))
                    .filter(v -> new java.math.BigDecimal(v).compareTo(new java.math.BigDecimal(c.value())) < 0)
                    .ifPresent(v -> error("contradiction", "the minimum is above the maximum", at));
        }
    }

    private void relationship(RelationshipDefinition r) {
        String at = r.from() + "." + r.name();
        boolean from = model.entity(r.from()).isPresent();
        if (!from) {
            error("missing-source", "the relationship starts at an entity the model does not have", at);
        }
        if (model.entity(r.to()).isEmpty()) {
            error("missing-target", "the relationship points to '" + r.to() + "', which the model does not have", at);
            return;
        }
        if (!from || r.kind() == RelationshipDefinition.Kind.CONTAINS) {
            return;
        }
        List<String> target = r.toProperties().isEmpty() ? model.primaryKey(r.to()) : r.toProperties();
        if (r.fromProperties().isEmpty() || r.fromProperties().size() != target.size()) {
            error("invalid-reference", "the two sides do not have the same number of properties", at);
            return;
        }
        for (int i = 0; i < target.size(); i++) {
            Optional<PropertyDefinition> a = property(r.from(), r.fromProperties().get(i));
            Optional<PropertyDefinition> b = property(r.to(), target.get(i));
            if (a.isEmpty() || b.isEmpty()) {
                error("unknown-property", "the relationship uses '" + (a.isEmpty() ? r.from() + "." + r.fromProperties().get(i)
                        : r.to() + "." + target.get(i)) + "', which does not exist", at);
            } else if (a.get().type() != b.get().type() && a.get().type() != PhysicalType.UNKNOWN && b.get().type() != PhysicalType.UNKNOWN) {
                error("reference-type-mismatch", "a " + a.get().type().id() + " refers to a " + b.get().type().id(), at);
            }
        }
        Set<String> wanted = Set.copyOf(target);
        if (r.basis() == Basis.DECLARED && model.constraints().stream().noneMatch(c -> c.entity().equals(r.to())
                && (c.kind() == Kind.PRIMARY_KEY || c.kind() == Kind.UNIQUE) && Set.copyOf(c.properties()).equals(wanted))) {
            warn("reference-not-unique", "the target is not declared unique, so the reference may match several records", at);
        }
    }
}
