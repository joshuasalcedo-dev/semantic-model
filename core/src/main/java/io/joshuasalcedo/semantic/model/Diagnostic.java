package io.joshuasalcedo.semantic.model;

/** Something the caller should know. The message never quotes input values; a location says where to look. */
public record Diagnostic(Severity severity, String code, String message, String location) {

    public enum Severity { INFO, WARNING, ERROR }

    public static Diagnostic info(String code, String message) {
        return new Diagnostic(Severity.INFO, code, message, null);
    }

    public static Diagnostic warning(String code, String message, String location) {
        return new Diagnostic(Severity.WARNING, code, message, location);
    }

    public static Diagnostic error(String code, String message, String location) {
        return new Diagnostic(Severity.ERROR, code, message, location);
    }

    @Override
    public String toString() {
        return severity.name().toLowerCase(java.util.Locale.ROOT) + " [" + code + "] " + message
                + (location == null ? "" : " (" + location + ")");
    }
}
