package io.joshuasalcedo.semantic.profiling;

import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.FieldProfile;
import java.util.List;

/** Everything learned about one collection of records. */
public final class CollectionProfile {

    private final PathNode root = new PathNode();
    private final Duplicates duplicates = new Duplicates();

    private Datum first;

    public void add(Datum record) {
        first = first == null ? record : first;
        root.add(record);
        duplicates.add(record);
    }

    public long records() {
        return root.objects();
    }

    /** The first record, or null. */
    public Datum first() {
        return first;
    }

    public PathNode root() {
        return root;
    }

    public Duplicates duplicates() {
        return duplicates;
    }

    public boolean overflowed() {
        return root.overflowed();
    }

    public List<FieldProfile> fields(boolean showValues) {
        return root.descendants().stream().map(n -> n.profile(showValues)).toList();
    }
}
