package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.Ordered;
import io.joshuasalcedo.semantic.detection.Match;
import io.joshuasalcedo.semantic.detection.Recognizer;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.SemanticType;
import io.joshuasalcedo.semantic.profiling.Scalars;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;

/** Commands about single values and values inside text. */
final class ValueCommands {

    private ValueCommands() {}

    static SemanticType type(Operation command, String id) {
        return SemanticType.of(id).orElseThrow(() -> new ParameterException(command.spec.commandLine(),
                "unsupported type '" + id + "'; one of " + String.join(", ", Recognizer.supported())));
    }

    /** Reads a value that is meant whole, without the line break a pipe adds. */
    static String value(InputOptions.Opened opened) {
        return opened.input().readAll().strip();
    }

    static void parts(ObjectNode node, Match m) {
        if (m.normalized() != null) {
            node.put("normalized", m.normalized());
        }
        if (!m.parts().isEmpty()) {
            ObjectNode parts = node.putObject("parts");
            m.parts().forEach(parts::put);
        }
    }

    @Command(name = "identify", description = "Say what one whole value is.",
            footer = {"", "Examples:", "  semantic identify \"149.99 USD\"", "  semantic identify 000123",
                    "  echo jane@example.com | semantic identify -"})
    static final class Identify extends Operation {
        @Mixin
        InputOptions in;

        @Parameters(index = "0", arity = "0..1", paramLabel = "VALUE", description = "The value, taken as text; - reads stdin.")
        String value;

        @Option(names = "--show-values", description = "Include the value when it is of a sensitive type.")
        boolean showValues;

        @Override
        public Integer call() {
            var opened = in.open(value, true, io(), spec, diagnostics);
            try (Input ignored = opened.input()) {
                String text = value(opened);
                List<Match> readings = Recognizer.identify(text);
                ObjectNode result = object().put("recognized", !readings.isEmpty());
                result.put("physicalType", text.isEmpty() ? "unknown" : Scalars.type(Datum.raw(text)).id());
                if (Scalars.hasLeadingZero(text)) {
                    diagnostics.info("leading-zero", "digits with a leading zero are kept as text: as a number they would change");
                }
                if (readings.isEmpty()) {
                    result.putNull("type");
                } else {
                    reading(result, readings.getFirst());
                }
                ArrayNode others = result.putArray("alternatives");
                readings.stream().skip(1).forEach(m -> reading(others.addObject(), m));
                return emit(describe(opened), result, null, null, Exit.OK);
            }
        }

        private void reading(ObjectNode node, Match m) {
            node.put("type", m.type().id()).put("confidence", m.confidence()).put("sensitive", m.type().sensitive());
            if (m.note() != null) {
                node.put("note", m.note());
            }
            if (m.type().sensitive() && !showValues) {
                node.put("preview", m.preview());
            } else {
                parts(node, m);
            }
        }
    }

    /** detect and scan: the same work, told apart by what INPUT means when nothing says. */
    abstract static class Finding extends Operation {
        @Mixin
        InputOptions in;

        @Mixin
        ListOptions list;

        @Option(names = "--type", split = ",", paramLabel = "TYPE", description = "Only these types.")
        List<String> types;

        @Option(names = "--show-values", description = "Include sensitive values instead of masking them.")
        boolean showValues;

        /** Characters one thread searches at a time. */
        private static final int PIECE = 16 * 1024;

        private record Line(String text, List<Match> matches) {}

        private long codePoints;
        private int line = 1;
        private int column = 1;
        private long total;

        int find(String input, boolean textFirst) {
            List<SemanticType> wanted = types == null ? null : types.stream().map(t -> type(this, t)).toList();
            var opened = in.open(input, textFirst, io(), spec, diagnostics);
            ObjectNode result = object();
            Map<String, Integer> counts = new TreeMap<>();
            ArrayNode matches = result.putArray("matches");
            try (Input source = opened.input(); Ordered<String, List<Line>> scanner = new Ordered<>(Finding::scan,
                    lines -> lines.forEach(l -> line(l, wanted, counts, matches)))) {
                BufferedReader reader = source.reader();
                StringBuilder piece = new StringBuilder();
                for (int c = reader.read(); c >= 0; c = reader.read()) {
                    piece.append((char) c);
                    if (piece.length() >= PIECE && (c == '\n' || piece.length() >= 4 * PIECE && Character.isWhitespace(c))) {
                        scanner.add(piece.toString());
                        piece.setLength(0);
                    }
                }
                scanner.add(piece.toString());
                scanner.finish();
            } catch (IOException e) {
                if (!opened.input().truncated()) {
                    throw opened.input().wrap(e);
                }
            }
            if (opened.input().truncated()) {
                diagnostics.warning("truncated", "reading stopped at --max-bytes; later values are not listed", null);
            }
            result.put("total", total);
            ObjectNode summary = result.putObject("counts");
            counts.forEach(summary::put);
            result.put("offsets", "start and end are Unicode code points from 0, end exclusive; line and column count from 1");
            return emit(describe(opened), result, "matches", list, Exit.OK);
        }

        /** Line by line, so that no value runs over a line's end. */
        private static List<Line> scan(String piece) {
            List<Line> lines = new java.util.ArrayList<>();
            for (int from = 0; from < piece.length(); ) {
                int end = piece.indexOf('\n', from) + 1;
                String text = piece.substring(from, end == 0 ? piece.length() : end);
                lines.add(new Line(text, Recognizer.scan(text)));
                from += text.length();
            }
            return lines;
        }

