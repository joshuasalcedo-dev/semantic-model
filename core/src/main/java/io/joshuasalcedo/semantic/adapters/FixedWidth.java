package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text whose columns are places in the line: {@code "1001   Ana Reyes    PHI"}. The columns are found where the names in
 * the first line and the blanks in all lines below it agree, so prose is not taken for a table. Without a line of names
 * they cannot be told from words and have to be given.
 */
public final class FixedWidth {

    /** @param from first character, from 0; @param to past the last one, or {@link Integer#MAX_VALUE} for the rest of the line */
    public record Column(String name, int from, int to) {

        String of(String line) {
            return from >= line.length() ? "" : line.substring(from, Math.min(to, line.length())).strip();
        }

        /** As {@code --columns} takes it: characters from 1, the last one included. */
        @Override
        public String toString() {
            return name + "=" + (from + 1) + "-" + (to == Integer.MAX_VALUE ? "" : to);
        }
    }

    /** @param length characters in every line, when they all have the same number and it can be relied on; otherwise 0 */
    record Layout(List<Column> columns, boolean header, boolean ruler, int length) {}

    private static final int LINES = 500;
    private static final int FEW = 10;
    private static final double MOST = 0.8;
    private static final double NEARLY_ALL = 0.9;
    private static final Pattern RULER = Pattern.compile("\\s*[-=]{2,}(?:\\s+[-=]+)+\\s*");
    private static final Pattern WORD = Pattern.compile("\\S+");
    private static final Pattern GIVEN = Pattern.compile("\\s*(.+?)\\s*=\\s*(\\d{1,7})\\s*-\\s*(\\d{1,7})?\\s*");

    private FixedWidth() {}

    /**
     * Reads {@code id=1-15,name=16-76,note=77-}.
     *
     * @throws IllegalArgumentException when it is written otherwise, or columns overlap or share a name
     */
    public static List<Column> columns(String text) {
        List<Column> columns = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        int end = 0;
        for (String part : text.split(",")) {
            Matcher m = GIVEN.matcher(part);
            if (!m.matches()) {
                throw new IllegalArgumentException("columns are written as id=1-15,name=16-76,note=77-");
            }
            int from = Integer.parseInt(m.group(2)) - 1;
            int to = m.group(3) == null ? Integer.MAX_VALUE : Integer.parseInt(m.group(3));
            if (from < end || to <= from) {
                throw new IllegalArgumentException("columns count from 1, go from left to right and do not overlap: " + part.strip());
            }
            if (!names.add(m.group(1))) {
                throw new IllegalArgumentException("two columns are called " + m.group(1));
            }
            columns.add(new Column(m.group(1), from, to));
            end = to;
        }
        return List.copyOf(columns);
    }

    /** The columns the start of a text shows, or null when it does not clearly have any. */
    static Layout detect(String head) {
        List<String> lines = lines(head);
        if (lines.size() < 4 || lines.stream().anyMatch(l -> l.indexOf('\t') >= 0)) {
            return null;
        }
        String header = lines.getFirst();
        if (RULER.matcher(lines.get(1)).matches()) {
            return ruled(header, lines.get(1), lines.subList(2, lines.size()));
        }
        int length = length(lines.subList(1, lines.size()));
        List<String> data = lines.stream().skip(1).filter(l -> length == 0 || l.length() == length).toList();
        boolean[] used = used(data);
        List<int[]> names = names(header, used);
        if (names.size() < 2) {
            return null;
        }
        List<Column> columns = new ArrayList<>();
        boolean wide = true;
        int from = 0;
        for (int i = 0; i < names.size(); i++) {
            int next = Integer.MAX_VALUE;
            if (i + 1 < names.size()) {
                int[] gap = gap(used, names.get(i)[1], names.get(i + 1)[0]);
                wide &= gap[1] - gap[0] > 1;
                // numbers set to the right grow to the left, so what is blank before them is theirs
                next = endTogether(data, gap[1], i + 2 < names.size() ? gap(used, names.get(i + 1)[1], names.get(i + 2)[0])[0]
                        : Integer.MAX_VALUE) ? gap[0] + 1 : gap[1];
            }
            columns.add(new Column(header.substring(names.get(i)[0], names.get(i)[1]), from, next));
            from = next;
        }
        return length == 0 && data.size() < FEW && !wide || !convincing(columns, data, length > 0) ? null
                : new Layout(distinct(columns), true, false, length);
    }

