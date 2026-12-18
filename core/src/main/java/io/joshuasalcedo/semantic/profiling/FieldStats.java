package io.joshuasalcedo.semantic.profiling;

import io.joshuasalcedo.semantic.detection.Match;
import io.joshuasalcedo.semantic.detection.Recognizer;
import io.joshuasalcedo.semantic.detection.Sensitivity;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.Observation;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.SemanticType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Running statistics of the scalars at one path, in bounded memory. */
final class FieldStats {

    private static final int TRACKED = 5_000;
    private static final int TYPED = 300;
    private static final int MAX_KEPT = 256;
    private static final Pattern NUMERIC_DATE = Pattern.compile("(\\d{1,2})[/.-](\\d{1,2})[/.-](?:\\d{4}|\\d{2})");

    private long nulls;
    private long blanks;
    private long usable;
    private long leadingZeros;
    private long numericStrings;
    private long bigIntegers;
    /** Dates such as 26/03/2023 that can only be read with the day, or only with the month, in front. */
    private long dayFirst;
    private long monthFirst;
    private int minLength = Integer.MAX_VALUE;
    private int maxLength;
    private final Map<PhysicalType, Long> types = new EnumMap<>(PhysicalType.class);
    private BigDecimal low;
    private BigDecimal high;
    private String first;
    private String last;
    private final Map<String, long[]> counts = new LinkedHashMap<>();
    private Hashes hashes;

    void add(Datum.Leaf leaf) {
        if (leaf.isNull()) {
            nulls++;
            return;
        }
        if (leaf.isBlank()) {
            blanks++;
            return;
        }
        usable++;
        String text = leaf.text().strip();
        PhysicalType type = Scalars.type(leaf);
        types.merge(type, 1L, Long::sum);
        int length = text.codePointCount(0, text.length());
        minLength = Math.min(minLength, length);
        maxLength = Math.max(maxLength, length);
        switch (type) {
            case INTEGER, DECIMAL -> {
                if (Scalars.number(text) != null) {
                    BigDecimal n = new BigDecimal(text);
                    low = low == null || n.compareTo(low) < 0 ? n : low;
                    high = high == null || n.compareTo(high) > 0 ? n : high;
                    bigIntegers += type == PhysicalType.INTEGER && length > 18 ? 1 : 0;
                }
            }
            case DATE, TIMESTAMP, TIME -> {
                first = first == null || text.compareTo(first) < 0 ? text : first;
                last = last == null || text.compareTo(last) > 0 ? text : last;
            }
            case STRING -> {
                if (Scalars.hasLeadingZero(text)) {
                    leadingZeros++;
                } else if (Scalars.number(text) != null) {
                    numericStrings++;
                }
                dateOrder(text);
            }
            default -> { }
        }
        track(text);
    }

    private void dateOrder(String text) {
        if (text.length() > 10 || text.charAt(0) < '0' || text.charAt(0) > '9') {
            return;
        }
        Matcher m = NUMERIC_DATE.matcher(text);
        if (m.matches()) {
            int a = Integer.parseInt(m.group(1));
            int b = Integer.parseInt(m.group(2));
            dayFirst += a > 12 && a <= 31 && b <= 12 ? 1 : 0;
            monthFirst += b > 12 && b <= 31 && a <= 12 ? 1 : 0;
        }
    }

    private void track(String text) {
        String key = text.length() <= MAX_KEPT ? text : text.substring(0, 40) + '\u0000' + Hashes.hash(text);
        long[] count = counts.get(key);
        if (count != null) {
            count[0]++;
        } else if (counts.size() < TRACKED) {
            counts.put(key, new long[]{1});
        } else {
            if (hashes == null) {
                hashes = allHashes();
            }
            hashes.add(Hashes.hash(key));
        }
    }

    long usable() {
        return usable;
    }

    private long distinct() {
        return hashes == null ? counts.size() : hashes.size();
    }

    private Hashes allHashes() {
        if (hashes != null) {
            return hashes;
        }
        Hashes all = new Hashes();
        counts.keySet().forEach(k -> all.add(Hashes.hash(k)));
        return all;
    }

