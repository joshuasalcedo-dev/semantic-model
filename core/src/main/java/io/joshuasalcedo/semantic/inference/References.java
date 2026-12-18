package io.joshuasalcedo.semantic.inference;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.Confidence;
import io.joshuasalcedo.semantic.model.Evidence;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.profiling.PathNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Finds properties that hold another entity's key. The values must be there: at least 80% of the distinct ones have to
 * occur in a field that is unique in its collection, exact copies of records aside. A name that matches is support, and
 * never enough alone.
 */
final class References {

    /**
     * @param top    whether its entity is a collection of its own rather than nested in one
     * @param copies how many of the collection's records are exact copies of another
     */
    record Field(String collection, String entity, String property, PathNode node, FieldProfile profile, boolean top,
                 long copies) {}

    /** @param definition null when only the name suggests a reference and the values are not there */
    record Found(RelationshipDefinition definition, Field source, Field target) {}

    private static final double MIN_OVERLAP = 0.8;
    private static final Set<String> GENERIC = Set.of("id", "name", "code", "number", "key", "type", "status", "value",
            "title", "description", "date", "email", "label");

    private References() {}

    static List<Found> find(List<Field> fields, Diagnostics diagnostics) {
        List<Found> found = new ArrayList<>();
        List<Field> keys = fields.stream().filter(References::isKey).toList();
        for (Field source : fields) {
            if (source.profile().distinct() < 2 || source.profile().distinct() > 1_000_000 || !comparable(source)) {
                continue;
            }
            Found best = null;
            for (Field target : keys) {
                if (target == source || target.profile().type() != source.profile().type()) {
                    continue;
                }
                Found candidate = match(source, target, diagnostics);
                if (candidate != null && (best == null || score(candidate) > score(best))) {
                    best = candidate;
                }
            }
            if (best != null) {
                found.add(best);
            }
        }
        return found;
    }

    private static double score(Found f) {
        return f.definition() == null ? -1 : f.definition().confidence().score();
    }

    /** With as many values as there are different records, every record has one of its own. */
    private static boolean isKey(Field f) {
        FieldProfile p = f.profile();
        return f.top() && comparable(f) && p.distinct() <= 1_000_000 && p.distinctExact() && p.distinct() >= 2
                && p.distinct() == p.observation().observations() - f.copies();
    }

    private static boolean comparable(Field f) {
        return switch (f.profile().type()) {
            case STRING, INTEGER, UUID -> true;
            default -> false;
        };
    }

    private static Found match(Field source, Field target, Diagnostics diagnostics) {
        boolean named = named(source, target);
        long distinct = source.profile().distinct();
        long shared = source.node().overlap(target.node());
        double share = (double) shared / distinct;
        if (share < MIN_OVERLAP) {
            if (named && !source.entity().equals(target.entity())) {
                diagnostics.add(io.joshuasalcedo.semantic.model.Diagnostic.info("no-relationship", source.entity() + "."
                        + source.property() + " is named like " + target.entity() + "." + target.property() + ", but only "
                        + shared + " of its " + distinct + " distinct values occur there"));
                return new Found(null, source, target);
            }
            return null;
        }
        String property = Names.snake(source.property());
        boolean self = source.entity().equals(target.entity());
        // small integers overlap by accident, and so do two columns that both just count up
        boolean telling = source.profile().type() != PhysicalType.INTEGER
                && source.profile().minLength() != null && source.profile().minLength() >= 4
                && !GENERIC.contains(property);
        boolean pointsToId = property.endsWith("_id") && Names.snake(target.property()).equals("id") && self;
        if (!named && !telling && !pointsToId || self && !pointsToId) {
            return null;
        }
        List<Evidence> evidence = new ArrayList<>(List.of(Evidence.of("values found in target", shared + " of " + distinct),
                Evidence.of("name points to target", named), Evidence.of("target unique in sample", true)));
        if (target.copies() > 0) {
            evidence.add(Evidence.of("exact copies left out of the target", target.copies()));
        }
        List<String> limits = new ArrayList<>();
        if (shared < distinct) {
            limits.add((distinct - shared) + " distinct values have no match in the target");
        }
        if (!named) {
            limits.add("rests on shared values only; the names do not suggest it");
        }
        limits.add("overlap in a sample is not a declared foreign key");
        String name = property.matches(".+_(?:id|code|key|ref|no|number)")
                ? Names.camel(property.substring(0, property.lastIndexOf('_'))) : Names.camel(target.entity());
        boolean always = source.profile().observation().usable() == source.profile().observation().observations();
        return new Found(new RelationshipDefinition(name, RelationshipDefinition.Kind.REFERENCE, source.entity(),
                List.of(source.property()), target.entity(), List.of(target.property()), always ? "one" : "zero-or-one",
                Basis.INFERRED, Confidence.of(share * (named ? 1 : 0.6), distinct), evidence, limits), source, target);
    }

    /**
     * customerId or customer_code for Customer's id or code; or the same name when it is not a generic one. Whole
     * numbers overlap by chance, so for them the shared name has to be a key's.
     */
    private static boolean named(Field source, Field target) {
        String from = Names.snake(source.property());
        String to = Names.snake(target.property());
        String entity = Names.snake(target.entity());
        return from.equals(entity) || from.equals(entity + "_" + to) || from.endsWith("_" + entity + "_" + to)
                || from.equals(entity + "_id") && GENERIC.contains(to) || from.equals(to) && !GENERIC.contains(from)
                && (source.profile().type() != PhysicalType.INTEGER || from.matches(".+_(?:id|code|key|ref|no|number)"));
    }
}
