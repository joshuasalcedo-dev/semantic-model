package io.joshuasalcedo.semantic.profiling;

import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.FieldProfile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One path in the records: {@code orders[].lines[].sku}. Knows how often its parent could have held it. */
public final class PathNode {

    /** More paths than this means keys are data (a map by customer id), not names. */
    static final int MAX_PATHS = 5_000;

    private final String path;
    private final PathNode parent;
    private final int[] paths;
    /** Hash of the field's own name. */
    private final long name;
    private final Map<String, PathNode> children = new LinkedHashMap<>();
    private final FieldStats stats = new FieldStats();
    private PathNode items;
    private long present;
    private long objects;
    private long arrays;
    private long minItems = Long.MAX_VALUE;
    private long maxItems;
    /** Which sets of fields the objects here have, by hash, and how often. */
    private final Map<Long, long[]> shapes = new java.util.HashMap<>();
    private boolean overflow;

    PathNode() {
        this("", "", null, new int[1]);
    }

    private PathNode(String path, String name, PathNode parent, int[] paths) {
        this.path = path;
        this.name = Hashes.hash(name);
        this.parent = parent;
        this.paths = paths;
        paths[0]++;
    }

    void add(Datum value) {
        present++;
        switch (value) {
            case Datum.Leaf l -> stats.add(l);
            case Datum.Obj o -> {
                objects++;
                long shape = 0;
                for (String name : o.fields().keySet()) { // the order of fields means nothing
                    PathNode known = children.get(name);
                    shape += known == null ? Hashes.hash(name) : known.name;
                }
                if (shapes.size() < MAX_PATHS || shapes.containsKey(shape)) {
                    shapes.computeIfAbsent(shape, k -> new long[1])[0]++;
                }
                o.fields().forEach((name, v) -> {
                    PathNode child = children.get(name);
                    if (child == null) {
                        if (paths[0] >= MAX_PATHS) {
                            overflow = true;
                            return;
                        }
                        child = new PathNode(path.isEmpty() ? name : path + "." + name, name, this, paths);
                        children.put(name, child);
                    }
                    child.add(v);
                });
            }
            case Datum.Arr a -> {
                arrays++;
                minItems = Math.min(minItems, a.items().size());
                maxItems = Math.max(maxItems, a.items().size());
                for (Datum item : a.items()) {
                    if (items == null) {
                        items = new PathNode(path + "[]", "[]", this, paths);
                    }
                    items.add(item);
                }
            }
        }
    }

    public String path() {
        return path;
    }

    public Map<String, PathNode> children() {
        return children;
    }

    /** The node of this array's elements, or null. */
    public PathNode items() {
        return items;
    }

    public long objects() {
        return objects;
    }

    public long arrays() {
        return arrays;
    }

    public long minItems() {
        return arrays == 0 ? 0 : minItems;
    }

    public long maxItems() {
        return maxItems;
    }

    public long present() {
        return present;
    }

    /** How many different sets of fields the objects here have. */
    public int shapes() {
        return shapes.size();
    }

    /** Share of the objects that have the commonest set of fields. */
    public double sameShape() {
        return objects == 0 ? 0 : (double) shapes.values().stream().mapToLong(n -> n[0]).max().orElse(0) / objects;
    }

    /** Usable scalar values. */
    public long scalars() {
        return stats.usable();
    }

    /** Times the parent was there to hold it: objects for a field, elements for an array's items. */
    public long observations() {
        return parent == null || parent.items == this ? present : parent.objects;
    }

    /** Distinct values of this field that also occur in the other one. */
    public long overlap(PathNode other) {
        return stats.overlap(other.stats);
    }

    /** Values of this field, repeats included, that the other one does not have; null when there are too many to say. */
    public Long unmatched(PathNode other) {
        return stats.unmatched(other.stats);
    }

    public Map<String, Long> frequent(int limit) {
        return stats.frequent(limit);
    }

    public FieldProfile profile(boolean showValues) {
        return stats.profile(path, observations(), present, objects, arrays, showValues);
    }

    /** Every path below this one, parents before children, in the order first seen. */
    public List<PathNode> descendants() {
        List<PathNode> out = new ArrayList<>();
        collect(out);
        return out;
    }

    private void collect(List<PathNode> out) {
        for (PathNode child : children.values()) {
            out.add(child);
            child.collect(out);
        }
        if (items != null) {
            out.add(items);
            items.collect(out);
        }
    }

    boolean overflowed() {
        return overflow || children.values().stream().anyMatch(PathNode::overflowed) || items != null && items.overflowed();
    }
}
