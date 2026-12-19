package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Datum.Arr;
import io.joshuasalcedo.semantic.model.Datum.Obj;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;

/** Reads records out of every data format into one shape. */
public final class Readers {

    /**
     * @param header     null: decide from the first row
     * @param collection the list whose items are the records, as a path such as {@code log.entries}; null for the usual ones
     * @param explode    whether a document that is one object gives its lists of objects as collections, and what is left
     *                   as {@value #DOCUMENT}
     * @param keyed      whether an object whose keys are data is read as the list it is; see {@link Keyed}
     * @param recover    whether JSON that stops too early is read up to its last complete item
     * @param columns    where the columns of fixed-width text are; null: find them
     */
    public record Options(Limits limits, Boolean header, String collection, boolean explode, boolean keyed, boolean recover,
                          List<FixedWidth.Column> columns) {
        public Options(Limits limits, Boolean header) {
            this(limits, header, null, false, false, false, null);
        }
    }

    /** What is left of a document once its lists are taken out. */
    public static final String DOCUMENT = "(document)";

    private Readers() {}

    /** Streams the input's records to the sink. Malformed ones are reported, counted and left out. */
    public static void read(Input input, FormatDetector.Detected detected, Options options, Diagnostics diagnostics,
                            RecordSink records) {
        long[] selected = new long[1];
        Keyed keyed = options.keyed() ? new Keyed(diagnostics) : null;
        RecordSink target = keyed == null ? records : (name, record, line) -> records.accept(name, keyed.list(record, name), line);
        RecordSink sink = options.collection() == null ? target : (name, record, line) -> {
            List<String> steps = new ArrayList<>(List.of(options.collection().replace("[]", "").split("\\.")));
            if (name != null && steps.size() > 1 && steps.getFirst().equals(name)) {
                steps.removeFirst();
            } else if (name != null) {
                return !steps.equals(List.of(name)) || select(record, List.of(), options.collection(), line, target, selected);
            }
            return select(record, steps, options.collection(), line, target, selected);
        };
        try {
            switch (detected.format()) {
                case CSV, TSV, DELIMITED -> delimited(input, detected.delimiter(), options, diagnostics, sink);
                case FIXED_WIDTH -> FixedWidth.read(input, options, diagnostics, sink);
                case JSONL -> JsonData.lines(input, options.limits(), diagnostics, sink);
                case JSON -> JsonData.document(input, options, diagnostics, sink);
                case YAML -> {
                    for (Datum document : YamlData.read(input.readAll(), options.limits(), diagnostics)) {
                        if (!split(document, options, diagnostics, sink)) {
                            break;
                        }
                    }
                }
                case XML -> XmlData.read(input, options, diagnostics, sink);
                case KEY_VALUE -> keyValue(input, sink);
                case TEXT -> text(input, sink);
                default -> throw new InputException("not-records", "a " + detected.format().id()
                        + " input describes a structure and holds no records; to read it as data pass --input-format json, yaml or text");
            }
        } catch (IOException e) {
            if (!input.truncated()) {
                throw input.wrap(e);
            }
        }
        if (input.truncated()) {
            diagnostics.warning("truncated", input.cut() + "; counts cover only what was read", null);
        }
        if (options.collection() != null && selected[0] == 0) {
            throw new InputException("no-collection", "there is no list with items at '" + options.collection()
                    + "'; semantic collections lists the ones there are");
        }
    }

    /** Follows the steps through objects and lists to the one that is asked for, and gives its items as records. */
    private static boolean select(Datum at, List<String> steps, String name, long line, RecordSink sink, long[] selected) {
        if (at instanceof Arr a) {
            for (Datum item : a.items()) {
                if (!select(item, steps, name, line, sink, selected)) {
                    return false;
                }
            }
            return true;
        }
        if (steps.isEmpty() && at instanceof Obj && collection(at) != null) {
            return select(collection(at), steps, name, line, sink, selected); // a list in a wrapper of its own
        }
        if (steps.isEmpty()) {
            selected[0]++;
            return sink.accept(name, at instanceof Obj ? at : object("value", at), line);
        }
        if (!(at instanceof Obj o)) {
            return true;
        }
        for (int n = steps.size(); n > 0; n--) { // a field's own name may have a dot in it
            Datum next = o.fields().get(String.join(".", steps.subList(0, n)));
            if (next != null) {
                return select(next, steps.subList(n, steps.size()), name, line, sink, selected);
            }
        }
        return true;
    }

