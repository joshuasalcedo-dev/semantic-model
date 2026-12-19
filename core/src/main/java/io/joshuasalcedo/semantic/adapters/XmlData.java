package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.CharacterCodingException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * XML as objects: attributes and child elements are fields, a repeated child is an array, and an element with only text
 * is its text. Documents with a DOCTYPE are refused, so there are no entities to expand or fetch.
 *
 * <p>A small document is read whole. In one that is larger, or that a limit cuts short, the elements that repeat are read
 * one at a time as records, so its size does not matter.
 */
final class XmlData {

    /** Characters read to see where the records are, and the most a document may have to be read whole. */
    private static final int WHOLE = 16 * 1024 * 1024;

    private XmlData() {}

    static void read(Input input, Readers.Options options, Diagnostics diagnostics, RecordSink sink) throws IOException {
        Reader in = input.reader();
        StringBuilder start = new StringBuilder();
        char[] buffer = new char[16 * 1024];
        int n = 0;
        while (start.length() < WHOLE && (n = read(in, buffer, input)) >= 0) {
            start.append(buffer, 0, n);
        }
        if (n < 0 && !input.truncated()) {
            Readers.split(read(start.toString(), options.limits()), options, diagnostics, sink);
            return;
        }
        new Records(input, options, diagnostics, sink).read(start.toString(), in);
    }

