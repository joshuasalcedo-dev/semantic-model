package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;

/** Receives records as they are read. */
@FunctionalInterface
public interface RecordSink {

    /**
     * @param collection the named collection it belongs to, or null for the input's only one
     * @param line       where it starts in the input, from 1, or 0 when the format has no lines worth naming
     * @return false to stop reading
     */
    boolean accept(String collection, Datum record, long line);
}
