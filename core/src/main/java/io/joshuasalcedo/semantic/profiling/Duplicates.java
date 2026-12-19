package io.joshuasalcedo.semantic.profiling;

import io.joshuasalcedo.semantic.model.Datum;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Records that occur more than once. Exact ones hold the same fields with the same text. Suspected ones are equal only
 * after ignoring case, spacing and punctuation, which is a reason to look and not proof.
 */
public final class Duplicates {

    /** @param records positions among the records analyzed, from 1 */
    public record Group(String basis, List<Long> records) {}

    private static final int MAX_TRACKED = 500_000;
    private static final int MAX_GROUPS = 1_000;
    private static final int MAX_MEMBERS = 100;

    private final Map<Long, Long> firstExact = new HashMap<>();
    private final Map<Long, Long> firstLoose = new HashMap<>();
    private final Map<Long, List<Long>> exact = new LinkedHashMap<>();
    private final Map<Long, List<Long>> loose = new LinkedHashMap<>();
    private long exactCopies;
    private long records;

    void add(Datum record) {
        long number = ++records;
        if (number > MAX_TRACKED) {
            return;
        }
        long strict = hash(record, false);
        Long before = firstExact.putIfAbsent(strict, number);
        if (before != null) {
            exactCopies++;
            group(exact, strict, before, number);
            return;
        }
        long relaxed = hash(record, true);
        before = firstLoose.putIfAbsent(relaxed, number);
        if (before != null) {
            group(loose, relaxed, before, number);
        }
    }

    private static void group(Map<Long, List<Long>> groups, long key, long first, long number) {
        if (groups.size() < MAX_GROUPS || groups.containsKey(key)) {
            List<Long> members = groups.computeIfAbsent(key, k -> new ArrayList<>(List.of(first)));
            if (members.size() < MAX_MEMBERS) {
                members.add(number);
            }
        }
    }

    private static long hash(Datum value, boolean relaxed) {
        return switch (value) {
            case Datum.Leaf l -> relaxed ? Hashes.hash(fold(l.text()))
                    : Hashes.mix(Hashes.hash(l.text()) + l.kind().ordinal());
            case Datum.Arr a -> {
                long h = 7;
                for (Datum item : a.items()) {
                    h = Hashes.mix(h * 31 + hash(item, relaxed));
                }
                yield h;
            }
            case Datum.Obj o -> {
                long h = 13;
                for (var e : o.fields().entrySet()) { // a sum, because the order of fields means nothing
                    h += Hashes.mix(Hashes.hash(e.getKey()) * 17 + hash(e.getValue(), relaxed));
                }
                yield Hashes.mix(h);
            }
        };
    }

    private static String fold(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.toLowerCase(Locale.ROOT).codePoints().filter(Character::isLetterOrDigit).forEach(out::appendCodePoint);
        return out.toString();
    }

    public List<Group> exact() {
        return exact.values().stream().map(r -> new Group("every field has the same text", r)).toList();
    }

    public List<Group> suspected() {
        return loose.values().stream()
                .map(r -> new Group("equal when case, spacing and punctuation are ignored", r)).toList();
    }

    /** Records that repeat an earlier one exactly. */
    public long exactCopies() {
        return exactCopies;
    }

    /** False when there were more records than are compared. */
    public boolean complete() {
        return records <= MAX_TRACKED;
    }
}
