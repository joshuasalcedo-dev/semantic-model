package io.joshuasalcedo.semantic.adapters;

/** The input cannot be used: missing, unreadable, malformed as a whole, or over a limit. */
public class InputException extends RuntimeException {

    private final String code;

    public InputException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
