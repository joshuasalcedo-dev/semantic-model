package io.joshuasalcedo.semantic.checking;

import io.joshuasalcedo.semantic.detection.Recognizer;
import io.joshuasalcedo.semantic.discovery.Discovery;
import io.joshuasalcedo.semantic.discovery.Observer;
import io.joshuasalcedo.semantic.inference.Inferencer;
import io.joshuasalcedo.semantic.inference.Links;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Diagnostic.Severity;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.profiling.CollectionProfile;
import io.joshuasalcedo.semantic.profiling.PathNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Says what needs attention before data is used: secrets, copies, gaps, values that do not fit and references that lead
 * nowhere. Apart from looking for secrets it only gathers what profiling and inference know, so that a finding here
 * never disagrees with them. Pass it to the reading as the observer, then ask for the findings.
 */
public final class Checker implements Observer {

    private static final int MAX_PLACES = 10;
    /** From this share on, the other values are the exception and can be counted as such. */
    private static final double MOSTLY = 0.9;

    private record Place(String collection, String path) {}

    private static final class Secret {
        private long count;
        private final List<String> places = new ArrayList<>();
    }

    private final Map<Place, Secret> secrets = new HashMap<>();
    private final List<Finding> findings = new ArrayList<>();
    private final List<Finding> unread = new ArrayList<>();

    @Override
    public void record(String collection, Datum record, String file, long line) {
        look(collection, "", record, file, line);
    }

    /** Builds the same paths as {@link PathNode}. */
    private void look(String collection, String path, Datum value, String file, long line) {
        switch (value) {
            case Datum.Leaf l -> {
                if (!l.isNull() && !l.isBlank() && Recognizer.holdsSecret(l.text())) {
                    Secret s = secrets.computeIfAbsent(new Place(collection, path), k -> new Secret());
                    s.count++;
                    String at = line > 0 ? "line " + line : null;
                    String place = file == null ? at : at == null ? file : file + ", " + at;
                    if (place != null && s.places.size() < MAX_PLACES && !s.places.contains(place)) {
                        s.places.add(place);
                    }
                }
            }
            case Datum.Obj o -> o.fields().forEach((name, v) ->
                    look(collection, path.isEmpty() ? name : path + "." + name, v, file, line));
            case Datum.Arr a -> a.items().forEach(v -> look(collection, path + "[]", v, file, line));
        }
    }

    /** Notes something that was not read or not understood, which the records cannot show. Without it silence would look like good news. */
    public void unread(String code, String message, long count) {
        unread.add(new Finding(Severity.WARNING, code, "", null, message, count, List.of()));
    }

    /** What was found, the worst first and otherwise in the order of the input. */
    public List<Finding> findings(Discovery.Result read) {
        findings.clear();
        findings.addAll(unread);
        if (read.sampling().method().equals("truncated")) {
            add(Severity.WARNING, "partial", "", null, "only a part of the input was read; nothing is known of the rest", read.sampling().read());
        }
        if (read.rejected() > 0) {
            add(Severity.WARNING, "rejected", "", null, read.rejected() == 1 ? "1 record could not be read and is left out"
                    : read.rejected() + " records could not be read and are left out", read.rejected());
        }
        Links links = Inferencer.links(read, "record");
        read.collections().forEach((name, profile) -> {
            copies(name, profile);
            for (PathNode node : profile.root().descendants()) {
                field(name, node, node.profile(false));
            }
        });
        for (Links.NearKey k : links.nearKeys()) {
            add(Severity.WARNING, "repeated-key", k.collection(), k.path(), k.repeats() == 1
                    ? "1 record repeats the key of a different one"
                    : k.repeats() + " records repeat the key of a different one", k.repeats());
        }
        links.references().forEach(this::reference);
        findings.sort(Comparator.comparing(Finding::severity).reversed());
        return List.copyOf(findings);
    }

    private void add(Severity severity, String code, String collection, String path, String message, long count) {
        findings.add(new Finding(severity, code, collection, path, message, count, List.of()));
    }

    private void copies(String name, CollectionProfile profile) {
        long exact = profile.duplicates().exactCopies();
        if (exact > 0) {
            add(Severity.WARNING, "exact-copies", name, null, exact == 1 ? "1 record is an exact copy of another"
                    : exact + " records are exact copies of another", exact);
        }
        int suspected = profile.duplicates().suspected().size();
        if (suspected > 0) {
            add(Severity.INFO, "suspected-copies", name, null, "groups of records differ only in case or punctuation", suspected);
        }
    }

