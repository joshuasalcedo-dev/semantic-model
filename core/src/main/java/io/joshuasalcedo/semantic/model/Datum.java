package io.joshuasalcedo.semantic.model;

import java.util.List;
import java.util.Map;

/**
 * One value read from any input format. Scalars keep the text they were written with, so {@code 000123} and
 * {@code 1.50} survive whatever is later inferred about them.
 */
public sealed interface Datum {

    /** How the source itself typed a scalar. RAW is a format with no types: a CSV cell, an XML text. */
    enum Kind { RAW, STRING, NUMBER, BOOLEAN, NULL }

    record Leaf(Kind kind, String text) implements Datum {
        public static final Leaf NULL = new Leaf(Kind.NULL, "");

        public boolean isNull() {
            return kind == Kind.NULL;
        }

        public boolean isBlank() {
            return kind != Kind.NULL && text.isBlank();
        }
    }

    record Obj(Map<String, Datum> fields) implements Datum {}

    record Arr(List<Datum> items) implements Datum {}

    static Leaf raw(String text) {
        return new Leaf(Kind.RAW, text);
    }

    static Leaf string(String text) {
        return new Leaf(Kind.STRING, text);
    }
}
