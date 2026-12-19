package io.joshuasalcedo.semantic.adapters;

/**
 * Bounds on untrusted input. Past maxBytes and maxRecords reading stops and says so; the others reject the record. Either
 * can be {@link #NONE}. What has to be held in memory then still stops at {@link #MAX_DOCUMENT_CHARS}.
 */
public record Limits(long maxBytes, long maxRecords, int maxDepth, int maxFields) {
    public static final long NONE = Long.MAX_VALUE;

    public static final Limits DEFAULT = new Limits(64L * 1024 * 1024, 1_000_000, 64, 2_000);

    /** Formats that need the whole document in memory. */
    public static final int MAX_DOCUMENT_CHARS = 64 * 1024 * 1024;
}
