package io.joshuasalcedo.semantic.validation;

import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Leaf;
import io.joshuasalcedo.semantic.model.Datum.Obj;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.profiling.Scalars;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Checks records against a model's types and declared rules. Suggestions are not rules and are not checked. A violation
 * says where and why, and never repeats the value.
 */
public final class RecordValidator {

    public record Violation(String code, String entity, String path, long record, long line, String message) {}

    private static final int MAX_KEPT = 10_000;
    private static final int MAX_TRACKED = 1_000_000;

    private final SemanticModel model;
    private final EntityDefinition only;
    private final boolean strict;
    private final List<Violation> violations = new ArrayList<>();
    private final Map<String, Long> counts = new TreeMap<>();
    private final Map<ConstraintDefinition, Set<String>> seen = new HashMap<>();
    private final Map<String, Pattern> patterns = new HashMap<>();
    private final Map<RelationshipDefinition, Set<String>> targets = new LinkedHashMap<>();
    private final Map<RelationshipDefinition, Map<String, long[]>> sources = new LinkedHashMap<>();
    private final Set<String> present = new HashSet<>();
    private long records;
    private long invalid;
    private long number;
    private long line;

    /**
     * @param entity which entity the records are, or null to go by collection name or the model's only top-level one
     * @param strict whether a field the model does not have is a violation
     */
    public RecordValidator(SemanticModel model, String entity, boolean strict) {
        this.model = model;
        this.strict = strict;
        this.only = entity == null ? null : find(entity).orElseThrow(() ->
                new InputException("unknown-entity", "the model has no entity '" + entity + "'"));
        for (RelationshipDefinition r : model.relationships()) {
            if (r.kind() == RelationshipDefinition.Kind.REFERENCE && r.basis() == Basis.DECLARED) {
                targets.put(r, new HashSet<>());
                sources.put(r, new LinkedHashMap<>());
            }
        }
    }

    private Optional<EntityDefinition> find(String name) {
        String key = Names.snake(Names.singular(name));
        return model.entity(name).or(() -> model.entities().stream()
                .filter(e -> Names.snake(Names.singular(e.name())).equals(key)).findFirst());
    }

    private EntityDefinition entity(String collection) {
        if (only != null) {
            return only;
        }
        if (collection != null) {
            return find(collection).orElseThrow(() -> new InputException("unknown-entity",
                    "the model has no entity for the collection '" + collection + "'; name one with --entity"));
        }
        List<EntityDefinition> top = model.entities().stream().filter(e -> model.relationships().stream()
                .noneMatch(r -> r.kind() == RelationshipDefinition.Kind.CONTAINS && r.to().equals(e.name()))).toList();
        if (top.size() != 1) {
            throw new InputException("unknown-entity", "the model has " + top.size()
                    + " top-level entities; say which one the records are with --entity");
        }
        return top.getFirst();
    }

    public void accept(String collection, Datum record, long at) {
        EntityDefinition entity = entity(collection);
        number = ++records;
        line = at;
        long before = total();
        present.add(entity.name());
        object(entity, (Obj) record, "");
        if (total() > before) {
            invalid++;
        }
    }

    /** Checks references, once every record has been seen. Only targets that are in the same input can be checked. */
    public void finish() {
        sources.forEach((r, values) -> {
            if (present.contains(r.to())) {
                values.forEach((value, where) -> {
                    if (!targets.get(r).contains(value)) {
                        number = where[0];
                        line = where[1];
                        add("unresolved-reference", r.from(), String.join(", ", r.fromProperties()),
                                "there is no " + r.to() + " with this value");
                        invalid += where[2];
                    }
                });
            }
        });
    }

    private long total() {
        return counts.values().stream().mapToLong(Long::longValue).sum();
    }

    private void add(String code, String entity, String path, String message) {
        counts.merge(code, 1L, Long::sum);
        if (violations.size() < MAX_KEPT) {
            violations.add(new Violation(code, entity, path, number, line, message));
        }
    }

