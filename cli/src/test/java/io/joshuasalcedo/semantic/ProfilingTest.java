package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Milestone 03: what is counted, against what, and what is kept out of sight. */
class ProfilingTest {

    private static void counts(JsonNode f, int observations, int present, int missing, int nulls, int blank, int usable) {
        assertEquals(List.of(observations, present, missing, nulls, blank, usable), List.of(f.get("observations").asInt(),
                f.get("present").asInt(), f.get("missing").asInt(), f.get("null").asInt(), f.get("blank").asInt(), f.get("usable").asInt()));
    }

    @Test
    void reproducesTheCustomerExample() {
        Cli run = Cli.run("profile", Cli.fixture("customers.csv"));
        JsonNode name = run.item("fields", "path", "name");
        counts(name, 3, 3, 0, 0, 0, 3);
        assertEquals(1.0, name.get("uniqueness").asDouble());
        counts(run.item("fields", "path", "email"), 3, 3, 0, 0, 1, 2);
        assertEquals("email", run.item("fields", "path", "email").get("semanticType").asText());
        JsonNode age = run.item("fields", "path", "age");
        assertEquals("integer 28 35", age.get("type").asText() + " " + age.get("minimum").asText() + " " + age.get("maximum").asText());
        JsonNode department = run.item("fields", "path", "department");
        assertEquals("Engineering", department.at("/frequent/0/value").asText());
        assertEquals(2, department.at("/frequent/0/count").asInt());
        assertEquals(1, department.get("duplicates").asInt());
        assertTrue(run.result().at("/sampling/complete").asBoolean());
    }

    @Test
    void countsMissingNullAndBlankApart() {
        Cli run = Cli.piped("[{\"a\":1,\"b\":null},{\"a\":\"\"},{\"b\":\" \"},{\"a\":2,\"b\":\"x\",\"late\":true}]", "profile");
        counts(run.item("fields", "path", "a"), 4, 3, 1, 0, 1, 2);
        counts(run.item("fields", "path", "b"), 4, 3, 1, 1, 1, 1);
        counts(run.item("fields", "path", "late"), 4, 1, 3, 0, 0, 1);
    }

    @Test
    void nestedFieldsCountTheirOwnParent() {
        Cli run = Cli.run("profile", Cli.fixture("maintenance.yaml"));
        assertEquals(2, run.item("fields", "path", "facility.code").get("observations").asInt());
        assertEquals(2, run.item("fields", "path", "tasks[].step").get("observations").asInt());
        assertEquals("string", run.item("fields", "path", "workOrder").get("type").asText());
        Cli found = Cli.run("discover", Cli.fixture("maintenance.yaml"));
        assertEquals("0 to 2 items, each a record", found.item("findings", "kind", "array").get("detail").asText());
        assertTrue(found.item("findings", "kind", "nested").get("detail").asText().contains("2 of 2"));
    }

    @Test
    void handlesEmptyAllNullAndMixedFields() {
        assertEquals(0, Cli.piped("[]", "profile").result().get("fields").size());
        Cli run = Cli.piped("[{\"n\":null,\"m\":1},{\"n\":null,\"m\":\"one\"},{\"n\":null,\"m\":{\"x\":1}}]", "profile");
        JsonNode none = run.item("fields", "path", "n");
        assertEquals("unknown", none.get("type").asText());
        assertFalse(none.has("distinct"));
        JsonNode mixed = run.item("fields", "path", "m");
        assertEquals("json", mixed.get("type").asText());
        assertTrue(mixed.get("notes").toString().contains("different types"));
    }

    @Test
    void distinguishesExactFromSuspectedDuplicates() {
        Cli run = Cli.piped("name,city\nAna,Cebu\nBen,Davao\nAna,Cebu\nBEN, davao!\n", "discover");
        JsonNode groups = run.result().get("duplicates");
        assertEquals(2, groups.size());
        assertEquals("[1,3]", run.item("duplicates", "certainty", "exact").get("records").toString());
        assertEquals("[2,4]", run.item("duplicates", "certainty", "suspected").get("records").toString());
        assertEquals(1, run.result().at("/collections/0/exactCopies").asInt());
        assertEquals("[1,3]", Cli.piped("[{\"a\":1,\"b\":2},{\"a\":2,\"b\":2},{\"b\":2,\"a\":1}]", "discover")
                .item("duplicates", "certainty", "exact").get("records").toString());
    }

