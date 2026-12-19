package io.joshuasalcedo.semantic.profiling;

import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Kind;
import io.joshuasalcedo.semantic.model.PhysicalType;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.regex.Pattern;

/** The physical type one scalar could have, from its spelling and from what its source said about it. */
public final class Scalars {

    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9]\\d*)(?<fraction>\\.\\d+)?(?<exponent>[eE][+-]?\\d{1,4})?");
    private static final Pattern TIMESTAMP = Pattern.compile(
            "\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?(?:Z| ?[+-]\\d{2}(?::?\\d{2})?)?");
    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private Scalars() {}

    /**
     * A leading zero makes a number a string: 000123 is an identifier, and an integer would lose its zeros. So do more
     * than 18 digits in a format without types. A JSON string of digits stays a string, because its author quoted it.
     */
    public static PhysicalType type(Datum.Leaf leaf) {
        String text = leaf.kind() == Kind.STRING ? leaf.text() : leaf.text().strip();
        if (leaf.kind() == Kind.BOOLEAN) {
            return PhysicalType.BOOLEAN;
        }
        if (leaf.kind() != Kind.STRING) {
            PhysicalType number = number(text);
            if (number == PhysicalType.INTEGER && leaf.kind() == Kind.RAW && text.length() > 19) {
                return PhysicalType.STRING;
            }
            if (number != null) {
                return number;
            }
            if (leaf.kind() == Kind.NUMBER) {
                return PhysicalType.DECIMAL; // hexadecimal, .inf and the like
            }
            if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
                return PhysicalType.BOOLEAN;
            }
        }
        return temporal(text);
    }

    /** INTEGER, DECIMAL, or null. */
    public static PhysicalType number(String s) {
        if (s.isEmpty() || s.charAt(0) > '9') {
            return null;
        }
        if (s.length() < 19 && (s.length() == 1 || s.charAt(0) != '0') && digits(s)) {
            return PhysicalType.INTEGER; // what most numbers are, without a pattern
        }
        var m = NUMBER.matcher(s);
        return !m.matches() ? null : m.group("fraction") == null && m.group("exponent") == null
                ? PhysicalType.INTEGER : PhysicalType.DECIMAL;
    }

    private static PhysicalType temporal(String s) {
        int n = s.length();
        try {
            if (n == 10 && s.charAt(4) == '-' && s.charAt(7) == '-') {
                LocalDate.parse(s);
                return PhysicalType.DATE;
            }
            if (n >= 16 && n <= 36 && s.charAt(4) == '-' && TIMESTAMP.matcher(s).matches()) {
                LocalDate.parse(s.substring(0, 10));
                LocalTime.parse(s.substring(11, 16));
                return PhysicalType.TIMESTAMP;
            }
            if ((n == 5 || n == 8) && s.charAt(2) == ':') {
                LocalTime.parse(s);
                return PhysicalType.TIME;
            }
        } catch (DateTimeException e) {
            return PhysicalType.STRING; // 2026-02-31 has the shape of a date and is not one
        }
        return n == 36 && UUID.matcher(s).matches() ? PhysicalType.UUID : PhysicalType.STRING;
    }

    public static boolean hasLeadingZero(String s) {
        return s.length() > 1 && s.charAt(0) == '0' && digits(s);
    }

    private static boolean digits(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    /** The value's shape: {@code INV-123} is {@code AAA-999}. A run of lower case letters is one {@code a+}. */
    public static String shape(String text) {
        if (text.length() > 60) {
            return "(long text)";
        }
        StringBuilder out = new StringBuilder();
        int[] cps = text.codePoints().toArray();
        for (int i = 0; i < cps.length; ) {
            char kind = kind(cps[i]);
            int start = i;
            while (i < cps.length && kind(cps[i]) == kind && (kind != 0 || cps[i] == cps[start])) {
                i++;
            }
            int run = i - start;
            if (kind == 'a') {
                out.append(run == 1 ? "a" : "a+");
            } else if (kind == 0) {
                out.append(Character.toString(cps[start]).repeat(run));
            } else {
                out.append(run <= 6 ? String.valueOf(kind).repeat(run) : kind + "{" + run + "}");
            }
        }
        return out.toString();
    }

    private static char kind(int cp) {
        return Character.isDigit(cp) ? '9' : Character.isUpperCase(cp) ? 'A' : Character.isLetter(cp) ? 'a'
                : Character.isWhitespace(cp) ? ' ' : 0;
    }
}