    private void object(EntityDefinition entity, Obj record, String prefix) {
        long before = total();
        Set<String> known = new HashSet<>();
        Map<String, Leaf> leaves = new HashMap<>();
        List<String> key = model.primaryKey(entity.name());
        for (PropertyDefinition p : entity.properties()) {
            String field = record.fields().containsKey(p.sourceName()) ? p.sourceName() : p.name();
            known.add(field);
            Datum value = record.fields().get(field);
            boolean required = Boolean.TRUE.equals(p.required()) || key.contains(p.name());
            if (value == null || value instanceof Leaf l && absent(l, p)) {
                if (required) {
                    add(value == null ? "missing" : ((Leaf) value).isNull() ? "null" : "blank", entity.name(),
                            prefix + field, "the property is required");
                }
                continue;
            }
            if (p.repeated()) {
                if (value instanceof Datum.Arr a) {
                    a.items().forEach(i -> value(entity, p, i, prefix + field + "[]"));
                } else {
                    add("type", entity.name(), prefix + field, "expected a list");
                }
                continue;
            }
            value(entity, p, value, prefix + field);
            if (value instanceof Leaf l) {
                leaves.put(p.name(), l);
            }
        }
        for (RelationshipDefinition r : model.relationships()) {
            if (r.kind() == RelationshipDefinition.Kind.CONTAINS && r.from().equals(entity.name())) {
                known.add(r.name());
                nested(entity, r, record.fields().get(r.name()), prefix + r.name());
            }
        }
        for (String field : record.fields().keySet()) {
            if (!known.contains(field) && strict) {
                add("unknown-field", entity.name(), prefix + field, "the model does not have this field");
            }
        }
        unique(entity, leaves, prefix);
        references(entity, leaves, total() == before);
    }

    /** A blank cell is a missing value in any format without types, and for any type but a string. */
    private static boolean absent(Leaf value, PropertyDefinition p) {
        return value.isNull() || value.isBlank() && (value.kind() == Datum.Kind.RAW || p.type() != PhysicalType.STRING);
    }

    private void nested(EntityDefinition entity, RelationshipDefinition r, Datum value, String path) {
        if (value == null || value instanceof Leaf l && (l.isNull() || l.isBlank())) {
            if (r.basis() == Basis.DECLARED && r.cardinality().equals("one")) {
                add("missing", entity.name(), path, "the nested record is required");
            }
            return;
        }
        EntityDefinition target = model.entity(r.to()).orElseThrow(() ->
                new InputException("missing-target", "the model has no entity '" + r.to() + "'"));
        if (value instanceof Obj o) { // one element of a list, in a format that cannot mark lists
            object(target, o, path + ".");
        } else if (value instanceof Datum.Arr a && r.cardinality().equals("many")) {
            for (Datum item : a.items()) {
                if (item instanceof Obj o) {
                    object(target, o, path + "[].");
                } else {
                    add("type", entity.name(), path + "[]", "expected a record");
                }
            }
        } else {
            add("type", entity.name(), path, r.cardinality().equals("many") ? "expected a list of records" : "expected one record");
        }
    }

    private void value(EntityDefinition entity, PropertyDefinition p, Datum value, String path) {
        if (p.type() == PhysicalType.JSON || p.type() == PhysicalType.UNKNOWN) {
            return;
        }
        if (!(value instanceof Leaf leaf)) {
            add("type", entity.name(), path, "expected one " + p.type().id());
            return;
        }
        if (leaf.isNull()) {
            return; // inside a list
        }
        PhysicalType actual = Scalars.type(leaf);
        if (!fits(p.type(), actual, leaf.kind())) {
            add("type", entity.name(), path, "expected " + p.type().id() + ", found "
                    + (leaf.kind() == Datum.Kind.STRING && p.type() != PhysicalType.STRING ? "a string" : actual.id()));
            return;
        }
        String text = leaf.kind() == Datum.Kind.RAW ? leaf.text().strip() : leaf.text();
        if (p.length() != null && p.type() == PhysicalType.STRING && text.codePointCount(0, text.length()) > p.length()) {
            add("length", entity.name(), path, "longer than " + p.length() + " characters");
        }
        if (p.type() == PhysicalType.DECIMAL && p.precision() != null && Scalars.number(text) != null) {
            BigDecimal n = new BigDecimal(text).stripTrailingZeros();
            int scale = p.scale() == null ? 0 : p.scale();
            if (n.precision() - n.scale() > p.precision() - scale || n.scale() > scale) {
                add("precision", entity.name(), path, "does not fit in " + p.precision() + " digits with " + scale + " after the point");
            }
        }
        for (ConstraintDefinition c : model.constraints()) {
            if (c.entity().equals(entity.name()) && c.properties().size() == 1 && c.properties().getFirst().equalsIgnoreCase(p.name())) {
                rule(c, text, entity.name(), path);
            }
        }
    }

