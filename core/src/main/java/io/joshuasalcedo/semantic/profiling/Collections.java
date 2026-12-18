package io.joshuasalcedo.semantic.profiling;

import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.PhysicalType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Every group of like things in an input: its record sets, and each list inside them at any depth. */
public final class Collections {

    /**
     * @param path      where it is, usable with {@code --collection}
     * @param of        {@code records}, {@code values} or {@code mixed}
     * @param nested    whether it is a list inside records rather than a set of records
     * @param items     how many there are in all
     * @param lists     in how many lists
     * @param shapes    how many different sets of fields the items have; 0 for plain values
     * @param sameShape share of items with the commonest set
     * @param fields    distinct fields over all items
     * @param shared    fields at least nine in ten items have
     * @param verdict   {@code same}: one set of fields; {@code alike}: most fields shared; {@code mixed}: neither
     * @param variesBy  for mixed items, the field that seems to say which kind each is, or null
     * @param like      the first collection with exactly the same fields, or null
     */
    public record Summary(String path, String of, boolean nested, long items, long lists, long fewest, long most, int shapes,
                          double sameShape, int fields, int shared, String verdict, String variesBy, String like) {}

    private Collections() {}

    public static List<Summary> of(Map<String, CollectionProfile> sets) {
        List<Summary> out = new ArrayList<>();
        Map<TreeSet<String>, String> known = new HashMap<>();
        sets.forEach((name, set) -> {
            out.add(summary(name.isEmpty() ? "(records)" : name, false, set.root(), set.records(), 1, set.records(), set.records(), known));
            for (PathNode node : set.root().descendants()) {
                if (node.arrays() > 0) {
                    String path = (name.isEmpty() || name.equals(Readers.DOCUMENT) ? "" : name + ".") + node.path().replace("[]", "");
                    out.add(node.items() == null ? new Summary(path, "values", true, 0, node.arrays(), 0, 0, 0, 0, 0, 0, "empty", null, null)
                            : summary(path, true, node.items(), node.items().present(), node.arrays(), node.minItems(), node.maxItems(), known));
                }
            }
        });
        return out;
    }

    private static Summary summary(String path, boolean nested, PathNode items, long count, long lists, long fewest, long most,
                                   Map<TreeSet<String>, String> known) {
        if (items.objects() == 0) {
            PhysicalType type = items.profile(false).type();
            boolean one = items.scalars() > 0 && items.arrays() == 0;
            return new Summary(path, "values", nested, count, lists, fewest, most, 0, 0, 0, 0,
                    one ? items.profile(false).types().size() == 1 ? "same" : "mixed" : type == PhysicalType.JSON ? "same" : "empty", null, null);
        }
        int shared = (int) items.children().values().stream().filter(c -> c.present() >= 0.9 * items.objects()).count();
        int fields = items.children().size();
        String verdict = items.scalars() > 0 || items.arrays() > 0 ? "mixed" : items.shapes() == 1 ? "same"
                : shared * 2 >= fields || items.sameShape() >= 0.9 ? "alike" : "mixed";
        String like = known.putIfAbsent(new TreeSet<>(items.children().keySet()), path);
        return new Summary(path, items.scalars() > 0 ? "mixed" : "records", nested, count, lists, fewest, most, items.shapes(),
                Math.round(items.sameShape() * 1000) / 1000.0, fields, shared, verdict, verdict.equals("mixed") ? variesBy(items) : null, like);
    }

    /** A field every item has, with a few repeated values, whose name says it tells kinds apart. */
    private static String variesBy(PathNode items) {
        for (var child : items.children().entrySet()) {
            if (child.getKey().matches("(?i)_?(?:type|kind|event|category|class|@type|.*[_a-z](?:Type|Kind|_type|_kind))") && child.getValue().present() == items.objects()) {
                FieldProfile p = child.getValue().profile(false);
                if (p.type() == PhysicalType.STRING && p.distinct() >= 2 && p.distinct() <= 50 && p.distinct() < p.observation().usable()) {
                    return child.getKey();
                }
            }
        }
        return null;
    }
}
