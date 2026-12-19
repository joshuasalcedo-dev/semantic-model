package io.joshuasalcedo.semantic.adapters;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Tells an input's format from its file name and its first 64 KB. */
public final class FormatDetector {

    /**
     * @param basis        {@code option}, {@code extension} or {@code content}
     * @param alternatives other formats that would also read it
     */
    public record Detected(InputFormat format, String basis, List<InputFormat> alternatives, char delimiter) {}

    private static final Map<String, InputFormat> EXTENSIONS = Map.ofEntries(
            Map.entry("csv", InputFormat.CSV), Map.entry("tsv", InputFormat.TSV), Map.entry("tab", InputFormat.TSV),
            Map.entry("json", InputFormat.JSON), Map.entry("har", InputFormat.JSON), Map.entry("geojson", InputFormat.JSON), Map.entry("jsonl", InputFormat.JSONL),
            Map.entry("ndjson", InputFormat.JSONL), Map.entry("yaml", InputFormat.YAML),
            Map.entry("yml", InputFormat.YAML), Map.entry("xml", InputFormat.XML), Map.entry("sql", InputFormat.SQL),
            Map.entry("ddl", InputFormat.SQL), Map.entry("md", InputFormat.TEXT), Map.entry("log", InputFormat.TEXT));

    private static final Pattern DDL = Pattern.compile("(?im)^\\s*(?:create\\s+(?:(?:global|local|temp|temporary|unlogged)\\s+)*"
            + "(?:table|type|unique\\s+index)|alter\\s+table)\\s");
    private static final Pattern MODEL = Pattern.compile("\"?contract\"?\\s*:\\s*\"?semantic-model/");
    private static final Pattern OPENAPI = Pattern.compile("(?m)(?:^\\s*\\{?\\s*\"(?:openapi|swagger)\"|^openapi)\\s*:\\s*[\"']?[23]\\.");
    private static final Pattern JSON_SCHEMA = Pattern.compile("\"?\\$schema\"?\\s*:\\s*\"?https?://json-schema\\.org/"
            + "|\\A\\s*\\{[^\\[]{0,2000}?\"type\"\\s*:\\s*\"object\"[^\\[]{0,2000}?\"properties\"\\s*:\\s*\\{");
    static final Pattern KEY_VALUE = Pattern.compile("^([\\p{L}_][\\p{L}\\p{N}_ ./()#-]{0,60}?)\\s*(?::(?=\\s|$)|=(?!=))\\s*(.*)$");
    private static final Pattern YAML = Pattern.compile("(?m)\\A---\\s*$|^\\s*-\\s+\\S|^[ ]+[\\w-]+:(?:\\s|$)");
    private static final Pattern YAML_LINE = Pattern.compile("\\s*(?:---|#.*|-\\s.*|[\\w\"' -]+:(?:\\s.*)?|[\\w-]+)");
    private static final Pattern YAML_KEY = Pattern.compile("\\s*(?:- )?[\\w\"'-]+:(?:\\s.*)?");
    static final Pattern HEADER_CELL = Pattern.compile("[\\p{L}_][\\p{L}\\p{N}_ .\\-/()#%$]{0,60}");

    private FormatDetector() {}