    private static boolean fits(PhysicalType expected, PhysicalType actual, Datum.Kind kind) {
        return switch (expected) {
            case STRING, BINARY -> kind == Datum.Kind.STRING || kind == Datum.Kind.RAW;
            case DECIMAL -> actual == PhysicalType.DECIMAL || actual == PhysicalType.INTEGER;
            default -> actual == expected;
        };
    }

    private void rule(ConstraintDefinition c, String text, String entity, String path) {
        switch (c.kind()) {
            case ENUM -> {
                if (!c.values().contains(text)) {
                    add("enum", entity, path, "not one of the " + c.values().size() + " allowed values");
                }
            }
            case MINIMUM, MAXIMUM -> {
                if (Scalars.number(text) != null) {
                    int order = new BigDecimal(text).compareTo(new BigDecimal(c.value()));
                    if (c.kind() == Kind.MINIMUM ? order < 0 : order > 0) {
                        add(c.kind().id(), entity, path, (order < 0 ? "below the minimum of " : "above the maximum of ") + c.value());
                    }
                }
            }
            case PATTERN -> {
                try {
                    if (!patterns.computeIfAbsent(c.value(), Pattern::compile).matcher(new Budget(text, new int[]{2_000_000})).find()) {
                        add("pattern", entity, path, "does not match the pattern");
                    }
                } catch (Budget.Spent e) {
                    add("pattern-not-checked", entity, path, "the pattern takes too long on this value");
                }
            }
            default -> { }
        }
    }

    /** A value that only answers so many questions, so that a pattern which backtracks forever does not. */
    private record Budget(CharSequence text, int[] left) implements CharSequence {

        static final class Spent extends RuntimeException {
            Spent() {
                super(null, null, false, false);
            }
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            if (--left[0] < 0) {
                throw new Spent();
            }
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new Budget(text.subSequence(start, end), left);
        }

        @Override
        public String toString() {
            return text.toString();
        }
    }

    private static String joined(List<String> names, Map<String, Leaf> leaves) {
        StringBuilder out = new StringBuilder();
        for (String name : names) {
            Leaf leaf = leaves.get(name);
            if (leaf == null) {
                return null; // as in SQL, a key with a missing part is not compared
            }
            out.append(leaf.text().strip()).append('\u001f');
        }
        return out.toString();
    }

    private void unique(EntityDefinition entity, Map<String, Leaf> leaves, String prefix) {
        for (ConstraintDefinition c : model.constraints()) {
            if (!c.entity().equals(entity.name()) || c.kind() != Kind.PRIMARY_KEY && c.kind() != Kind.UNIQUE) {
                continue;
            }
            String value = joined(c.properties(), leaves);
            Set<String> before = seen.computeIfAbsent(c, k -> new HashSet<>());
            if (value != null && before.contains(value)) {
                add("duplicate", entity.name(), prefix + String.join(", ", c.properties()), "an earlier record has the same value");
            } else if (value != null && before.size() < MAX_TRACKED) {
                before.add(value);
            }
        }
    }

    private void references(EntityDefinition entity, Map<String, Leaf> leaves, boolean valid) {
        targets.forEach((r, values) -> {
            if (r.to().equals(entity.name())) {
                String value = joined(r.toProperties().isEmpty() ? model.primaryKey(r.to()) : r.toProperties(), leaves);
                if (value != null && values.size() < MAX_TRACKED) {
                    values.add(value);
                }
            }
            if (r.from().equals(entity.name())) {
                String value = joined(r.fromProperties(), leaves);
                if (value != null && sources.get(r).size() < MAX_TRACKED) {
                    sources.get(r).putIfAbsent(value, new long[]{number, line, valid ? 1 : 0});
                }
            }
        });
    }

    public long records() {
        return records;
    }

    public long invalid() {
        return invalid;
    }

    public List<Violation> violations() {
        return violations;
    }

    /** Every violation by code, including those past the ones kept. */
    public Map<String, Long> counts() {
        return counts;
    }

    /** Declared rules this cannot evaluate. */
    public List<String> unchecked() {
        return model.constraints().stream().filter(c -> c.kind() == Kind.CHECK).map(c -> c.entity() + ": CHECK expression").toList();
    }
}
