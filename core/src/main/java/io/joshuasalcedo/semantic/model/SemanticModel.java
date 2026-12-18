package io.joshuasalcedo.semantic.model;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The tool's own model. Four things are kept apart: {@code constraints} were declared, {@code inferences} are
 * suggestions, {@code observations} are counts, and generated artifacts are not in here at all.
 */
public record SemanticModel(String name, List<EntityDefinition> entities, List<RelationshipDefinition> relationships,
                            List<ConstraintDefinition> constraints, List<Inference> inferences,
                            List<ValueDefinition> values, Map<String, List<FieldProfile>> observations,
                            Sampling sampling) {

    public static final String CONTRACT = "semantic-model/1";

    public Optional<EntityDefinition> entity(String name) {
        return entities.stream().filter(e -> e.name().equals(name)).findFirst();
    }

    public Stream<ConstraintDefinition> constraints(String entity, ConstraintDefinition.Kind kind) {
        return constraints.stream().filter(c -> c.kind() == kind && c.entity().equals(entity));
    }

    public Optional<ConstraintDefinition> constraint(String entity, String property, ConstraintDefinition.Kind kind) {
        return constraints(entity, kind).filter(c -> c.properties().equals(List.of(property))).findFirst();
    }

    public List<String> primaryKey(String entity) {
        return constraints(entity, ConstraintDefinition.Kind.PRIMARY_KEY).findFirst()
                .map(ConstraintDefinition::properties).orElse(List.of());
    }
}
