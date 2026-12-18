package io.joshuasalcedo.semantic.model;

/**
 * A property of an entity.
 *
 * @param source       the name in the input, when it differs from {@code name}
 * @param required     declared only: true, false, or null when nobody said. A guess is an {@link Inference}
 * @param defaultValue the declared default, as written
 */
public record PropertyDefinition(String name, String source, PhysicalType type, SemanticType semanticType,
                                 boolean repeated, Boolean required, Integer length, Integer precision, Integer scale,
                                 String defaultValue, String description, Basis basis) {

    public static PropertyDefinition inferred(String name, String source, PhysicalType type, SemanticType semantic,
                                              boolean repeated) {
        return new PropertyDefinition(name, source, type, semantic, repeated, null, null, null, null, null, null,
                Basis.INFERRED);
    }

    public String sourceName() {
        return source == null ? name : source;
    }

    public PropertyDefinition withRequired(Boolean value) {
        return new PropertyDefinition(name, source, type, semanticType, repeated, value, length, precision, scale,
                defaultValue, description, basis);
    }

    public PropertyDefinition withSemantic(SemanticType value) {
        return new PropertyDefinition(name, source, type, value, repeated, required, length, precision, scale,
                defaultValue, description, basis);
    }
}
