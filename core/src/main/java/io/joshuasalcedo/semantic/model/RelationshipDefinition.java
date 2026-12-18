package io.joshuasalcedo.semantic.model;

import java.util.List;

/**
 * A link between two entities. CONTAINS is nesting seen in the data; REFERENCE is one property holding another's key.
 *
 * @param cardinality how many targets one source has: {@code one}, {@code zero-or-one} or {@code many}
 * @param confidence  null when declared
 */
public record RelationshipDefinition(String name, Kind kind, String from, List<String> fromProperties, String to,
                                     List<String> toProperties, String cardinality, Basis basis, Confidence confidence,
                                     List<Evidence> evidence, List<String> limitations) {

    public enum Kind {
        CONTAINS, REFERENCE;

        public String id() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public static RelationshipDefinition declared(String name, String from, List<String> fromProperties, String to,
                                                  List<String> toProperties, String cardinality) {
        return new RelationshipDefinition(name, Kind.REFERENCE, from, fromProperties, to, toProperties, cardinality,
                Basis.DECLARED, null, List.of(), List.of());
    }
}
