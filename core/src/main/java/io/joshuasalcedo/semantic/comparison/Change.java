package io.joshuasalcedo.semantic.comparison;

/**
 * One difference.
 *
 * @param certainty     {@code confirmed} when both inputs show it; {@code speculative} when it is a reading of them
 * @param compatibility for data and programs made for the first input: {@code breaking}, {@code review} or
 *                      {@code compatible}
 */
public record Change(String kind, String path, String before, String after, String certainty, String compatibility,
                     String reason) {

    static Change confirmed(String kind, String path, Object before, Object after, String compatibility, String reason) {
        return new Change(kind, path, text(before), text(after), "confirmed", compatibility, reason);
    }

    static Change speculative(String kind, String path, Object before, Object after, String reason) {
        return new Change(kind, path, text(before), text(after), "speculative", "review", reason);
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }
}