    /** Gives every list of objects reachable without passing through another list, and takes it out of the document. */
    static boolean explode(Obj document, String prefix, Map<String, Datum> rest, RecordSink sink) {
        for (var field : document.fields().entrySet()) {
            String path = prefix.isEmpty() ? field.getKey() : prefix + "." + field.getKey();
            if (isList(field.getValue())) {
                if (!all(path, (Arr) field.getValue(), sink)) {
                    return false;
                }
            } else if (field.getValue() instanceof Obj inner) {
                Map<String, Datum> left = new LinkedHashMap<>();
                if (!explode(inner, path, left, sink)) {
                    return false;
                }
                if (!left.isEmpty()) {
                    rest.put(field.getKey(), new Obj(left));
                }
            } else {
                rest.put(field.getKey(), field.getValue());
            }
        }
        return true;
    }

    /** Text has no fields: each line that is not blank is a record with one, named {@code text}. */
    private static void text(Input input, RecordSink sink) throws IOException {
        BufferedReader in = input.reader();
        long number = 0;
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            number++;
            if (!line.isBlank() && !sink.accept(null, object("text", Datum.string(line)), number)) {
                return;
            }
        }
    }

    static Obj object(String name, Datum value) {
        Map<String, Datum> fields = new LinkedHashMap<>();
        fields.put(name, value);
        return new Obj(fields);
    }

    /** {@code Label: value} lines. A blank line, or the first label coming back, starts the next record. */
    private static void keyValue(Input input, RecordSink sink) throws IOException {
        BufferedReader in = input.reader();
        Map<String, Datum> record = new LinkedHashMap<>();
        String last = null;
        long number = 0;
        long start = 1;
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            number++;
            Matcher m = FormatDetector.KEY_VALUE.matcher(line);
            boolean pair = m.matches();
            if (!record.isEmpty() && (line.isBlank()
                    || pair && m.group(1).strip().equals(record.keySet().iterator().next()))) {
                if (!sink.accept(null, new Obj(record), start)) {
                    return;
                }
                record = new LinkedHashMap<>();
                last = null;
            }
            if (pair) {
                if (record.isEmpty()) {
                    start = number;
                }
                last = m.group(1).strip();
                record.merge(last, Datum.raw(m.group(2).strip()), Readers::append);
            } else if (last != null && !line.isBlank() && record.get(last) instanceof Datum.Leaf leaf) {
                record.put(last, Datum.raw((leaf.text() + "\n" + line.strip()).strip()));
            }
        }
        if (!record.isEmpty()) {
            sink.accept(null, new Obj(record), start);
        }
    }

    /** Turns a field that comes back into an array. Only for readers whose fields are never arrays themselves. */
    static Datum append(Datum existing, Datum next) {
        Arr array = existing instanceof Arr a ? a : new Arr(new ArrayList<>(List.of(existing)));
        array.items().add(next);
        return array;
    }

    private static void delimited(Input input, char delimiter, Options options, Diagnostics diagnostics, RecordSink sink)
            throws IOException {
        DelimitedParser parser = new DelimitedParser(input.reader(), delimiter);
        DelimitedParser.Row first = parser.next();
        if (first == null) {
            return;
        }
        boolean header = options.header() != null ? options.header() : looksLikeHeader(first);
        if (options.header() == null && !header) {
            diagnostics.warning("no-header", "the first row looks like data, so columns are named column1, column2...; "
                    + "pass --header if it does hold names", "line 1");
        }
        List<String> names = names(first, header, diagnostics);
        if (names.size() > options.limits().maxFields()) {
            throw new InputException("too-many-fields", names.size() + " columns, over --max-fields");
        }
        for (DelimitedParser.Row row = header ? parser.next() : first; row != null; row = parser.next()) {
            if (input.truncated() && row.problem() != null) {
                return; // the row the byte limit cut through
            }
            if (row.problem() != null || row.cells().size() > names.size()) {
                diagnostics.warning("malformed-record", row.problem() != null ? row.problem()
                        : row.cells().size() + " cells where the header has " + names.size(), "line " + row.line());
                continue;
            }
            if (row.cells().size() < names.size()) {
                diagnostics.warning("short-record", "only " + row.cells().size() + " of " + names.size()
                        + " cells; the rest count as missing", "line " + row.line());
            }
            Map<String, Datum> fields = new LinkedHashMap<>();
            for (int i = 0; i < row.cells().size(); i++) {
                fields.put(names.get(i), Datum.raw(row.cells().get(i).text()));
            }
            if (!sink.accept(null, new Obj(fields), row.line())) {
                return;
            }
        }
    }

    private static List<String> names(DelimitedParser.Row first, boolean header, Diagnostics diagnostics) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (int i = 0; i < first.cells().size(); i++) {
            String name = header ? first.cells().get(i).text().strip() : "";
            if (name.isEmpty()) {
                name = "column" + (i + 1);
            }
            if (!names.add(name)) {
                diagnostics.warning("duplicate-column", "two columns have the same name; column " + (i + 1)
                        + " was renamed", "line " + first.line());
                while (!names.add(name = name + "_" + (i + 1))) { }
            }
        }
        return List.copyOf(names);
    }

    private static boolean looksLikeHeader(DelimitedParser.Row row) {
        return row.cells().stream().noneMatch(c -> looksLikeData(c.text().strip()));
    }

    static boolean looksLikeData(String cell) {
        return cell.matches("[+-]?[\\d.,]+|[^@\\s]+@[^@\\s]+\\.\\w+|\\d{4}-\\d\\d-\\d\\d.*");
    }

    /**
     * Finds the records in a whole document: the items of an array; the named collections of an object that holds only
     * arrays of objects; or the object itself.
     */
    static boolean split(Datum whole, Options options, Diagnostics diagnostics, RecordSink sink) {
        Datum document = options.keyed() && options.collection() == null ? new Keyed(diagnostics).list(whole, null) : whole;
        switch (document) {
            case Arr a -> {
                return all(null, a, sink);
            }
            case Obj o -> {
                Map<String, Arr> collections = new LinkedHashMap<>();
                o.fields().forEach((name, value) -> {
                    Arr items = collection(value);
                    if (items != null) {
                        collections.put(name, items);
                    }
                });
                if (options.collection() == null && !collections.isEmpty() && collections.size() == o.fields().size()) {
                    for (var c : collections.entrySet()) {
                        if (!all(c.getKey(), c.getValue(), sink)) {
                            return false;
                        }
                    }
                    return true;
                }
                Map<String, Datum> rest = new LinkedHashMap<>();
                if (!options.explode() || options.collection() != null || !hasList(o)) {
                    return o.fields().isEmpty() || sink.accept(null, o, 0);
                }
                return explode(o, "", rest, sink) && (rest.isEmpty() || sink.accept(DOCUMENT, new Obj(rest), 0));
            }
            case Datum.Leaf l -> {
                return sink.accept(null, object("value", l), 0);
            }
        }
    }

    private static boolean hasList(Obj o) {
        return o.fields().values().stream().anyMatch(v -> isList(v) || v instanceof Obj inner && hasList(inner));
    }

    private static boolean all(String name, Arr items, RecordSink sink) {
        for (Datum item : items.items()) {
            if (!sink.accept(name, item instanceof Obj ? item : object("value", item), 0)) {
                return false;
            }
        }
        return true;
    }

    /** An array of objects, or the XML habit of one: {@code <customers><customer/><customer/></customers>}. */
    private static Arr collection(Datum value) {
        Datum v = value instanceof Obj o && o.fields().size() == 1 ? o.fields().values().iterator().next() : value;
        return isList(v) ? (Arr) v : null;
    }

    private static boolean isList(Datum value) {
        return value instanceof Arr a && !a.items().isEmpty() && a.items().stream().allMatch(Obj.class::isInstance);
    }
}
