package io.joshuasalcedo.semantic.model;

/**
 * How often a path was there and usable. The denominator is {@code observations}: how many parents could have had it
 * (records for a top-level field, elements of the array for a nested one).
 */
public record Observation(long observations, long present, long nulls, long blanks, long usable) {

    public long missing() {
        return observations - present;
    }

    /** Share of observations with a usable value, 0 when nothing was observed. */
    public double coverage() {
        return observations == 0 ? 0 : (double) usable / observations;
    }
}
