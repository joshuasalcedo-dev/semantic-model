package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.api.lowlevel.Compose;
import org.snakeyaml.engine.v2.common.ScalarStyle;
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException;
import org.snakeyaml.engine.v2.exceptions.YamlEngineException;
import org.snakeyaml.engine.v2.nodes.MappingNode;
import org.snakeyaml.engine.v2.nodes.Node;
import org.snakeyaml.engine.v2.nodes.NodeTuple;
import org.snakeyaml.engine.v2.nodes.ScalarNode;
import org.snakeyaml.engine.v2.nodes.SequenceNode;
import org.snakeyaml.engine.v2.nodes.Tag;

/** YAML as a node tree. No tag ever builds an object: an unknown one is reported and its value read as text. */
public final class YamlData {

    private static final int MAX_NODES = 5_000_000;

    private final Limits limits;
    private final Diagnostics diagnostics;
    private final Map<Node, Boolean> open = new IdentityHashMap<>();
    private int nodes;

    private YamlData(Limits limits, Diagnostics diagnostics) {
        this.limits = limits;
        this.diagnostics = diagnostics;
    }

    /** Every document in the stream. */
    public static List<Datum> read(String yaml, Limits limits, Diagnostics diagnostics) {
        LoadSettings settings = LoadSettings.builder().setMaxAliasesForCollections(50).setAllowDuplicateKeys(true)
                .setCodePointLimit(Limits.MAX_DOCUMENT_CHARS).setLabel("input").build();
        YamlData reader = new YamlData(limits, diagnostics);
        List<Datum> documents = new ArrayList<>();
        try {
            for (Node node : new Compose(settings).composeAllFromString(yaml)) {
                documents.add(reader.convert(node, 0));
            }
        } catch (MarkedYamlEngineException e) {
            throw new InputException("malformed", "not valid YAML"
                    + e.getProblemMark().map(m -> " at line " + (m.getLine() + 1)).orElse(""));
        } catch (YamlEngineException | StackOverflowError e) {
            throw new InputException("malformed", "not valid YAML, or over its nesting and alias limits");
        }
        return documents;
    }

    private Datum convert(Node node, int depth) {
        if (depth > limits.maxDepth()) {
            throw new InputException("over-limit", "the YAML is nested deeper than --max-depth");
        }
        if (++nodes > MAX_NODES) {
            throw new InputException("over-limit", "the YAML expands to over " + MAX_NODES + " nodes");
        }
        if (node instanceof ScalarNode s) {
            return scalar(s);
        }
        if (open.put(node, true) != null) {
            throw new InputException("over-limit", "the YAML refers to itself");
        }
        try {
            if (node instanceof SequenceNode s) {
                List<Datum> items = new ArrayList<>();
                for (Node item : s.getValue()) {
                    items.add(convert(item, depth + 1));
                }
                return new Datum.Arr(items);
            }
            Map<String, Datum> fields = new LinkedHashMap<>();
            for (NodeTuple tuple : ((MappingNode) node).getValue()) {
                if (!(tuple.getKeyNode() instanceof ScalarNode key)) {
                    diagnostics.warning("complex-key", "a mapping key is not a scalar; the entry was left out", null);
                    continue;
                }
                if (fields.put(key.getValue(), convert(tuple.getValueNode(), depth + 1)) != null) {
                    diagnostics.warning("duplicate-key", "a mapping has the same key twice; the last one is used", line(key));
                }
                if (fields.size() > limits.maxFields()) {
                    throw new InputException("too-many-fields", "a mapping has more keys than --max-fields");
                }
            }
            return new Datum.Obj(fields);
        } finally {
            open.remove(node);
        }
    }

    private static String line(Node node) {
        return node.getStartMark().map(m -> "line " + (m.getLine() + 1)).orElse(null);
    }

    private Datum scalar(ScalarNode node) {
        Tag tag = node.getTag();
        if (tag.equals(Tag.NULL)) {
            return Datum.Leaf.NULL;
        }
        if (tag.equals(Tag.INT) || tag.equals(Tag.FLOAT)) {
            return new Datum.Leaf(Datum.Kind.NUMBER, node.getValue());
        }
        if (tag.equals(Tag.BOOL)) {
            return new Datum.Leaf(Datum.Kind.BOOLEAN, node.getValue().toLowerCase(java.util.Locale.ROOT));
        }
        if (!tag.equals(Tag.STR)) {
            diagnostics.warning("ignored-tag", "a YAML tag was ignored and its value read as text", line(node));
        }
        // an unquoted 2026-01-31 is text to YAML, but whoever wrote it did not say it was
        return node.getScalarStyle() == ScalarStyle.PLAIN ? Datum.raw(node.getValue()) : Datum.string(node.getValue());
    }
}
