package io.joshuasalcedo.semantic.model;

import java.util.List;
import java.util.Map;

/**
 * What was seen at one path. Counts are about the records read, not the population they came from.
 *
 * @param distinctExact  false when the field had too many values to track and {@code distinct} is a lower bound
 * @param frequent       the commonest values with their counts; empty when {@code withheld} says why
 * @param withheld       why values are not shown, or null
 * @param dateOrder      of dates such as 01/02/2026: {@code day-first}, {@code month-first}, {@code mixed},
 *                       {@code unclear}, or null when the question does not arise
 */
public record FieldProfile(String path, Observation observation, PhysicalType type, SemanticType semanticType,
                           double semanticShare, Map<String, Long> types, long distinct, boolean distinctExact,
                           String minimum, String maximum, Integer minLength, Integer maxLength,
                           Map<String, Long> patterns, Map<String, Long> frequent, String sensitivity, String withheld,
                           long leadingZeros, long numericStrings, String dateOrder, List<String> notes) {

    public long duplicates() {
        return Math.max(0, observation.usable() - distinct);
    }

    public double uniqueness() {
        return observation.usable() == 0 ? 0 : (double) distinct / observation.usable();
    }
}