    /** A limit can cut through a character, which is then the end and not an error. */
    private static int read(Reader in, char[] buffer, Input input) throws IOException {
        try {
            return in.read(buffer);
        } catch (CharacterCodingException e) {
            if (input.truncated()) {
                return -1;
            }
            throw e;
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        return factory;
    }

    static Datum read(String xml, Limits limits) {
        try {
            XMLStreamReader in = factory().createXMLStreamReader(new StringReader(xml));
            Datum root = Datum.raw("");
            while (in.hasNext()) {
                int event = in.next();
                if (event == XMLStreamConstants.DTD) {
                    throw doctype();
                }
                if (event == XMLStreamConstants.START_ELEMENT) {
                    root = element(in, limits, 1);
                }
            }
            // a root that only wraps one repeated element of plain values is a list of them
            return root instanceof Datum.Obj o && o.fields().size() == 1
                    && o.fields().values().iterator().next() instanceof Datum.Arr items
                    && !items.items().stream().allMatch(Datum.Obj.class::isInstance) ? items : root;
        } catch (XMLStreamException e) {
            throw malformed(e);
        }
    }

    private static InputException doctype() {
        return new InputException("unsafe", "the XML has a DOCTYPE; remove it to read the document");
    }

    private static InputException malformed(XMLStreamException e) {
        String place = e.getLocation() == null ? "" : " at line " + e.getLocation().getLineNumber();
        return new InputException("malformed", "not valid XML" + place);
    }

    private static Datum element(XMLStreamReader in, Limits limits, int depth) throws XMLStreamException {
        if (depth > limits.maxDepth()) {
            throw new InputException("over-limit", "the XML is nested deeper than --max-depth");
        }
        Map<String, Datum> fields = new LinkedHashMap<>();
        for (int i = 0; i < in.getAttributeCount(); i++) {
            if ("nil".equals(in.getAttributeLocalName(i)) && "true".equals(in.getAttributeValue(i))) {
                skip(in);
                return Datum.Leaf.NULL;
            }
            fields.put(in.getAttributeLocalName(i), Datum.raw(in.getAttributeValue(i)));
        }
        StringBuilder text = new StringBuilder();
        while (true) {
            switch (in.next()) {
                case XMLStreamConstants.START_ELEMENT -> {
                    fields.merge(in.getLocalName(), element(in, limits, depth + 1), Readers::append);
                    if (fields.size() > limits.maxFields()) {
                        throw new InputException("too-many-fields", "an element has more children than --max-fields");
                    }
                }
                case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA -> text.append(in.getText());
                case XMLStreamConstants.ENTITY_REFERENCE ->
                        throw new InputException("unsafe", "the XML uses an entity that is not predefined");
                case XMLStreamConstants.END_ELEMENT -> {
                    if (fields.isEmpty()) {
                        return Datum.raw(text.toString().strip());
                    }
                    if (!text.toString().isBlank()) {
                        fields.put("text", Datum.raw(text.toString().strip()));
                    }
                    return new Datum.Obj(fields);
                }
                default -> { }
            }
        }
    }

    private static void skip(XMLStreamReader in) throws XMLStreamException {
        for (int open = 1; open > 0; ) {
            int event = in.next();
            open += event == XMLStreamConstants.START_ELEMENT ? 1 : event == XMLStreamConstants.END_ELEMENT ? -1 : 0;
        }
    }

    /** The elements that repeat, as records; everything around them is held back and given at the end. */
    private static final class Records {
        private final Input input;
        private final Readers.Options options;
        private final Diagnostics diagnostics;
        private final RecordSink sink;
        private final Map<String, Datum> around = new LinkedHashMap<>();
        private boolean more = true;

        Records(Input input, Readers.Options options, Diagnostics diagnostics, RecordSink sink) {
            this.input = input;
            this.options = options;
            this.diagnostics = diagnostics;
            this.sink = sink;
        }

        void read(String start, Reader rest) throws IOException {
            List<String> list = list(start);
            if (list == null) {
                throw new InputException("too-large", "the XML is too large to hold in memory, and no element in its first part"
                        + " repeats, so it cannot be read in parts");
            }
            String record = list.removeLast();
            diagnostics.info("read-in-parts", "the document is large, so each " + record + " in " + String.join(".", list) + " is read as a record");
            try {
                XMLStreamReader in = factory().createXMLStreamReader(new Joined(new StringReader(start), rest));
                int inside = 0; // how many elements of the list's path are open
                while (more && in.hasNext()) {
                    switch (in.next()) {
                        case XMLStreamConstants.DTD -> throw doctype();
                        case XMLStreamConstants.START_ELEMENT -> {
                            String name = in.getLocalName();
                            if (inside < list.size() && name.equals(list.get(inside))) {
                                inside++;
                                for (int i = 0; i < in.getAttributeCount(); i++) {
                                    around.put(in.getAttributeLocalName(i), Datum.raw(in.getAttributeValue(i)));
                                }
                            } else if (inside == list.size()) {
                                long line = in.getLocation().getLineNumber();
                                Datum value = element(in, options.limits(), inside + 1);
                                if (value instanceof Datum.Obj || name.equals(record)) {
                                    give(list.subList(1, list.size()), name, value, line);
                                } else {
                                    around.merge(name, value, Readers::append);
                                }
                            } else if (inside > 0 && inside == list.size() - 1) {
                                beside(in, list.subList(1, inside), name, inside + 1);
                            } else {
                                around.merge(name, element(in, options.limits(), inside + 1), Readers::append);
                            }
                        }
                        case XMLStreamConstants.END_ELEMENT -> inside--;
                        case XMLStreamConstants.ENTITY_REFERENCE ->
                                throw new InputException("unsafe", "the XML uses an entity that is not predefined");
                        default -> { }
                    }
                }
            } catch (XMLStreamException e) {
                if (e.getNestedException() instanceof IOException io && !input.truncated()) {
                    throw io;
                }
                if (!input.truncated()) {
                    throw malformed(e);
                }
            }
            if (more && !around.isEmpty() && options.collection() == null) {
                around();
            }
        }

        private void around() {
            if (!options.explode()) {
                diagnostics.info("around-the-records", "what is outside the records is left out; semantic discover shows it");
                return;
            }
            Map<String, Datum> left = new LinkedHashMap<>();
            if (Readers.explode(new Datum.Obj(around), "", left, sink) && !left.isEmpty()) {
                sink.accept(Readers.DOCUMENT, new Datum.Obj(left), 0);
            }
        }

        /** An element next to the list, which may be a list itself: orders after customers. */
        private void beside(XMLStreamReader in, List<String> path, String name, int depth) throws XMLStreamException {
            List<String> here = new ArrayList<>(path);
            here.add(name);
            Map<String, Datum> fields = new LinkedHashMap<>();
            for (int i = 0; i < in.getAttributeCount(); i++) {
                fields.put(in.getAttributeLocalName(i), Datum.raw(in.getAttributeValue(i)));
            }
            Map<String, Long> lines = new HashMap<>();
            Set<String> repeated = new HashSet<>();
            StringBuilder text = new StringBuilder();
            while (more) {
                int event = in.next();
                if (event == XMLStreamConstants.END_ELEMENT) {
                    break;
                }
                if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    text.append(in.getText());
                }
                if (event != XMLStreamConstants.START_ELEMENT) {
                    continue;
                }
                String child = in.getLocalName();
                long line = in.getLocation().getLineNumber();
                Datum value = element(in, options.limits(), depth + 1);
                if (repeated.contains(child)) {
                    give(here, child, value, line);
                } else if (fields.get(child) instanceof Datum.Obj first && value instanceof Datum.Obj) {
                    repeated.add(child);
                    fields.remove(child);
                    give(here, child, first, lines.get(child));
                    give(here, child, value, line);
                } else {
                    lines.put(child, line);
                    fields.merge(child, value, Readers::append);
                }
            }
            if (fields.isEmpty() && repeated.isEmpty()) {
                around.merge(name, Datum.raw(text.toString().strip()), Readers::append);
            } else if (!fields.isEmpty()) {
                around.merge(name, new Datum.Obj(fields), Readers::append);
            }
        }

        private void give(List<String> path, String name, Datum value, long line) {
            if (!more) {
                return;
            }
            Datum record = value instanceof Datum.Obj ? value : Readers.object("value", value);
            if (options.collection() == null) {
                more = sink.accept(path.isEmpty() ? name : String.join(".", path) + "." + name, record, line);
                return;
            }
            Datum document = Readers.object(name, record); // --collection names a list by its place in the document
            for (String step : path.reversed()) {
                document = Readers.object(step, document);
            }
            more = sink.accept(null, document, line);
        }

        /** The path of the outermost element that has several children of one name, and that name last; or null. */
        private static List<String> list(String start) {
            List<String> path = new ArrayList<>();
            List<Map<String, Integer>> children = new ArrayList<>();
            try {
                XMLStreamReader in = factory().createXMLStreamReader(new StringReader(start));
                while (in.hasNext()) {
                    int event = in.next();
                    if (event == XMLStreamConstants.DTD) {
                        throw doctype();
                    }
                    if (event == XMLStreamConstants.START_ELEMENT) {
                        path.add(in.getLocalName());
                        children.add(new HashMap<>());
                    } else if (event == XMLStreamConstants.END_ELEMENT) {
                        children.removeLast();
                        String name = path.removeLast();
                        if (!children.isEmpty()) {
                            children.getLast().merge(name, 1, Integer::sum);
                        }
                    }
                }
            } catch (XMLStreamException e) {
                // where the first part ends; what is wrong in it is found when the records are read
            }
            for (int i = 0; i < path.size(); i++) {
                var most = children.get(i).entrySet().stream().max(Map.Entry.<String, Integer>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey()));
                if (most.isPresent() && most.get().getValue() > 1) {
                    List<String> found = new ArrayList<>(path.subList(0, i + 1));
                    found.add(most.get().getKey());
                    return found;
                }
            }
            return null;
        }
    }

    private static final class Joined extends Reader {
        private Reader current;
        private final Reader next;

        Joined(Reader first, Reader next) {
            this.current = first;
            this.next = next;
        }

        @Override
        public int read(char[] buffer, int from, int length) throws IOException {
            int n = current.read(buffer, from, length);
            if (n < 0 && current != next) {
                current = next;
                n = current.read(buffer, from, length);
            }
            return n;
        }

        @Override
        public void close() {
            // the input closes what it opened
        }
    }
}
