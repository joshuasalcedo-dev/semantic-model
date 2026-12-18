package io.joshuasalcedo.semantic.model;

/** One fact behind an inference, such as {@code usable = 2 of 3}. Never a raw value. */
public record Evidence(String fact, String value) {
    public static Evidence of(String fact, Object value) {
        return new Evidence(fact, String.valueOf(value));
    }
}
