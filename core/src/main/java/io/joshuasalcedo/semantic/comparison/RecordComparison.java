package io.joshuasalcedo.semantic.comparison;

import io.joshuasalcedo.semantic.detection.Match;
import io.joshuasalcedo.semantic.detection.Recognizer;
import io.joshuasalcedo.semantic.detection.Sensitivity;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Arr;
import io.joshuasalcedo.semantic.model.Datum.Leaf;
import io.joshuasalcedo.semantic.model.Datum.Obj;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Field by field differences between two single records. Sensitive values are masked unless asked for. */
public final class RecordComparison {

    private final boolean showValues;
    private final List<Change> changes = new ArrayList<>();

    private RecordComparison(boolean showValues) {
        this.showValues = showValues;
    }

    public static List<Change> compare(Datum before, Datum after, boolean showValues) {
        RecordComparison run = new RecordComparison(showValues);
        run.compare("", before, after);
        return run.changes;
    }

    private void compare(String path, Datum a, Datum b) {
        if (a instanceof Obj x && b instanceof Obj y) {
            Set<String> names = new LinkedHashSet<>(x.fields().keySet());
            names.addAll(y.fields().keySet());
            for (String name : names) {
                String at = path.isEmpty() ? name : path + "." + name;
                Datum was = x.fields().get(name);
                Datum is = y.fields().get(name);
                if (is == null) {
                    changes.add(Change.confirmed("field-removed", at, show(at, was), null, "breaking", "the record no longer has it"));
                } else if (was == null) {
                    changes.add(Change.confirmed("field-added", at, null, show(at, is), "compatible", "the record did not have it"));
                } else {
                    compare(at, was, is);
                }
            }
        } else if (a instanceof Arr x && b instanceof Arr y) {
            if (x.items().size() != y.items().size()) {
                changes.add(Change.confirmed("length-changed", path, x.items().size() + " items", y.items().size() + " items",
                        "review", "items are compared by position"));
            }
            for (int i = 0; i < Math.min(x.items().size(), y.items().size()); i++) {
                compare(path + "[" + i + "]", x.items().get(i), y.items().get(i));
            }
        } else if (a instanceof Leaf x && b instanceof Leaf y && (x.isNull() ? y.isNull() : !y.isNull() && x.kind() == y.kind())) {
            if (!x.text().equals(y.text())) {
                changes.add(Change.confirmed("value-changed", path, show(path, a), show(path, b), "compatible", "same type, other value"));
            }
        } else {
            changes.add(Change.confirmed("field-type-changed", path, kind(a), kind(b), "breaking", "readers expect the old type"));
        }
    }

    private static String kind(Datum d) {
        return switch (d) {
            case Obj o -> "object";
            case Arr a -> "array";
            case Leaf l -> l.kind().name().toLowerCase(java.util.Locale.ROOT);
        };
    }

    private String show(String path, Datum value) {
        if (!(value instanceof Leaf l) || l.isNull()) {
            return kind(value);
        }
        var type = Recognizer.identify(l.text()).stream().findFirst().map(Match::type).orElse(null);
        return !showValues && Sensitivity.of(path, type).isPresent() ? "(withheld)" : l.text();
    }
}
