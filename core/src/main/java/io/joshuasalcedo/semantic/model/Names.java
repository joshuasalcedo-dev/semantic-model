package io.joshuasalcedo.semantic.model;

import java.util.Locale;
import java.util.Set;

/** Name conversions every reader and generator shares. Adapted from schema-model's generator. */
public final class Names {

    private static final Set<String> JAVA_KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue",
            "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if",
            "implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private",
            "protected", "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null", "_");
    private static final Set<String> UNCOUNTED = Set.of("data", "status", "address", "series", "news", "analysis");

    private Names() {}

    public static String camel(String name) {
        String pascal = pascal(name);
        return pascal.isEmpty() ? pascal : Character.toLowerCase(pascal.charAt(0)) + pascal.substring(1);
    }

    public static String pascal(String name) {
        StringBuilder out = new StringBuilder();
        boolean up = true;
        boolean shouting = name.equals(name.toUpperCase(Locale.ROOT));
        for (char c : name.toCharArray()) {
            if (!Character.isLetterOrDigit(c)) {
                up = true;
            } else {
                out.append(up ? Character.toUpperCase(c) : shouting ? Character.toLowerCase(c) : c);
                up = false;
            }
        }
        return out.toString();
    }

    public static String snake(String name) {
        return name.replaceAll("([\\p{Ll}\\p{N}])(\\p{Lu})", "$1_$2").replaceAll("(\\p{Lu}+)(\\p{Lu}\\p{Ll})", "$1_$2")
                .replaceAll("[^\\p{L}\\p{N}]+", "_").replaceAll("^_+|_+$", "").toLowerCase(Locale.ROOT);
    }

    /** {@code order_lines} to {@code order_line}; a word that does not look plural is kept. */
    public static String singular(String name) {
        int cut = Math.max(Math.max(name.lastIndexOf('_'), name.lastIndexOf('-')), name.lastIndexOf(' ')) + 1;
        String word = name.substring(cut);
        String lower = word.toLowerCase(Locale.ROOT);
        String result = word;
        if (lower.equals("people")) {
            result = word.charAt(0) + "erson";
        } else if (lower.equals("children")) {
            result = word.substring(0, 5);
        } else if (UNCOUNTED.contains(lower)) {
            result = word;
        } else if (lower.matches(".*[^aeiou]ies") && word.length() > 4) {
            result = word.substring(0, word.length() - 3) + "y";
        } else if (lower.matches(".*(?:sses|xes|zes|ches|shes)")) {
            result = word.substring(0, word.length() - 2);
        } else if (lower.matches(".+[^su]s") && !lower.endsWith("is")) {
            result = word.substring(0, word.length() - 1);
        }
        return name.substring(0, cut) + result;
    }

    /** {@code category} to {@code categories}, {@code bus} to {@code buses}; a word that looks plural already is kept. */
    public static String plural(String word) {
        if (!singular(word).equals(word) || UNCOUNTED.contains(word.toLowerCase(Locale.ROOT))) {
            return word;
        }
        return word.matches("(?i).*[^aeiou]y") ? word.substring(0, word.length() - 1) + "ies"
                : word.matches("(?i).*(?:s|x|z|ch|sh)") ? word + "es" : word + "s";
    }

    /** An entity name for a table, file or collection name: {@code order_lines} is {@code OrderLine}. */
    public static String entity(String name) {
        String pascal = pascal(singular(name));
        return pascal.isEmpty() ? "Record" : Character.isDigit(pascal.charAt(0)) ? "T" + pascal : pascal;
    }

    /** Edits that turn one word into the other. */
    public static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for (int j = 0; j < row.length; j++) {
            row[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j < row.length; j++) {
                int next = Math.min(Math.min(row[j], row[j - 1]) + 1, diagonal + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diagonal = row[j];
                row[j] = next;
            }
        }
        return row[b.length()];
    }

    /** Letters, digits and underscores, not starting with a digit. */
    public static boolean isIdentifier(String name) {
        return name.matches("[\\p{L}_][\\p{L}\\p{N}_]*");
    }

    /** A usable Java identifier. */
    public static String java(String name) {
        String id = isIdentifier(name) ? name : camel(name);
        if (id.isEmpty() || Character.isDigit(id.charAt(0))) {
            id = "_" + id;
        }
        return JAVA_KEYWORDS.contains(id) ? id + "_" : id;
    }
}
