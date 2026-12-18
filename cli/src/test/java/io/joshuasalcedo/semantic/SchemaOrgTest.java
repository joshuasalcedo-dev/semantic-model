package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.joshuasalcedo.semantic.vocabulary.Vocabulary;
import org.junit.jupiter.api.Test;

/** Milestone 05: the bundled vocabulary. */
class SchemaOrgTest {

    @Test
    void describesInvoiceAndPaymentDueDateIndependently() {
        Cli type = Cli.run("schemaorg", "describe", "Invoice");
        assertEquals("30.1", type.result().at("/vocabulary/version").asText());
        assertEquals("[\"Invoice\",\"Intangible\",\"Thing\"]", type.result().get("lineage").toString());
        assertTrue(type.result().get("ownProperties").toString().contains("paymentDueDate"));
        Cli property = Cli.run("schemaorg", "property", "paymentDueDate");
        assertEquals("[\"Date\",\"DateTime\"]", property.result().get("expectedTypes").toString());
        assertEquals("[\"Invoice\",\"Order\"]", property.result().get("usedOn").toString());
        assertEquals("paymentDueDate", Cli.run("schemaorg", "property", "paymentDue").result().get("supersededBy").asText());
    }

    @Test
    void inheritsThroughEveryParent() {
        Cli run = Cli.run("schemaorg", "properties", "LocalBusiness", "--limit", "500");
        assertEquals("Organization", run.item("properties", "name", "taxID").get("from").asText());
        assertEquals("Place", run.item("properties", "name", "geo").get("from").asText());
        assertEquals("Thing", run.item("properties", "name", "name").get("from").asText());
        assertTrue(Cli.run("schemaorg", "properties", "LocalBusiness", "--own").result().get("properties").valueStream()
                .allMatch(p -> p.get("from").asText().equals("LocalBusiness")));
        assertTrue(Cli.run("schemaorg", "describe", "ItemAvailability").result().get("members").toString().contains("InStock"));
    }

    @Test
    void selectsProperties() {
        Cli run = Cli.run("schemaorg", "properties", "Person", "--select", "name,birthDate");
        assertEquals(2, run.result().get("properties").size());
        Cli missing = Cli.run("schemaorg", "properties", "Person", "--select", "name,nope");
        assertEquals(1, missing.exit());
        assertTrue(missing.err().contains("nope"));
    }

    @Test
    void unknownNamesAnswerNoAndOfferSimilarOnes() {
        for (String[] args : new String[][]{{"describe", "Invoize"}, {"properties", "Invoize"}, {"property", "paymentDueDat"}}) {
            Cli run = Cli.run("schemaorg", args[0], args[1]);
            assertEquals(1, run.exit());
            assertTrue(run.result().get("similar").toString().contains(args[0].equals("property") ? "paymentDue" : "Invoice"), run.out());
        }
        assertEquals(0, Cli.run("schemaorg", "search", "zzzzqq").result().get("total").asInt());
    }

    @Test
    void searchIsRankedLimitedAndStable() {
        Cli run = Cli.run("schemaorg", "search", "invoice", "--limit", "2");
        assertEquals("Invoice", run.result().at("/matches/0/name").asText());
        assertEquals(2, run.result().get("returned").asInt());
        assertTrue(run.result().get("total").asInt() > 2);
        assertEquals(run.out(), Cli.run("schemaorg", "search", "invoice", "--limit", "2").out());
        assertEquals("paymentDueDate", Cli.run("schemaorg", "search", "payment due date", "--kind", "property").result().at("/matches/0/name").asText());
    }

    @Test
    void matchesAModelWithReasonsAndLeavesItsRulesAlone() {
        String model = "{\"contract\":\"semantic-model/1\",\"entities\":[{\"name\":\"Invoice\",\"properties\":[{\"name\":\"customer\",\"type\":\"string\",\"required\":true},"
                + "{\"name\":\"dueDate\",\"type\":\"date\",\"semanticType\":\"date\"},{\"name\":\"total\",\"type\":\"decimal\"}]}]}";
        Cli match = Cli.piped(model, "schemaorg", "match", "-");
        assertEquals("Invoice", match.result().at("/matches/0/type").asText());
        assertTrue(match.result().at("/matches/0/reasons").toString().contains("3 of 3"));
        Cli suggest = Cli.piped(model, "schemaorg", "suggest", "-", "--top", "1");
        assertEquals("paymentDueDate", suggest.item("suggestions", "property", "dueDate").get("schemaProperty").asText());
        assertTrue(!match.result().has("constraints") && !suggest.result().has("constraints"));
        assertEquals("Person", Cli.run("schemaorg", "match", Cli.fixture("customers.csv")).result().at("/matches/0/type").asText());
    }

    @Test
    void theResourceIsThePinnedRelease() {
        assertEquals("0a4b8c4c910fc831ec8695196510973390906a5ee34dc6b862dfec4d21a12f74", Vocabulary.get().sha256());
    }
}
