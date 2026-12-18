package io.joshuasalcedo.semantic.model;

/**
 * Which records were looked at.
 *
 * @param method     {@code all}, {@code head}, {@code reservoir} or {@code truncated}
 * @param analyzed   records profiled
 * @param read       records read
 * @param population records in the input, or null when reading stopped before its end
 */
public record Sampling(String method, long analyzed, long read, Long population) {

    public boolean complete() {
        return population != null && population == analyzed;
    }
}
