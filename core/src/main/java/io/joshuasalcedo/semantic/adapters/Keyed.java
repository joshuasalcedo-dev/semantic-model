package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Arr;
import io.joshuasalcedo.semantic.model.Datum.Leaf;
import io.joshuasalcedo.semantic.model.Datum.Obj;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finds lists written as objects. In {@code {"u1": {"name": ..}, "u2": {"name": ..}, ...}} the keys are data, and what
 * repeats under them is one kind of thing. Such an object becomes a list whose items hold their key as {@code key}.
 */
final class Keyed {

    private static final int MIN_OBJECTS = 3;
    private static final int MIN_SCALARS = 5;
    private static final double ALIKE = 0.8;
    /** A key that is a number, a date or an identifier, and not a name somebody chose for a field. */
    private static final Pattern DATA = Pattern.compile("[\\d.,:/ -]+|\\d{4}-\\d{2}.*|.*\\d{3,}.*|[0-9a-fA-F-]{32,}");

    private final Diagnostics diagnostics;

    Keyed(Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
    }

    /** The same data with every such object, at any depth, as a list. */
    Datum list(Datum value, String path) {
        return switch (value) {
            case Leaf l -> l;
            case Arr a -> {
                List<Datum> items = new ArrayList<>(a.items().size());
                a.items().forEach(i -> items.add(list(i, path == null ? "[]" : path + "[]")));
                yield new Arr(items);
            }
            case Obj o -> {
                Map<String, Datum> fields = new LinkedHashMap<>();
                boolean keyed = isKeyed(o);
                o.fields().forEach((name, v) -> fields.put(name, list(v, keyed ? path + "[]" : path == null ? name : path + "." + name)));
                if (!keyed) {
                    yield new Obj(fields);
                }
                diagnostics.info("keyed-collection", (path == null ? "the document" : "'" + path.replaceAll("\\(document\\)\\.?", "") + "'")
                        + " is an object whose entries are one kind of thing; it is read as a list, with each entry's key in 'key'");
                List<Datum> items = new ArrayList<>();
                fields.forEach((key, v) -> {
                    Map<String, Datum> item = new LinkedHashMap<>();
                    boolean taken = v instanceof Obj inner && inner.fields().containsKey("key");
                    item.put(taken ? "_key" : "key", Datum.raw(key));
                    if (v instanceof Obj inner) {
                        item.putAll(inner.fields());
                    } else {
                        item.put("value", v);
                    }
                    items.add(new Obj(item));
                });
                yield new Arr(items);
            }
        };
    }

    private static boolean isKeyed(Obj o) {
        int n = o.fields().size();
        if (n >= MIN_OBJECTS && o.fields().values().stream().allMatch(v -> v instanceof Obj inner && !inner.fields().isEmpty())) {
            Map<Set<String>, Integer> shapes = new HashMap<>();
            o.fields().values().forEach(v -> shapes.merge(((Obj) v).fields().keySet(), 1, Integer::sum));
            int most = shapes.values().stream().mapToInt(i -> i).max().orElse(0);
            return most >= ALIKE * n || o.fields().keySet().stream().allMatch(k -> DATA.matcher(k).matches());
        }
        return n >= MIN_SCALARS && o.fields().values().stream().allMatch(Leaf.class::isInstance)
                && o.fields().keySet().stream().allMatch(k -> DATA.matcher(k).matches());
    }
}