    public static Detected detect(Input input, InputFormat requested, Character delimiter) {
        String head = input.head();
        if (requested != null) {
            return new Detected(requested, "option", List.of(), delimiter(requested, delimiter, head));
        }
        if (input.extracted() != null) {
            return new Detected(InputFormat.TEXT, "content", List.of(), ',');
        }
        if (head.startsWith("%PDF") || head.startsWith("PK\u0003\u0004") || head.indexOf('\u0000') >= 0) {
            throw new InputException("unsupported", head.startsWith("%PDF") ? "this is a PDF; extract its text first"
                    : "this is not text; if it is, name its encoding with --encoding");
        }
        if (delimiter != null) {
            return new Detected(InputFormat.DELIMITED, "option", List.of(), delimiter);
        }
        InputFormat byName = null;
        if (input.fileName() != null && input.fileName().contains(".")) {
            byName = EXTENSIONS.get(input.fileName().substring(input.fileName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        }
        if (byName == InputFormat.JSON || byName == InputFormat.YAML) {
            InputFormat schema = schema(head);
            if (schema != null) {
                return new Detected(schema, "content", List.of(byName), ',');
            }
            if (byName == InputFormat.JSON && isJsonLines(head)) {
                return new Detected(InputFormat.JSONL, "content", List.of(), ',');
            }
        }
        return byName == null ? byContent(head)
                : new Detected(byName, "extension", List.of(), delimiter(byName, null, head));
    }

    private static InputFormat schema(String head) {
        return MODEL.matcher(head).find() ? InputFormat.MODEL
                : OPENAPI.matcher(head).find() ? InputFormat.OPENAPI
                : JSON_SCHEMA.matcher(head).find() ? InputFormat.JSON_SCHEMA : null;
    }

    private static char delimiter(InputFormat format, Character requested, String head) {
        if (requested != null) {
            return requested;
        }
        if (format == InputFormat.TSV) {
            return '\t';
        }
        if (format == InputFormat.CSV || format == InputFormat.DELIMITED) {
            for (char c : new char[]{',', ';', '\t', '|'}) {
                if (looksDelimited(head, c, false)) {
                    return c;
                }
            }
        }
        return ',';
    }

    private static Detected content(InputFormat format, InputFormat... alternatives) {
        return new Detected(format, "content", List.of(alternatives), format == InputFormat.TSV ? '\t' : ',');
    }

    private static Detected byContent(String head) {
        String text = head.strip();
        if (text.startsWith("{") || text.startsWith("[")) {
            InputFormat schema = schema(head);
            if (schema != null) {
                return content(schema, InputFormat.JSON);
            }
            if (isJsonLines(head)) {
                return content(InputFormat.JSONL);
            }
            String start = text.substring(0, Math.min(200, text.length()));
            if (start.matches("(?s)(?:\\{\\s*[\"}]|\\[\\s*(?:[\\[{\"\\]\\d-]|true|false|null)).*")) {
                return content(InputFormat.JSON);
            }
        }
        if (text.substring(0, Math.min(200, text.length())).matches("(?s)<(?:\\?xml|!DOCTYPE|!--|[\\p{L}_][\\w:.-]*[\\s/>]).*")) {
            return content(InputFormat.XML);
        }
        if (DDL.matcher(head).find()) {
            return content(InputFormat.SQL);
        }
        if (OPENAPI.matcher(head).find()) {
            return content(InputFormat.OPENAPI, InputFormat.YAML);
        }
        if (MODEL.matcher(head).find()) {
            return content(InputFormat.MODEL, InputFormat.YAML);
        }
        if (looksDelimited(head, '\t', true)) {
            return content(InputFormat.TSV);
        }
        for (char c : new char[]{',', ';', '|'}) {
            if (looksDelimited(head, c, true)) {
                return new Detected(c == ',' ? InputFormat.CSV : InputFormat.DELIMITED, "content",
                        List.of(InputFormat.TEXT), c);
            }
        }
        if (FixedWidth.detect(head) != null) {
            return content(InputFormat.FIXED_WIDTH, InputFormat.TEXT);
        }
        List<String> lines = head.lines().filter(l -> !l.isBlank()).limit(200).toList();
        long pairs = lines.stream().filter(l -> KEY_VALUE.matcher(l).matches()).count();
        if (YAML.matcher(head).find() && lines.stream().allMatch(l -> YAML_LINE.matcher(l).matches())
                && lines.stream().anyMatch(l -> YAML_KEY.matcher(l).matches())) {
            return content(InputFormat.YAML, InputFormat.TEXT);
        }
        if (pairs >= 2 && pairs >= lines.size() * 0.8) {
            return content(InputFormat.KEY_VALUE, InputFormat.YAML, InputFormat.TEXT);
        }
        return content(InputFormat.TEXT);
    }

    private static boolean isJsonLines(String head) {
        List<String> lines = head.lines().filter(l -> !l.isBlank()).limit(2).map(String::strip).toList();
        return lines.size() == 2 && lines.getFirst().startsWith("{") && lines.getFirst().endsWith("}")
                && lines.getLast().startsWith("{");
    }

    /**
     * Every row of the first twenty has as many cells as the first, and more than one. In strict mode the first row must
     * also look like names, so two sentences with a comma each are not a table.
     */
    private static boolean looksDelimited(String head, char delimiter, boolean strict) {
        List<List<String>> rows = new ArrayList<>();
        var parser = new DelimitedParser(new java.io.StringReader(head), delimiter);
        try {
            for (var row = parser.next(); row != null && rows.size() < 20; row = parser.next()) {
                rows.add(row.cells().stream().map(c -> c.text().strip()).toList());
            }
        } catch (java.io.IOException e) {
            return false;
        }
        if (rows.isEmpty() || rows.getFirst().size() < 2) {
            return false;
        }
        if (!strict) {
            return true;
        }
        List<String> header = rows.getFirst();
        long same = rows.stream().filter(r -> r.size() == header.size()).count();
        return rows.size() >= 2 && same >= Math.max(2, rows.size() * 0.6)
                && header.stream().allMatch(c -> HEADER_CELL.matcher(c).matches() && c.split("\\s+").length <= 3)
                && header.stream().distinct().count() == header.size();
    }
}
