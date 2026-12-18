package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Milestone 07: variables in repeated messages, and differences between two inputs. */
class ComparisonTest {

    private static Cli variables(String text, String... more) {
        String[] args = new String[more.length + 3];
        args[0] = "variables";
        args[1] = "--input-format";
        args[2] = "text";
        System.arraycopy(more, 0, args, 3, more.length);
        return Cli.piped(text, args);
    }

    /** Puts every message back together from the output alone. */
    private static void rebuild(String text, Cli run) {
        List<String> messages = text.lines().filter(l -> !l.isBlank()).toList();
        for (JsonNode t : run.result().get("templates")) {
            assertTrue(t.get("rebuildsEveryMessage").asBoolean());
            for (JsonNode number : t.get("messages")) {
                int[] source = messages.get(number.asInt() - 1).codePoints().toArray();
                StringBuilder out = new StringBuilder();
                for (JsonNode part : t.get("parts")) {
                    if (part.has("text")) {
                        out.append(part.get("text").asText());
                        continue;
                    }
                    JsonNode variable = t.get("variables").valueStream().filter(v -> v.get("name").equals(part.get("variable"))).findFirst().orElseThrow();
                    JsonNode span = variable.get("spans").valueStream().filter(s -> s.get("message").equals(number)).findFirst().orElseThrow();
                    out.append(new String(source, span.get("start").asInt(), span.get("end").asInt() - span.get("start").asInt()));
                }
                assertEquals(messages.get(number.asInt() - 1), out.toString());
            }
        }
    }

    @Test
    void recoversTheInvoiceTemplate() {
        Cli run = Cli.run("variables", Cli.fixture("replies.txt"));
        assertEquals("Hello ${customerName}, your invoice ${invoiceNumber} is due ${dueDate}.", run.result().at("/templates/0/template").asText());
        JsonNode due = run.result().at("/templates/0/variables/2");
        assertEquals("relative-date", due.get("type").asText());
        assertFalse(due.get("resolved").asBoolean());
        assertFalse(run.out().contains("Joshua"));
        assertTrue(Cli.run("variables", Cli.fixture("replies.txt"), "--show-values").out().contains("Joshua"));
        assertEquals("Hello {{customerName}}, your invoice {{invoiceNumber}} is due {{dueDate}}.",
                Cli.run("variables", Cli.fixture("replies.txt"), "--open", "{{", "--close", "}}").result().at("/templates/0/template").asText());
    }

    @Test
    void groupsMessagesAndKeepsMultiWordValuesWhole() {
        Cli run = Cli.run("variables", Cli.fixture("support.txt"));
        assertEquals(2, run.result().get("templates").size());
        assertEquals("Hi ${customerName}, thanks for writing. Your ticket ${ticketNumber} is open.", run.result().at("/templates/0/template").asText());
        assertEquals(3, run.result().at("/templates/0/matched").asInt());
    }

    @Test
    void rebuildsDifficultMessages() {
        for (String text : List.of(
                "Pay 5 USD now, Ana. Pay now!\nPay 7 USD now, Ben. Pay now!",
                "Your code is 1234.\nYour code is .\nYour code is 99.",
                "お客様の注文 A-12 は明日届きます\nお客様の注文 B-99 は金曜日届きます",
                "Merhaba Işıl 😀, sipariş 12 hazır\nMerhaba Çağrı Öz, sipariş 4 hazır",
                "Ana wrote to Ana at 10:30\nBen wrote to Ben at 11:45",
                "the the the cat\nthe cat the dog",
                "x\ny")) {
            Cli run = variables(text);
            assertEquals(0, run.exit(), run.err());
            rebuild(text, run);
        }
    }

    @Test
    void marksOptionalRepeatedAndMixedVariables() {
        Cli optional = variables("Hi Ana, your order 12 shipped today.\nHi Ben, your order 13 shipped.\n");
        assertTrue(optional.result().at("/templates/0/variables").valueStream().anyMatch(v -> v.get("optional").asBoolean()), optional.out());
        Cli repeated = variables("Ana wrote to Ana\nBen wrote to Ben");
        assertEquals(1, repeated.result().at("/templates/0/variables").size());
        Cli dates = variables("Your bill is due tomorrow.\nYour bill is due 2026-01-31.");
        assertEquals("date", dates.result().at("/templates/0/variables/0/type").asText());
        assertFalse(dates.result().at("/templates/0/variables/0/resolved").asBoolean());
        Cli single = variables("Invoice INV-1 is due tomorrow.");
        assertTrue(single.diagnosed("one-message"));
        assertEquals("Invoice ${invoiceNumber} is due ${dueDate}.", single.result().at("/templates/0/template").asText());
        assertTrue(variables("cost ${x} for Ana\ncost ${x} for Ben").diagnosed("delimiter-in-text"));
    }