    /** A line of dashes under the names says where each column is. */
    private static Layout ruled(String header, String ruler, List<String> data) {
        List<Column> columns = new ArrayList<>();
        List<int[]> dashes = words(ruler);
        for (int i = 0; i < dashes.size(); i++) {
            int from = i == 0 ? 0 : dashes.get(i)[0];
            Column place = new Column("", from, i + 1 == dashes.size() ? Integer.MAX_VALUE : dashes.get(i + 1)[0]);
            String name = place.of(header);
            columns.add(new Column(name.isEmpty() ? "column" + (i + 1) : name, place.from(), place.to()));
        }
        return new Layout(distinct(columns), true, true, length(data));
    }

    private static List<String> lines(String head) {
        List<String> lines = new ArrayList<>(head.lines().filter(l -> !l.isBlank()).limit(LINES + 1L).toList());
        if (lines.size() > LINES || lines.size() > FEW && !head.endsWith("\n")) {
            lines.removeLast(); // it may be cut
        }
        return lines;
    }

    private static boolean[] used(List<String> data) {
        boolean[] used = new boolean[data.stream().mapToInt(String::length).max().orElse(0)];
        for (String line : data) {
            for (int i = 0; i < line.length(); i++) {
                used[i] |= line.charAt(i) != ' ';
            }
        }
        return used;
    }

    private static List<int[]> words(String line) {
        List<int[]> words = new ArrayList<>();
        for (Matcher m = WORD.matcher(line); m.find(); ) {
            words.add(new int[]{m.start(), m.end()});
        }
        return words;
    }

    /** Where the names are. Words are one name when values reach from one to the other, as below {@code ID Number}. */
    private static List<int[]> names(String header, boolean[] used) {
        List<int[]> names = new ArrayList<>();
        for (int[] word : words(header)) {
            if (names.isEmpty() || gap(used, names.getLast()[1], word[0]) != null) {
                names.add(word);
            } else {
                names.getLast()[1] = word[1];
            }
        }
        return names;
    }

    /** The last stretch between two places that is blank in every line, or null. */
    private static int[] gap(boolean[] used, int from, int to) {
        int end = to;
        while (end > from && end - 1 < used.length && used[end - 1]) {
            end--;
        }
        int start = end;
        while (start > from && (start - 1 >= used.length || !used[start - 1])) {
            start--;
        }
        return start == end ? null : new int[]{start, end};
    }

    /** Whether the values of a column start in different places and end in the same one. */
    private static boolean endTogether(List<String> data, int from, int to) {
        Set<Integer> starts = new LinkedHashSet<>();
        Set<Integer> ends = new LinkedHashSet<>();
        for (String line : data) {
            int[] value = value(line, from, to);
            if (value != null) {
                starts.add(value[0]);
                ends.add(value[1]);
            }
        }
        return starts.size() > 1 && ends.size() == 1;
    }

    /** Where the text between two places starts and ends, or null when there is none. */
    private static int[] value(String line, int from, int to) {
        int start = from;
        int end = Math.min(to, line.length());
        while (start < end && line.charAt(start) == ' ') {
            start++;
        }
        while (end > start && line.charAt(end - 1) == ' ') {
            end--;
        }
        return start >= end ? null : new int[]{start, end};
    }

    /** The number of characters nearly all lines have, or 0. The few others are damaged, and say nothing about the columns. */
    private static int length(List<String> data) {
        Map<Integer, Integer> lengths = new HashMap<>();
        data.forEach(l -> lengths.merge(l.length(), 1, Integer::sum));
        return data.size() < 3 ? 0 : lengths.entrySet().stream().filter(e -> e.getValue() >= NEARLY_ALL * data.size())
                .map(Map.Entry::getKey).findFirst().orElse(0);
    }

