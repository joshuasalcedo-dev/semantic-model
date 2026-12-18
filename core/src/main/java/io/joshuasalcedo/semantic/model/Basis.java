package io.joshuasalcedo.semantic.model;

/** Whether something was stated by the source or the caller, or worked out from a sample. */
public enum Basis {
    DECLARED, INFERRED;

    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