    @Test
    void readsMessagesFromRecordsAndParagraphs() {
        Cli field = Cli.piped("{\"m\":\"Hi Ana!\"}\n{\"m\":\"Hi Ben!\"}\n", "variables", "--field", "m");
        assertEquals("Hi ${customerName}!", field.result().at("/templates/0/template").asText());
        assertEquals(3, Cli.piped("{\"m\":\"Hi Ana!\"}\n{\"m\":\"Hi Ben!\"}\n", "variables").exit());
        assertEquals(2, Cli.piped("Hi Ana,\nbye\n\nHi Ben,\nbye\n", "variables", "--messages", "paragraph").result().get("messages").asInt());
    }

    @Test
    void comparesSchemaRevisions() {
        Cli run = Cli.run("diff", Cli.fixture("v1.sql"), Cli.fixture("v2.sql"));
        assertEquals("compare", run.json().get("operation").asText());
        for (String expected : List.of("length-changed Customer.full name 50 20 confirmed breaking", "nullability-changed Customer.email optional required confirmed breaking",
                "nullability-changed Order.customer_id required optional confirmed review", "precision-changed Order.total 10,2 12,2 confirmed compatible",
                "property-removed Order.phone_number string null confirmed breaking", "property-added Order.phone null string confirmed compatible",
                "possible-rename Order.phone_number phone_number phone speculative review", "enum-values-removed Customer.level silver null confirmed breaking",
                "enum-values-added Customer.level null bronze confirmed review", "constraint-changed Customer.age minimum 0 minimum 18 confirmed breaking",
                "entity-added Refund null Refund confirmed compatible", "cardinality-changed Order.customer one zero-or-one confirmed review")) {
            assertTrue(run.result().get("changes").valueStream().map(c -> String.join(" ", List.of(c.get("kind").asText(), c.get("path").asText(),
                    c.get("before").asText(), c.get("after").asText(), c.get("certainty").asText(), c.get("compatibility").asText())))
                    .toList().contains(expected), expected + "\n" + run.result().get("changes").toPrettyString());
        }
        assertEquals(0, run.exit());
        assertEquals(1, Cli.run("diff", Cli.fixture("v1.sql"), Cli.fixture("v2.sql"), "--fail-on", "breaking").exit());
        Cli same = Cli.run("compare", Cli.fixture("v1.sql"), Cli.fixture("v1.sql"), "--fail-on", "any");
        assertEquals(0, same.exit());
        assertTrue(same.result().get("identical").asBoolean());
    }

    @Test
    void comparesDataAcrossFormatsAndReportsDrift() {
        assertTrue(Cli.run("compare", Cli.fixture("customers.csv"), Cli.fixture("customers.json")).result().get("identical").asBoolean());
        Cli drift = Cli.piped("name,email,age,department\nA,a@example.com,30,Legal\nB,b@example.com,90,Sales\nC,c@example.com,20,Legal\n", "compare", Cli.fixture("customers.csv"), "-");
        List<String> kinds = drift.result().get("changes").valueStream().map(c -> c.get("kind").asText()).toList();
        assertTrue(kinds.containsAll(List.of("coverage-drift", "range-drift", "category-drift", "nullability-drift")), kinds.toString());
        assertEquals(0, drift.result().get("confirmed").asInt());
        assertTrue(drift.diagnosed("sampled"));
    }

    @Test
    void comparesTwoRecordsFieldByField() {
        Cli run = Cli.run("compare", "{\"name\":\"Ana\",\"age\":3,\"tags\":[1,2]}", "{\"name\":\"Bea\",\"age\":\"3\",\"city\":\"X\",\"tags\":[1]}");
        assertEquals("record", run.result().get("comparing").asText());
        assertEquals("(withheld)", run.item("changes", "path", "name").get("before").asText());
        assertEquals("field-type-changed", run.item("changes", "path", "age").get("kind").asText());
        assertEquals("length-changed", run.item("changes", "path", "tags").get("kind").asText());
        assertEquals(2, Cli.run("compare", "-", "-").exit());
        assertEquals(3, Cli.run("compare", "a.json", "b.json").exit());
    }
}