    private void field(String name, PathNode node, FieldProfile p) {
        var o = p.observation();
        Secret secret = secrets.get(new Place(name, p.path()));
        if (secret != null) {
            findings.add(new Finding(Severity.ERROR, "secret", name, p.path(), secret.count == 1 ? "1 value holds a secret"
                    : secret.count + " values hold a secret", secret.count, List.copyOf(secret.places)));
        } else if (p.sensitivity() != null) {
            add(Severity.INFO, "sensitive", name, p.path(), "probably private: " + p.sensitivity()
                    + (p.semanticType() != null && p.semanticType().sensitive() ? " (" + p.semanticType().id() + ")" : ""), o.usable());
        }
        if (o.usable() == 0 && node.arrays() + node.objects() == 0) {
            add(Severity.WARNING, "empty", name, p.path(), "no value in any of " + o.observations(), o.observations());
            return;
        }
        gaps(name, p);
        types(name, p);
        if (p.leadingZeros() > 0) {
            add(Severity.INFO, "leading-zeros", name, p.path(), "digits with leading zeros; keep them as text", p.leadingZeros());
        }
        if (p.dateOrder() != null) {
            boolean settled = p.dateOrder().endsWith("-first");
            add(settled ? Severity.INFO : Severity.WARNING, "date-order", name, p.path(), switch (p.dateOrder()) {
                case "day-first" -> "the day comes first in these dates";
                case "month-first" -> "the month comes first in these dates";
                case "mixed" -> "some dates have the day first and some the month";
                default -> "the dates do not say if day or month comes first";
            }, o.usable());
        }
    }

    private void gaps(String name, FieldProfile p) {
        var o = p.observation();
        Map<String, Long> kinds = new LinkedHashMap<>();
        kinds.put("missing", o.missing());
        kinds.put("null", o.nulls());
        kinds.put("blank", o.blanks());
        kinds.values().removeIf(n -> n == 0);
        if (!kinds.isEmpty()) {
            add(Severity.INFO, "incomplete", name, p.path(), String.join(", ", kinds.entrySet().stream()
                    .map(e -> e.getValue() + " " + e.getKey()).toList()) + " of " + o.observations(), sum(kinds));
        }
    }

    /** Numbers among words are nothing unusual. Words among numbers are. */
    private void types(String name, FieldProfile p) {
        Map<String, Long> kinds = new LinkedHashMap<>();
        p.types().forEach((type, n) -> kinds.merge(switch (type) {
            case "integer", "decimal" -> "numbers";
            case "date", "timestamp" -> "dates";
            case "time" -> "times";
            case "boolean" -> "true or false";
            case "string" -> "text";
            default -> type + "s";
        }, n, Long::sum));
        if (kinds.size() < 2) {
            return;
        }
        var most = kinds.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow();
        if (most.getKey().equals("text") && !kinds.containsKey("objects") && !kinds.containsKey("arrays")) {
            return;
        }
        long all = sum(kinds);
        long others = all - most.getValue();
        add(Severity.WARNING, "mixed-types", name, p.path(), most.getValue() >= MOSTLY * all
                ? others + " of " + all + " values are not " + most.getKey()
                : "a mix of " + String.join(" and ", kinds.keySet()), others);
    }

    private static long sum(Map<String, Long> counts) {
        return counts.values().stream().mapToLong(n -> n).sum();
    }

    private void reference(Links.Reference r) {
        if (r.unmatched() == 0) {
            return;
        }
        String target = (r.targetCollection().isEmpty() ? "" : r.targetCollection() + ".") + r.targetPath();
        if (!r.linked()) {
            add(Severity.WARNING, "no-match", r.collection(), r.path(), "only " + (r.values() - r.unmatched()) + " of "
                    + r.values() + " values are in " + target, r.unmatched());
            return;
        }
        boolean exact = r.records() != null;
        long n = exact ? r.records() : r.unmatched();
        add(Severity.WARNING, "no-match", r.collection(), r.path(), n + (exact ? " records" : " different values")
                + " without a match in " + target, n);
    }
}
