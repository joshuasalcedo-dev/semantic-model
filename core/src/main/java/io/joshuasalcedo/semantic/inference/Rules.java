package io.joshuasalcedo.semantic.inference;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Inference;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.Observation;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Lays rules the caller states over an inferred model. A stated rule wins: the suggestion it answers is dropped, and
 * when the sample breaks it that is reported, not resolved.
 */
public final class Rules {

    private Rules() {}

    public static SemanticModel apply(SemanticModel inferred, SemanticModel rules, Diagnostics diagnostics) {
        List<EntityDefinition> entities = new ArrayList<>(inferred.entities());
        List<ConstraintDefinition> constraints = new ArrayList<>(inferred.constraints());
        List<Inference> inferences = new ArrayList<>(inferred.inferences());
        for (EntityDefinition stated : rules.entities()) {
            Optional<EntityDefinition> match = entities.stream().filter(e -> same(e.name(), stated.name())).findFirst();
            if (match.isEmpty()) {
                diagnostics.warning("unmatched-rule", "the rules describe an entity the data does not have", stated.name());
                continue;
            }
            EntityDefinition entity = match.get();
            List<PropertyDefinition> properties = new ArrayList<>(entity.properties());
            for (PropertyDefinition rule : stated.properties()) {
                int at = index(properties, rule.name());
                if (at < 0) {
                    diagnostics.warning("unmatched-rule", "the rules describe a property the data does not have",
                            entity.name() + "." + rule.name());
                    properties.add(rule);
                    continue;
                }
                PropertyDefinition seen = properties.get(at);
                if (rule.basis() == Basis.DECLARED) {
                    properties.set(at, new PropertyDefinition(seen.name(), seen.source(), rule.type(),
                            rule.semanticType() == null ? seen.semanticType() : rule.semanticType(), rule.repeated(),
                            rule.required(), rule.length(), rule.precision(), rule.scale(), rule.defaultValue(),
                            rule.description(), Basis.DECLARED));
                    if (rule.type() != seen.type()) {
                        diagnostics.warning("rule-conflict", "declared as " + rule.type().id() + ", but the sample looks like "
                                + seen.type().id(), entity.name() + "." + seen.name());
                    }
                }
                if (rule.required() != null) {
                    drop(inferences, entity.name(), seen.name(), Set.of("required", "nullable"));
                    if (rule.required()) {
                        checkPresence(inferred, entity.name(), seen, diagnostics);
                    }
                }
            }
            entities.set(entities.indexOf(entity), new EntityDefinition(entity.name(), entity.source(),
                    stated.description(), entity.basis(), properties));
            rules.constraints().stream().filter(c -> c.entity().equals(stated.name())).forEach(c -> {
                List<String> names = c.properties().stream().map(p -> {
                    int at = index(properties, p);
                    return at < 0 ? p : properties.get(at).name();
                }).toList();
                constraints.add(new ConstraintDefinition(c.kind(), entity.name(), names, c.values(), c.expression()));
                for (String name : names) {
                    drop(inferences, entity.name(), name, c.kind() == Kind.ENUM ? Set.of("enum")
                            : c.kind() == Kind.PRIMARY_KEY || c.kind() == Kind.UNIQUE ? Set.of("candidateKey", "unique") : Set.of());
                }
            });
        }
        List<RelationshipDefinition> relationships = new ArrayList<>(inferred.relationships());
        for (RelationshipDefinition r : rules.relationships()) {
            if (r.basis() == Basis.DECLARED) {
                relationships.removeIf(i -> same(i.from(), r.from()) && i.fromProperties().equals(r.fromProperties()));
                relationships.add(r);
            }
        }
        return new SemanticModel(inferred.name(), entities, relationships, constraints, inferences, inferred.values(),
                inferred.observations(), inferred.sampling());
    }

    private static void checkPresence(SemanticModel model, String entity, PropertyDefinition property, Diagnostics diagnostics) {
        model.observations().getOrDefault(entity, List.of()).stream()
                .filter(f -> f.path().equals(property.sourceName())).findFirst().ifPresent(f -> {
                    Observation o = f.observation();
                    if (o.usable() < o.observations()) {
                        diagnostics.warning("rule-conflict", "declared required, but " + (o.observations() - o.usable())
                                + " of " + o.observations() + " records have no value", entity + "." + property.name());
                    }
                });
    }

    private static void drop(List<Inference> inferences, String entity, String property, Set<String> kinds) {
        inferences.removeIf(i -> i.entity().equals(entity) && i.properties().equals(List.of(property)) && kinds.contains(i.kind()));
    }

    private static int index(List<PropertyDefinition> properties, String name) {
        for (int i = 0; i < properties.size(); i++) {
            if (same(properties.get(i).name(), name) || properties.get(i).sourceName().equals(name)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean same(String a, String b) {
        return Names.snake(Names.singular(a)).equals(Names.snake(Names.singular(b)));
    }
}