    @Test
    void aSampleIsNeverPresentedAsThePopulation() {
        StringBuilder csv = new StringBuilder("id,late\n");
        for (int i = 0; i < 1000; i++) {
            csv.append(i).append(',').append(i == 999 ? "x" : "").append('\n');
        }
        JsonNode head = Cli.piped(csv.toString(), "profile", "--sample", "10").result().get("sampling");
        assertEquals("head", head.get("method").asText());
        assertEquals(10, head.get("analyzed").asInt());
        assertTrue(head.get("population").isNull());
        assertFalse(head.get("complete").asBoolean());
        Cli even = Cli.piped(csv.toString(), "profile", "--sample", "10", "--sample-method", "reservoir");
        assertEquals(1000, even.result().at("/sampling/population").asInt());
        assertEquals(10, even.item("fields", "path", "id").get("observations").asInt());
        assertTrue(even.item("fields", "path", "id").get("maximum").asInt() > 9);
        assertEquals(even.out(), Cli.piped(csv.toString(), "profile", "--sample", "10", "--sample-method", "reservoir").out());
    }

    @Test
    void largeCollectionsStayBoundedAndExact() {
        StringBuilder csv = new StringBuilder("id,kind,amount\n");
        for (int i = 0; i < 60_000; i++) {
            csv.append("K").append(i % 30_000).append(',').append(i % 3 == 0 ? "a" : "b").append(',').append(i).append(".5\n");
        }
        Cli run = Cli.piped(csv.toString(), "profile");
        JsonNode id = run.item("fields", "path", "id");
        assertEquals(30_000, id.get("distinct").asInt());
        assertTrue(id.get("distinctExact").asBoolean());
        assertEquals(30_000, id.get("duplicates").asInt());
        assertEquals("59999.5", run.item("fields", "path", "amount").get("maximum").asText());
        assertEquals(40_000, run.item("fields", "path", "kind").at("/frequent/0/count").asInt());
    }

    @Test
    void sensitiveFieldsShowNoValues() {
        Cli run = Cli.run("profile", Cli.fixture("customers.csv"));
        assertFalse(run.out().contains("joshua@") || run.out().contains("Mary"));
        assertEquals("sensitive: personal", run.item("fields", "path", "email").get("withheld").asText());
        Cli more = Cli.piped("password,salary,body\nhunter22,100,hello\nhunter22,200,hello\n", "profile");
        assertFalse(more.out().contains("hunter22") || more.out().contains("\"200\"") || more.out().contains("hello"));
        assertTrue(Cli.run("profile", Cli.fixture("customers.csv"), "--show-values").out().contains("Mary"));
    }

    @Test
    void sensitiveContentIsFoundUnderAnOrdinaryName() {
        Cli log = Cli.piped("log,ref\ntoken=abcd1234 accepted,4111111111111111\ntoken=abcd1234 accepted,4012888888881881\nok,4111111111111111\n", "profile");
        assertEquals("secret", log.item("fields", "path", "log").get("sensitivity").asText());
        assertEquals("financial", log.item("fields", "path", "ref").get("sensitivity").asText());
        assertFalse(log.out().contains("abcd1234") || log.out().contains("4111"), log.out());
        assertFalse(Cli.piped("log\nfrom a@example.com\nfrom a@example.com\nok\nok\n", "infer", "--input-format", "csv").out().contains("a@example"));
    }

    @Test
    void patternsShowShapesAndTemplates() {
        assertEquals("AA-9999", Cli.run("patterns", Cli.fixture("transactions.jsonl")).item("patterns", "path", "transactionId").get("pattern").asText());
        Cli text = Cli.run("patterns", Cli.fixture("support.txt"));
        assertEquals("Hi {text}, thanks for writing. Your ticket {business-id} is open.", text.result().at("/patterns/0/pattern").asText());
        assertEquals(1, text.result().get("unmatched").asInt());
    }

    @Test
    void columnsAreCompactAndOrdered() {
        Cli run = Cli.run("columns", Cli.fixture("transactions.jsonl"), "--fields", "path,type");
        assertEquals("[{\"path\":\"transactionId\",\"type\":\"string\"},{\"path\":\"amount\",\"type\":\"decimal\"},{\"path\":\"currency\",\"type\":\"string\"},"
                + "{\"path\":\"createdAt\",\"type\":\"timestamp\"},{\"path\":\"status\",\"type\":\"string\"},{\"path\":\"memo\",\"type\":\"string\"}]",
                run.result().get("columns").toString());
        assertEquals("currency", Cli.run("columns", Cli.fixture("transactions.jsonl")).item("columns", "path", "currency").get("semanticType").asText());
    }

    @Test
    void attributesAndChildrenOfXmlAreFields() {
        Cli run = Cli.run("profile", Cli.fixture("inventory.xml"), "--show-values");
        assertEquals("string", run.item("fields", "path", "sku").get("type").asText());
        assertEquals("quantity", run.item("fields", "path", "weight").get("semanticType").asText());
        assertTrue(run.out().contains("Valve & seal"));
    }
}