    /** How many of this field's distinct values are also in the other field. */
    long overlap(FieldStats other) {
        return allHashes().count(other.allHashes()::contains);
    }

    /** How many of this field's values, repeats included, are not in the other field; null when too many to say. */
    Long unmatched(FieldStats other) {
        if (hashes != null) {
            return null;
        }
        Hashes there = other.allHashes();
        return counts.entrySet().stream().filter(e -> !there.contains(Hashes.hash(e.getKey()))).mapToLong(e -> e.getValue()[0]).sum();
    }

    /** The commonest values that are kept as text, the most frequent first and ties by value. */
    Map<String, Long> frequent(int limit) {
        Map<String, Long> kept = new java.util.HashMap<>();
        counts.forEach((value, n) -> {
            if (value.indexOf('\u0000') < 0) {
                kept.put(value, n[0]);
            }
        });
        return top(kept, limit);
    }

    private static <K extends Comparable<K>> Map<K, Long> top(Map<K, Long> counts, int limit) {
        return counts.entrySet().stream().sorted(Map.Entry.<K, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey())).limit(limit)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    /** The type all the values fit. Integers fit in decimals and dates in timestamps; any other mix is a string. */
    private PhysicalType type() {
        if (types.isEmpty()) {
            return PhysicalType.UNKNOWN;
        }
        if (types.size() == 1) {
            return types.keySet().iterator().next();
        }
        return types.keySet().equals(Set.of(PhysicalType.INTEGER, PhysicalType.DECIMAL)) ? PhysicalType.DECIMAL
                : types.keySet().equals(Set.of(PhysicalType.DATE, PhysicalType.TIMESTAMP)) ? PhysicalType.TIMESTAMP
                : PhysicalType.STRING;
    }

