package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Datum;
import java.io.StringReader;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

/**
 * XML as objects: attributes and child elements are fields, a repeated child is an array, and an element with only text
 * is its text. Documents with a DOCTYPE are refused, so there are no entities to expand or fetch.
 */
final class XmlData {

    private XmlData() {}

    static Datum read(String xml, Limits limits) {
        XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, false);
        factory.setProperty(XMLInputFactory.IS_COALESCING, true);
        try {
            XMLStreamReader in = factory.createXMLStreamReader(new StringReader(xml));
            Datum root = Datum.raw("");
            while (in.hasNext()) {
                int event = in.next();
                if (event == XMLStreamConstants.DTD) {
                    throw new InputException("unsafe", "the XML has a DOCTYPE; remove it to read the document");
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
            String place = e.getLocation() == null ? "" : " at line " + e.getLocation().getLineNumber();
            throw new InputException("malformed", "not valid XML" + place);
        }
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
}