    /** Lines of text can have a blank in the same place by chance. Then they do not have all of this as well. */
    private static boolean convincing(List<Column> columns, List<String> data, boolean sameLength) {
        Set<String> names = new LinkedHashSet<>();
        int filled = 0;
        boolean numbers = false;
        for (Column c : columns) {
            if (!FormatDetector.HEADER_CELL.matcher(c.name()).matches() || c.name().split("\\s+").length > 3 || !names.add(c.name())) {
                return false;
            }
            Map<Integer, Integer> starts = new HashMap<>();
            Map<Integer, Integer> ends = new HashMap<>();
            int values = 0;
            int digits = 0;
            for (String line : data) {
                int[] value = value(line, c.from(), c.to());
                if (value == null) {
                    continue;
                }
                if (line.substring(value[0], value[1]).equals(c.name())) {
                    return false; // the first line is one like the others
                }
                values++;
                digits += Character.isDigit(line.charAt(value[0])) ? 1 : 0;
                starts.merge(value[0], 1, Integer::sum);
                ends.merge(value[1], 1, Integer::sum);
            }
            if (values > 0 && Math.max(most(starts), most(ends)) < MOST * values) {
                return false;
            }
            filled += values >= MOST * data.size() ? 1 : 0;
            numbers |= values > 0 && digits >= MOST * values;
        }
        return filled >= 2 && (numbers || sameLength);
    }

    private static int most(Map<Integer, Integer> counts) {
        return counts.values().stream().mapToInt(n -> n).max().orElse(0);
    }

    private static List<Column> distinct(List<Column> columns) {
        Set<String> names = new LinkedHashSet<>();
        List<Column> out = new ArrayList<>();
        for (Column c : columns) {
            String name = c.name();
            while (!names.add(name)) {
                name += "_" + (out.size() + 1);
            }
            out.add(new Column(name, c.from(), c.to()));
        }
        return List.copyOf(out);
    }

    static void read(Input input, Readers.Options options, Diagnostics diagnostics, RecordSink sink) throws IOException {
        Layout layout = options.columns() == null ? detect(input.head()) : given(input.head(), options);
        if (layout == null) {
            throw new InputException("no-columns", "the columns cannot be told from the text; give them, such as --columns id=1-15,name=16-76");
        }
        List<Column> columns = layout.columns();
        if (columns.size() > options.limits().maxFields()) {
            throw new InputException("too-many-fields", columns.size() + " columns, over --max-fields");
        }
        if (options.columns() == null) {
            diagnostics.info("columns-found", "the columns are " + String.join(",", columns.stream().map(Column::toString).toList())
                    + "; --columns corrects them");
        }
        BufferedReader in = input.reader();
        long number = 0;
        int skip = (layout.header() ? 1 : 0) + (layout.ruler() ? 1 : 0);
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            number++;
            if (line.isBlank() || skip-- > 0) {
                continue;
            }
            if (layout.length() > 0 && line.length() > layout.length()) {
                diagnostics.warning("malformed-record", line.length() + " characters where the others have " + layout.length()
                        + ", so its values are not where they should be", "line " + number);
                continue;
            }
            Map<String, Datum> fields = new LinkedHashMap<>();
            boolean crosses = false;
            for (Column c : columns) {
                fields.put(c.name(), Datum.raw(c.of(line)));
                crosses |= c.from() > 0 && c.from() < line.length() && line.charAt(c.from()) != ' ' && line.charAt(c.from() - 1) != ' ';
            }
            if (crosses && options.columns() == null) {
                diagnostics.warning("crossing-value", "a value goes on into the next column, so the columns may be wrong", "line " + number);
            }
            if (!sink.accept(null, new Datum.Obj(fields), number)) {
                return;
            }
        }
    }

    private static Layout given(String head, Readers.Options options) {
        List<String> lines = lines(head);
        boolean header = options.header() != null ? options.header() : !lines.isEmpty() && options.columns().stream()
                .map(c -> c.of(lines.getFirst())).filter(v -> !v.isEmpty()).noneMatch(Readers::looksLikeData);
        boolean ruler = header && lines.size() > 1 && RULER.matcher(lines.get(1)).matches();
        return new Layout(options.columns(), header, ruler, 0);
    }
}