    FieldProfile profile(String path, long observations, long present, long objects, long arrays, boolean showValues) {
        PhysicalType type = objects + arrays > 0 ? PhysicalType.JSON : type();
        Map<String, Long> seen = new LinkedHashMap<>();
        top(types, types.size()).forEach((t, n) -> seen.put(t.id(), n));
        if (objects > 0) {
            seen.put("object", objects);
        }
        if (arrays > 0) {
            seen.put("array", arrays);
        }
        List<String> notes = new ArrayList<>();
        Meaning meaning = meaning(type, notes);
        if (seen.size() > 1 && type != PhysicalType.DECIMAL && type != PhysicalType.TIMESTAMP) {
            notes.add("values of different types: " + seen.entrySet().stream()
                    .map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", ")));
        }
        if (leadingZeros > 0) {
            notes.add(leadingZeros + " values are digits with a leading zero, kept as text");
        }
        if (numericStrings > 0 && numericStrings == usable) {
            notes.add("the source gives these numbers as text, so they are kept as text");
        }
        if (bigIntegers > 0) {
            notes.add(bigIntegers + " integers may not fit in 64 bits");
        }
        String sensitivity = Sensitivity.of(path, meaning.type()).orElseGet(() -> inside(path, type));
        long distinct = distinct();
        String withheld = usable == 0 || showValues ? null
                : sensitivity != null ? "sensitive: " + sensitivity
                : distinct == usable && type == PhysicalType.STRING ? "every value is different"
                : distinct > 20 && distinct > usable / 2 ? "mostly different values" : null;
        boolean ranged = showValues || sensitivity == null;
        boolean numeric = type == PhysicalType.INTEGER || type == PhysicalType.DECIMAL;
        boolean temporal = type == PhysicalType.DATE || type == PhysicalType.TIMESTAMP || type == PhysicalType.TIME;
        String minimum = !ranged ? null : numeric && low != null ? low.toString() : temporal ? first : null;
        String maximum = !ranged ? null : numeric && high != null ? high.toString() : temporal ? last : null;
        return new FieldProfile(path, new Observation(observations, present, nulls, blanks, usable), type, meaning.type(),
                meaning.share(), seen, distinct, hashes == null || hashes.exact(), minimum, maximum,
                usable == 0 ? null : minLength, usable == 0 ? null : maxLength, shapes(),
                withheld == null && usable > 0 ? frequent(10) : Map.of(), sensitivity, withheld, leadingZeros,
                numericStrings, meaning.dateOrder(), notes);
    }

    /** What a value hides: a log line with a token in it, or whole numbers that are card numbers. Null when nothing. */
    private String inside(String path, PhysicalType type) {
        if (type != PhysicalType.STRING && !(type == PhysicalType.INTEGER && maxLength >= 13)) {
            return null;
        }
        Set<String> looked = new java.util.LinkedHashSet<>(frequent(10).keySet());
        counts.keySet().stream().limit(TYPED).forEach(looked::add);
        return looked.stream().flatMap(v -> Recognizer.scan(v).stream()).map(Match::type).filter(SemanticType::sensitive)
                .distinct().sorted(Comparator.comparing(t -> t != SemanticType.SECRET)).findFirst()
                .flatMap(t -> Sensitivity.of(path, t)).orElse(null);
    }

    private record Meaning(SemanticType type, double share, String dateOrder) {}

    /** A type at least 80% of the values can be read as; of several, the one the readings are surest of. */
    private Meaning meaning(PhysicalType type, List<String> notes) {
        SemanticType fromType = switch (type) {
            case DATE -> SemanticType.DATE;
            case TIMESTAMP -> SemanticType.TIMESTAMP;
            case TIME -> SemanticType.TIME;
            case UUID -> SemanticType.UUID;
            default -> null;
        };
        if (fromType != null || type != PhysicalType.STRING) {
            return new Meaning(fromType, fromType == null ? 0 : 1, null);
        }
        Map<SemanticType, double[]> votes = new EnumMap<>(SemanticType.class);
        double total = 0;
        int examined = 0;
        boolean ambiguous = false;
        for (var e : counts.entrySet()) {
            if (++examined > TYPED) {
                notes.add("meaning judged on the first " + TYPED + " distinct values");
                break;
            }
            long n = e.getValue()[0];
            total += n;
            for (Match m : Recognizer.identify(e.getKey())) {
                if (m.confidence() >= 0.5) {
                    double[] v = votes.computeIfAbsent(m.type(), k -> new double[2]);
                    v[0] += n;
                    v[1] += n * m.confidence();
                    ambiguous |= m.type() == SemanticType.DATE && m.normalized() == null;
                }
            }
        }
        double all = total;
        Meaning best = votes.entrySet().stream().filter(v -> v.getValue()[0] >= 0.8 * all)
                .max(Comparator.comparingDouble(v -> v.getValue()[1]))
                .map(v -> new Meaning(v.getKey(), Math.round(v.getValue()[0] / all * 1000) / 1000.0, null))
                .orElse(new Meaning(null, 0, null));
        if (best.type() != SemanticType.DATE) {
            return best;
        }
        // one date that can be read in a single way settles it for the others
        String order = dayFirst > 0 && monthFirst > 0 ? "mixed" : dayFirst > 0 ? "day-first" : monthFirst > 0 ? "month-first"
                : ambiguous ? "unclear" : null;
        if (order != null) {
            notes.add(switch (order) {
                case "mixed" -> dayFirst + " dates can only have the day first and " + monthFirst + " only the month";
                case "unclear" -> "the dates do not say whether the day or the month comes first";
                default -> "the " + (dayFirst > 0 ? "day" : "month") + " comes first: " + (dayFirst + monthFirst)
                        + " dates can only be read that way";
            });
        }
        return new Meaning(best.type(), best.share(), order);
    }

    private Map<String, Long> shapes() {
        Map<String, Long> shapes = new java.util.HashMap<>();
        counts.forEach((value, n) -> shapes.merge(value.indexOf('\u0000') >= 0 ? "(long text)" : Scalars.shape(value),
                n[0], Long::sum));
        return top(shapes, 5);
    }
}
