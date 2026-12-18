package io.joshuasalcedo.semantic.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.snakeyaml.engine.v2.api.Dump;
import org.snakeyaml.engine.v2.api.DumpSettings;
import org.snakeyaml.engine.v2.common.FlowStyle;

/** Turns a result into text, and puts text where the caller wants it. */
final class Renderer {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_CELL = 60;

    /** The result could not be written. */
    static final class WriteException extends RuntimeException {
        WriteException(String message) {
            super(message);
        }
    }

    private Renderer() {}

    static String json(JsonNode node, boolean pretty) {
        try {
            // the same line ending on every platform
            DefaultPrettyPrinter printer = new DefaultPrettyPrinter();
            DefaultIndenter indent = new DefaultIndenter("  ", "\n");
            printer.indentObjectsWith(indent);
            printer.indentArraysWith(indent);
            return (pretty ? JSON.writer(printer).writeValueAsString(node) : JSON.writeValueAsString(node)) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String yaml(JsonNode node) {
        DumpSettings settings = DumpSettings.builder().setDefaultFlowStyle(FlowStyle.BLOCK).setIndent(2)
                .setIndicatorIndent(0).setWidth(120).setBestLineBreak("\n").build();
        return new Dump(settings).dumpToString(plain(node));
    }

    private static Object plain(JsonNode node) {
        if (node instanceof ObjectNode o) {
            Map<String, Object> out = new LinkedHashMap<>();
            o.properties().forEach(e -> out.put(e.getKey(), plain(e.getValue())));
            return out;
        }
        if (node instanceof ArrayNode a) {
            List<Object> out = new ArrayList<>();
            a.forEach(i -> out.add(plain(i)));
            return out;
        }
        return node.isNull() ? null : node.isBoolean() ? (Object) node.asBoolean() : node.isIntegralNumber() ? node.bigIntegerValue()
                : node.isNumber() ? node.decimalValue() : node.asText();
    }

    /** The main list as aligned columns; nested values as compact JSON, long ones cut short. */
    static String table(ObjectNode result, String list, boolean color) {
        if (list == null || !(result.get(list) instanceof ArrayNode items)) {
            return text(result);
        }
        Set<String> columns = new LinkedHashSet<>();
        items.forEach(i -> i.fieldNames().forEachRemaining(columns::add));
        List<List<String>> rows = new ArrayList<>();
        rows.add(columns.stream().map(String::toUpperCase).toList());
        for (JsonNode item : items) {
            rows.add(columns.stream().map(c -> cell(item.get(c))).toList());
        }
        int[] widths = new int[columns.size()];
        rows.forEach(r -> {
            for (int i = 0; i < widths.length; i++) {
                widths[i] = Math.max(widths[i], r.get(i).codePointCount(0, r.get(i).length()));
            }
        });
        StringBuilder out = new StringBuilder();
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < widths.length; i++) {
                String cell = rows.get(r).get(i);
                line.append(cell).append(" ".repeat(widths[i] - cell.codePointCount(0, cell.length()) + 2));
            }
            String text = line.toString().stripTrailing();
            out.append(r == 0 && color ? "\u001b[1m" + text + "\u001b[0m" : text).append('\n');
        }
        if (result.has("total") && result.get("total").asLong() > items.size()) {
            out.append("(").append(items.size()).append(" of ").append(result.get("total").asLong()).append(")\n");
        }
        return columns.isEmpty() ? "(none)\n" : out.toString();
    }

    private static String cell(JsonNode value) {
        String text = value == null || value.isNull() ? "" : value.isValueNode() ? value.asText()
                : value instanceof ArrayNode a && a.valueStream().allMatch(JsonNode::isValueNode)
                ? String.join(", ", a.valueStream().map(JsonNode::asText).toList()) : value.toString();
        text = printable(text);
        return text.codePointCount(0, text.length()) <= MAX_CELL ? text
                : text.substring(0, text.offsetByCodePoints(0, MAX_CELL - 1)) + "…";
    }

    /** Input can hold terminal escape sequences; a person's screen should not run them. */
    private static String printable(String text) {
        return text.replaceAll("\\p{Cntrl}", " ");
    }

    static String text(ObjectNode result) {
        StringBuilder out = new StringBuilder();
        text(result, 0, out);
        return out.toString();
    }

    private static void text(JsonNode node, int depth, StringBuilder out) {
        String indent = "  ".repeat(depth);
        ((ObjectNode) node).properties().forEach(e -> {
            JsonNode value = e.getValue();
            if (value.isValueNode()) {
                out.append(indent).append(e.getKey()).append(": ").append(value.isNull() ? "-" : printable(value.asText())).append('\n');
            } else if (value instanceof ObjectNode o) {
                out.append(indent).append(e.getKey()).append(o.isEmpty() ? ": none\n" : ":\n");
                text(o, depth + 1, out);
            } else if (value.valueStream().allMatch(JsonNode::isValueNode)) {
                out.append(indent).append(e.getKey()).append(": ").append(value.isEmpty() ? "none"
                        : printable(String.join(", ", value.valueStream().map(JsonNode::asText).toList()))).append('\n');
            } else {
                out.append(indent).append(e.getKey()).append(":\n");
                for (JsonNode item : value) {
                    int start = out.length();
                    text(item instanceof ObjectNode ? item : Operation.object().set("item", item), depth + 2, out);
                    if (out.length() > start) {
                        out.replace(start + indent.length() + 2, start + indent.length() + 4, "- ");
                    }
                }
            }
        });
    }

    /** To stdout, or to a file that is complete or not there at all. */
    static void write(String text, OutputOptions options, Io io) {
        if (options.file == null) {
            PrintStream out = io.out();
            out.print(text);
            out.flush();
            if (out.checkError()) {
                throw new WriteException("stdout was closed before the result was written");
            }
            return;
        }
        Path target = options.file.toAbsolutePath();
        if (Files.exists(target) && !options.force) {
            throw new WriteException(options.file + " exists; pass --force to replace it");
        }
        Path part = null;
        try {
            part = Files.createTempFile(target.getParent(), ".semantic", ".part");
            Files.write(part, text.getBytes(StandardCharsets.UTF_8));
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try {
                if (part != null) {
                    Files.deleteIfExists(part);
                }
            } catch (IOException ignored) {
                // the first failure is the one to report
            }
            throw new WriteException("cannot write " + options.file + ": " + e.getClass().getSimpleName());
        }
    }
}
