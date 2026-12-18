package io.joshuasalcedo.semantic.model;

import java.util.List;

/**
 * A part of a message that changes between examples. Independent of any placeholder syntax.
 *
 * @param resolved for dates: false when the value ("tomorrow") depends on when the message was sent. Null otherwise
 */
public record VariableDefinition(String name, SemanticType type, Boolean resolved, boolean optional, long distinct,
                                 Confidence confidence, List<Span> spans) {

    /** Where the variable's value is in one source message, in code points. */
    public record Span(int message, int start, int end, String text) {}
}
