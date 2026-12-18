package io.joshuasalcedo.semantic.detection;

import io.joshuasalcedo.semantic.model.SemanticType;
import java.util.Map;

/**
 * A recognised value.
 *
 * @param start      UTF-16 index where it starts in the scanned string (callers convert to code points for output)
 * @param normalized one canonical spelling, or null when the text is ambiguous
 * @param parts      what it is made of, such as amount and currency
 * @param note       why to be careful with it, or null
 */
public record Match(SemanticType type, String text, int start, int end, String normalized, Map<String, String> parts,
                    double confidence, String note) {

    Match at(int offset) {
        return new Match(type, text, start + offset, end + offset, normalized, parts, confidence, note);
    }

    /** The value as it may be shown by default: masked when its type is sensitive. */
    public String preview() {
        return type.sensitive() ? Redaction.mask(type, text) : text;
    }
}
