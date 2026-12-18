package io.joshuasalcedo.semantic.discovery;

import io.joshuasalcedo.semantic.model.Datum;

/** Sees each record as it is read, for what counts cannot say: where something is. */
@FunctionalInterface
public interface Observer {

    Observer NONE = (collection, record, file, line) -> { };

    /**
     * @param collection its name among the collections of the result
     * @param file       its path within the folder, or null when the input is no folder
     * @param line       where it starts, from 1, or 0 when the format has no lines worth naming
     */
    void record(String collection, Datum record, String file, long line);
}
