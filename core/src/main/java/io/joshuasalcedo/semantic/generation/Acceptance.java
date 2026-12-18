package io.joshuasalcedo.semantic.generation;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.Confidence;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Inference;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.List;

/** Turns suggestions into rules, only when the caller asks, only from the confidence named, and saying which. */
public final class Acceptance {

    private Acceptance() {}

    public static SemanticModel accept(SemanticModel model, String level, List<String> assumptions) {
        int least = Confidence.rank(level);
        List<EntityDefinition> entities = new ArrayList<>(model.entities());
        List<ConstraintDefinition> constraints = new ArrayList<>(model.constraints());
        List<Inference> left = new ArrayList<>();
        for (Inference i : model.inferences()) {
            boolean take = Confidence.rank(i.confidence().level()) >= least;
            String at = i.entity() + "." + String.join(", ", i.properties());
            if (take && i.kind().equals("required")) {
                entities.replaceAll(e -> e.name().equals(i.entity()) ? require(e, i.properties().getFirst()) : e);
            } else if (take && i.kind().equals("enum") && !i.values().isEmpty()) {
                constraints.add(new ConstraintDefinition(Kind.ENUM, i.entity(), i.properties(), i.values(), null));
            } else if (take && i.kind().equals("candidateKey")) {
                boolean keyed = constraints.stream().anyMatch(c -> c.kind() == Kind.PRIMARY_KEY && c.entity().equals(i.entity()));
                constraints.add(ConstraintDefinition.key(keyed ? Kind.UNIQUE : Kind.PRIMARY_KEY, i.entity(), i.properties()));
            } else {
                left.add(i);
                continue;
            }
            assumptions.add("accepted as a rule: " + at + " " + i.claim() + " (" + i.confidence().level() + " confidence)");
        }
        List<RelationshipDefinition> relationships = new ArrayList<>();
        for (RelationshipDefinition r : model.relationships()) {
            boolean take = r.basis() == Basis.INFERRED && r.kind() == RelationshipDefinition.Kind.REFERENCE
                    && r.confidence() != null && Confidence.rank(r.confidence().level()) >= least;
            relationships.add(!take ? r : RelationshipDefinition.declared(r.name(), r.from(), r.fromProperties(), r.to(),
                    r.toProperties(), r.cardinality()));
            if (take) {
                assumptions.add("accepted as a rule: " + r.from() + "." + String.join(", ", r.fromProperties()) + " references "
                        + r.to() + " (" + r.confidence().level() + " confidence)");
            }
        }
        return new SemanticModel(model.name(), entities, relationships, constraints, left, model.values(),
                model.observations(), model.sampling());
    }

    private static EntityDefinition require(EntityDefinition e, String property) {
        List<PropertyDefinition> properties = e.properties().stream()
                .map(p -> p.name().equals(property) && p.required() == null ? p.withRequired(true) : p).toList();
        return new EntityDefinition(e.name(), e.source(), e.description(), e.basis(), properties);
    }
}