        private void line(Line scanned, List<SemanticType> wanted, Map<String, Integer> counts, ArrayNode matches) {
            String text = scanned.text();
            int from = 0;
            for (Match m : scanned.matches()) {
                advance(text, from, m.start());
                from = m.start();
                if (wanted != null && !wanted.contains(m.type())) {
                    continue;
                }
                counts.merge(m.type().id(), 1, Integer::sum);
                if (++total > list.limit) {
                    continue;
                }
                ObjectNode node = matches.addObject().put("type", m.type().id()).put("start", codePoints)
                        .put("end", codePoints + text.codePointCount(m.start(), m.end())).put("line", line).put("column", column)
                        .put("confidence", m.confidence());
                boolean shown = showValues || !m.type().sensitive();
                node.put(shown ? "text" : "preview", shown ? m.text() : m.preview());
                if (shown) {
                    parts(node, m);
                }
                if (m.note() != null) {
                    node.put("note", m.note());
                }
            }
            advance(text, from, text.length());
        }

        private void advance(String text, int from, int to) {
            for (int i = from; i < to; i += Character.charCount(text.codePointAt(i))) {
                codePoints++;
                column++;
                if (text.charAt(i) == '\n') {
                    line++;
                    column = 1;
                }
            }
        }
    }

    @Command(name = "detect", description = "Find every value inside a text, with its type and position.",
            footer = {"", "Examples:", "  semantic detect \"Contact me at jane@example.com\"",
                    "  semantic detect \"Pay $20.00 by 2026-01-31\" --format table"})
    static final class Detect extends Finding {
        @Parameters(index = "0", arity = "0..1", paramLabel = "TEXT", description = "The text itself; - reads stdin.")
        String text;

        @Override
        public Integer call() {
            return find(text, true);
        }
    }

    @Command(name = "scan", description = "Find every value inside a file, with its type and position.",
            footer = {"", "Examples:", "  semantic scan notes.txt", "  semantic scan notes.txt --type email,phone --limit 20"})
    static final class Scan extends Finding {
        @Parameters(index = "0", arity = "0..1", paramLabel = "INPUT", description = "A file; - reads stdin.")
        String file;

        @Override
        public Integer call() {
            return find(file, false);
        }
    }

    @Command(name = "parse", description = "Read one value into its parts and one normal spelling. Prints the value.",
            footer = {"", "Examples:", "  semantic parse \"2.5 kg\"", "  semantic parse \"+63 917 555 0142\" --type phone"})
    static final class Parse extends Operation {
        @Mixin
        InputOptions in;

        @Parameters(index = "0", arity = "0..1", paramLabel = "VALUE", description = "The value, taken as text; - reads stdin.")
        String value;

        @Option(names = "--type", paramLabel = "TYPE", description = "Read it as this type only.")
        String type;

        @Override
        public Integer call() {
            SemanticType wanted = type == null ? null : type(this, type);
            var opened = in.open(value, true, io(), spec, diagnostics);
            try (Input ignored = opened.input()) {
                String text = value(opened);
                Optional<Match> match = wanted == null ? Recognizer.identify(text).stream().findFirst() : Recognizer.parseAs(wanted, text);
                ObjectNode result = object().put("parsed", match.isPresent());
                match.ifPresentOrElse(m -> {
                    result.put("type", m.type().id()).put("text", m.text()).put("confidence", m.confidence());
                    parts(result, m);
                    if (m.normalized() == null) {
                        result.putNull("normalized");
                    }
                    if (m.note() != null) {
                        result.put("note", m.note());
                    }
                }, () -> result.put("reason", wanted == null ? "no supported type reads this value"
                        : "this is not a valid " + wanted.id()));
                return emit(describe(opened), result, null, null, match.isPresent() ? Exit.OK : Exit.NEGATIVE);
            }
        }
    }

    @Command(name = "value", description = "Check one value against a type. Exits with 1 when it is not valid.",
            footer = {"", "Example:", "  semantic validate value \"jane@example.com\" --type email"})
    static final class ValidateValue extends Operation {
        @Mixin
        InputOptions in;

        @Parameters(index = "0", arity = "0..1", paramLabel = "VALUE", description = "The value, taken as text; - reads stdin.")
        String value;

        @Option(names = "--type", required = true, paramLabel = "TYPE", description = "The type it has to be.")
        String type;

        @Override
        public Integer call() {
            SemanticType wanted = type(this, type);
            var opened = in.open(value, true, io(), spec, diagnostics);
            try (Input ignored = opened.input()) {
                Optional<Match> match = Recognizer.parseAs(wanted, value(opened));
                ObjectNode result = object().put("valid", match.isPresent()).put("type", wanted.id());
                if (match.isEmpty()) {
                    result.put("reason", "this is not a valid " + wanted.id());
                } else if (match.get().note() != null) {
                    result.put("note", match.get().note());
                }
                return emit(describe(opened), result, null, null, match.isPresent() ? Exit.OK : Exit.NEGATIVE);
            }
        }
    }

    /** Counts of each kind of value in text that has no records. */
    static Map<SemanticType, double[]> count(Iterable<String> texts) {
        Map<SemanticType, double[]> counts = new LinkedHashMap<>();
        for (String text : texts) {
            for (Match m : Recognizer.scan(text)) {
                double[] c = counts.computeIfAbsent(m.type(), k -> new double[2]);
                c[0]++;
                c[1] += m.confidence();
            }
        }
        return counts;
    }
}
