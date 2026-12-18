package io.joshuasalcedo.semantic.detection;

import io.joshuasalcedo.semantic.model.SemanticType;

/** Masks values for previews. Enough is left to tell two values apart, never enough to rebuild one. */
public final class Redaction {

    private Redaction() {}

    public static String mask(SemanticType type, String text) {
        if (type == SemanticType.SECRET || text.length() < 4) {
            return "[" + type.id() + "]";
        }
        if (type == SemanticType.EMAIL && text.indexOf('@') > 0) {
            return first(text) + "***@***";
        }
        return first(text) + "***";
    }

    private static String first(String text) {
        return text.substring(0, Character.charCount(text.codePointAt(0)));
    }
}
