package io.joshuasalcedo.semantic.model;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** How a value is represented, whatever it means. */
public enum PhysicalType {
    STRING, INTEGER, DECIMAL, BOOLEAN, DATE, TIME, TIMESTAMP, UUID, BINARY, JSON,
    /** Not enough evidence to say. */
    UNKNOWN;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<PhysicalType> of(String id) {
        return Arrays.stream(values()).filter(t -> t.id().equalsIgnoreCase(id)).findFirst();
    }
}
