package io.joshuasalcedo.semantic.model;

import java.util.List;
import java.util.Optional;

public record EntityDefinition(String name, String source, String description, Basis basis,
                               List<PropertyDefinition> properties) {

    public Optional<PropertyDefinition> property(String name) {
        return properties.stream().filter(p -> p.name().equals(name)).findFirst();
    }

    public String sourceName() {
        return source == null ? name : source;
    }
}
