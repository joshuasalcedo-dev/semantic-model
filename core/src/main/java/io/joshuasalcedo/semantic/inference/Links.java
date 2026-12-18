package io.joshuasalcedo.semantic.inference;

import java.util.List;

/** How the collections of an input hang together, with what does not fit. Paths are those of the profiles. */
public record Links(List<Reference> references, List<NearKey> nearKeys) {

    /**
     * A field that holds another collection's key.
     *
     * @param linked    false when it is only named like a reference, and too few of its values are there
     * @param values    its distinct values
     * @param unmatched those that are not in the target
     * @param records   how often an unmatched value occurs, or null when there are too many values to say
     */
    public record Reference(String collection, String path, String targetCollection, String targetPath, boolean linked,
                            long values, long unmatched, Long records) {}

    /** @param repeats records with a value that a different record has as well; exact copies do not count */
    public record NearKey(String collection, String path, long repeats) {}
}
