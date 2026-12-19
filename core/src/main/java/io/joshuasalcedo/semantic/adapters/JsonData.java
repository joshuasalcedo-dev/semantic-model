package io.joshuasalcedo.semantic.adapters;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import io.joshuasalcedo.semantic.model.Datum;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON and JSON Lines, token by token, so numbers keep their spelling and big arrays are not held in memory. */
public final class JsonData {

    private JsonData() {}

    private static JsonFactory factory(Limits limits) {
        return JsonFactory.builder().streamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(limits.maxDepth()).maxStringLength(5_000_000).maxNumberLength(1000).build()).build();
    }

    /** One document held in memory. */
    public static Datum parse(String json, Limits limits, Diagnostics diagnostics) {
        try (JsonParser p = factory(limits).createParser(json)) {
            p.nextToken();
            Datum value = value(p, limits, diagnostics, NO_CUT);
            end(p);
            return value;
        } catch (IOException e) {
            throw malformed(e);
        }
    }

    static void document(Input input, Readers.Options options, Diagnostics diagnostics, RecordSink sink) throws IOException {
        Limits limits = options.limits();
        Cut cut = new Cut(() -> options.recover() || input.truncated());
        try (JsonParser p = factory(limits).createParser(input.reader())) {
            p.disable(JsonParser.Feature.AUTO_CLOSE_SOURCE);
            JsonToken first = p.nextToken();
            if (first == null) {
                return;
            }
            if (first != JsonToken.START_ARRAY) {
                input.hold();
                Datum value = value(p, limits, diagnostics, cut);
                if (!cut.happened) {
                    end(p);
                }
                Readers.split(value, options, diagnostics, sink);
                recovered(cut, input, diagnostics);
                return;
            }
            while (p.nextToken() != JsonToken.END_ARRAY) {
                long line = p.currentToken() == null ? 0 : p.currentTokenLocation().getLineNr();
                Datum item = value(p, limits, diagnostics, NO_CUT);
                if (!sink.accept(null, item instanceof Datum.Obj ? item : Readers.object("value", item), line)) {
                    return;
                }
            }
            end(p);
        } catch (JacksonException e) {
            if (!cut.allowed.getAsBoolean()) {
                throw malformed(e);
            }
            cut.happened = true;
            cut.line = e.getLocation() == null ? 0 : e.getLocation().getLineNr();
            recovered(cut, input, diagnostics);
        }
    }

    private static void recovered(Cut cut, Input input, Diagnostics diagnostics) {
        if (cut.happened && !input.truncated()) {
            diagnostics.warning("recovered", "the JSON breaks off here; everything complete before it was read, and counts cover only that",
                    "line " + cut.line);
        }
    }

    /** Whether a document that breaks off may be used up to there, and whether it did. */
    private static final class Cut {
        private final java.util.function.BooleanSupplier allowed;
        private boolean happened;
        private int line;

        Cut(java.util.function.BooleanSupplier allowed) {
            this.allowed = allowed;
        }

        /** Keeps what was read so far, or passes the error on. */
        void at(JacksonException e) throws JacksonException {
            if (!allowed.getAsBoolean()) {
                throw e;
            }
            if (!happened) {
                line = e.getLocation() == null ? 0 : e.getLocation().getLineNr();
            }
            happened = true;
        }
    }

    private static final Cut NO_CUT = new Cut(() -> false);

    static void lines(Input input, Limits limits, Diagnostics diagnostics, RecordSink sink) throws IOException {
        JsonFactory factory = factory(limits);
        BufferedReader reader = input.reader();
        long number = 0;
        for (String line = reader.readLine(); line != null; line = reader.readLine()) {
            number++;
            if (line.isBlank()) {
                continue;
            }
            Datum record;
            try (JsonParser p = factory.createParser(line)) {
                p.nextToken();
                record = value(p, limits, diagnostics, NO_CUT);
                if (p.nextToken() != null) {
                    throw new JsonParseException(p, "more than one value");
                }
            } catch (JacksonException | InputException e) {
                if (!input.truncated()) {
                    diagnostics.warning("malformed-record", e instanceof InputException ? e.getMessage()
                            : "not one valid JSON value", "line " + number);
                }
                continue;
            }
            if (!sink.accept(null, record instanceof Datum.Obj ? record : Readers.object("value", record), number)) {
                return;
            }
        }
    }

    private static void end(JsonParser p) throws IOException {
        if (p.nextToken() != null) {
            throw new InputException("malformed", "there is more after the end of the JSON document at " + at(p)
                    + "; for one document per line pass --input-format jsonl");
        }
    }

    /** With a cut, a list loses the item it broke off in, and an object keeps the fields that were complete. */
    private static Datum value(JsonParser p, Limits limits, Diagnostics diagnostics, Cut cut) throws IOException {
        JsonToken token = p.currentToken();
        if (token == null) {
            throw new JsonParseException(p, "unexpected end");
        }
        switch (token) {
            case START_OBJECT -> {
                Map<String, Datum> fields = new LinkedHashMap<>();
                try {
                    while (p.nextToken() == JsonToken.FIELD_NAME) {
                        String name = p.currentName();
                        p.nextToken();
                        if (fields.put(name, value(p, limits, diagnostics, cut)) != null) {
                            diagnostics.warning("duplicate-key", "an object has the same key twice; the last one is used", at(p));
                        }
                        if (cut.happened) {
                            break;
                        }
                        if (fields.size() > limits.maxFields()) {
                            throw new InputException("too-many-fields", "an object has more keys than --max-fields at " + at(p));
                        }
                    }
                } catch (JacksonException e) {
                    cut.at(e);
                }
                return new Datum.Obj(fields);
            }
            case START_ARRAY -> {
                List<Datum> items = new ArrayList<>();
                try {
                    while (p.nextToken() != JsonToken.END_ARRAY) {
                        Datum item = value(p, limits, diagnostics, cut);
                        if (cut.happened) {
                            break;
                        }
                        items.add(item);
                    }
                } catch (JacksonException e) {
                    cut.at(e);
                }
                return new Datum.Arr(items);
            }
            case VALUE_NULL -> {
                return Datum.Leaf.NULL;
            }
            case VALUE_TRUE, VALUE_FALSE -> {
                return new Datum.Leaf(Datum.Kind.BOOLEAN, p.getText());
            }
            case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> {
                return new Datum.Leaf(Datum.Kind.NUMBER, p.getText());
            }
            case VALUE_STRING -> {
                return Datum.string(p.getText());
            }
            default -> throw new JsonParseException(p, "unexpected " + token);
        }
    }

    private static String at(JsonParser p) {
        return "line " + p.currentTokenLocation().getLineNr();
    }

    /** Jackson's own message quotes the input, so only the place is passed on. */
    private static InputException malformed(IOException e) {
        String place = e instanceof JacksonException j && j.getLocation() != null
                ? " at line " + j.getLocation().getLineNr() + ", column " + j.getLocation().getColumnNr() : "";
        return e instanceof StreamConstraintsException
                ? new InputException("over-limit", "the JSON is nested deeper or has longer values than allowed" + place)
                : new InputException("malformed", "not valid JSON" + place
                        + "; if the file was cut short, --recover reads what is complete");
    }
}
