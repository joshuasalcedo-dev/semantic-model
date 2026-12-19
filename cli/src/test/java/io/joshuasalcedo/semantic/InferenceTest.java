package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Milestone 04: what is suggested, on what evidence, and what stated rules do to it. */
class InferenceTest {

    @Test
    void numbersThatNeverRepeatAreAKeyWhateverTheyAreCalled() {
        for (int records : new int[]{999, 1_000}) {
            StringBuilder csv = new StringBuilder("fideid,rating\n");
            for (int i = 0; i < records; i++) {
                csv.append(100_013 + i * 7).append(',').append(1400 + i % 900).append('\n');
            }
            Cli run = Cli.piped(csv.toString(), "infer", "--input-format", "csv");
            assertEquals(records < 1_000 ? "unique" : "candidateKey", run.item("inferences", "claim",
                    records < 1_000 ? "unique in this sample" : "could identify a record").get("kind").asText());
        }
    }

    @TempDir
    Path folder;

    private static Optional<JsonNode> inference(Cli run, String kind, String property) {
        return run.result().get("inferences").valueStream().filter(i -> i.get("kind").asText().equals(kind)
                && i.at("/properties/0").asText().equals(property)).findFirst();
    }

    private static JsonNode property(Cli run, String entity, String name) {
        return run.item("entities", "name", entity).get("properties").valueStream().filter(p -> p.get("name").asText().equals(name))
                .findFirst().orElseThrow();
    }

    @Test
    void suggestsWithoutDeclaringForTheCustomerExample() {
        Cli run = Cli.run("infer", Cli.fixture("customers.csv"));
        assertEquals("semantic-model/1", run.result().get("contract").asText());
        assertEquals("Customer", run.result().at("/entities/0/name").asText());
        assertEquals(0, run.result().get("constraints").size());
        assertFalse(property(run, "Customer", "name").has("required"));
        assertEquals("integer", property(run, "Customer", "age").get("type").asText());
        assertEquals("Email", property(run, "Customer", "email").get("valueObject").asText());
        assertTrue(inference(run, "required", "name").isPresent());
        assertTrue(inference(run, "nullable", "email").orElseThrow().get("limitations").toString().contains("NULL"));
        assertEquals("[\"Engineering\",\"Sales\"]", inference(run, "enum", "department").orElseThrow().get("values").toString());
        assertTrue(inference(run, "candidateKey", "name").isEmpty());
        JsonNode unique = inference(run, "unique", "name").orElseThrow();
        assertEquals("low", unique.at("/confidence/level").asText());
        assertTrue(unique.get("limitations").toString().contains("does not make it a business key"));
    }

    @Test
    void csvAndJsonAgree() {
        Cli csv = Cli.run("infer", Cli.fixture("customers.csv"));
        Cli json = Cli.run("infer", Cli.fixture("customers.json"));
        assertEquals(csv.result().get("entities"), json.result().get("entities"));
        assertEquals(kinds(csv), kinds(json));
    }

    private static List<String> kinds(Cli run) {
        return run.result().get("inferences").valueStream().map(i -> i.get("kind").asText() + i.get("properties") + i.at("/confidence/level")).toList();
    }

    @Test
    void modelsAnUnrelatedDomainWithNesting() {
        Cli run = Cli.run("infer", Cli.fixture("maintenance.yaml"));
        assertEquals("[\"Maintenance\",\"Facility\",\"Task\"]", run.result().get("entities").valueStream().map(e -> "\"" + e.get("name").asText() + "\"").toList()
                .toString().replace(", ", ","));
        assertEquals("one", run.item("relationships", "name", "facility").get("cardinality").asText());
        assertEquals("many", run.item("relationships", "name", "tasks").get("cardinality").asText());
        assertEquals("string", property(run, "Maintenance", "workOrder").get("type").asText());
        assertTrue(inference(run, "candidateKey", "workOrder").isPresent());
    }

    @Test
    void findsReferencesByValuesAndNotByNames() {
        Cli run = Cli.run("infer", Cli.fixture("dataset.json"));
        List<JsonNode> references = run.result().get("relationships").valueStream().filter(r -> r.get("kind").asText().equals("reference")).toList();
        assertEquals(1, references.size(), references.toString());
        assertEquals("Order.customerId->Customer.id", references.getFirst().get("from").asText() + "." + references.getFirst().at("/fromProperties/0").asText()
                + "->" + references.getFirst().get("to").asText() + "." + references.getFirst().at("/toProperties/0").asText());
        assertEquals("inferred", references.getFirst().get("basis").asText());
        assertTrue(run.out().contains("Parcel.customerId is named like Customer.id, but only 0 of its 8"));
        assertTrue(inference(run, "enum", "customerId").isEmpty());
    }

    @Test
    void reportsReferencesWithoutATarget() {
        Cli run = Cli.piped("{\"users\":[{\"id\":\"u1\"},{\"id\":\"u2\"},{\"id\":\"u3\"},{\"id\":\"u4\"}],\"posts\":[{\"userId\":\"u1\"},{\"userId\":\"u2\"},"
                + "{\"userId\":\"u3\"},{\"userId\":\"u4\"},{\"userId\":\"u9\"}]}", "infer", "relationships");
        assertTrue(run.result().at("/relationships/0/limitations").toString().contains("1 distinct values have no match"), run.out());
    }

    @Test
    void countersThatOverlapAreNotReferences() {
        Cli run = Cli.piped("{\"a\":[{\"id\":1,\"n\":1},{\"id\":2,\"n\":2},{\"id\":3,\"n\":3}],\"b\":[{\"id\":1,\"n\":3},{\"id\":2,\"n\":2},{\"id\":3,\"n\":1}]}",
                "infer", "relationships");
        assertEquals(0, run.result().get("relationships").size(), run.out());
    }

    @Test
    void confidenceGrowsWithEvidence() {
        String few = "id,kind\n" + "1,a\n2,b\n3,a\n";
        StringBuilder many = new StringBuilder("id,kind\n");
        for (int i = 0; i < 400; i++) {
            many.append(i).append(',').append(i % 2 == 0 ? "a" : "b").append('\n');
        }
        assertEquals("low", inference(Cli.piped(few, "infer"), "required", "id").orElseThrow().at("/confidence/level").asText());
        assertEquals("high", inference(Cli.piped(many.toString(), "infer"), "required", "id").orElseThrow().at("/confidence/level").asText());
    }

    @Test
    void contradictoryValuesMakeAStringAndSaySo() {
        Cli run = Cli.piped("v\n1\n2\nthree\n", "infer", "--input-format", "csv");
        assertEquals("string", property(run, "Record", "v").get("type").asText());
        assertTrue(run.result().at("/observations/Record/0/notes").toString().contains("2 integer"));
        assertEquals("unknown", property(Cli.piped("[{\"v\":null},{\"v\":null}]", "infer"), "Record", "v").get("type").asText());
    }

    @Test
    void statedRulesWinAndSurvive() throws IOException {
        Path rules = folder.resolve("rules.json");
        Files.writeString(rules, """
                {"contract":"semantic-model/1","entities":[{"name":"Customer","properties":[
                  {"name":"email","type":"string","semanticType":"email","required":true},{"name":"age","type":"decimal"}]}],
                 "constraints":[{"kind":"enum","entity":"Customer","properties":["department"],"values":["Engineering","Sales","Legal"]}]}""");
        Cli run = Cli.run("infer", Cli.fixture("customers.csv"), "--rules", rules.toString());
        assertEquals(0, run.exit(), run.err());
        assertTrue(property(run, "Customer", "email").get("required").asBoolean());
        assertEquals("declared", property(run, "Customer", "email").get("basis").asText());
        assertEquals("inferred", property(run, "Customer", "name").get("basis").asText());
        assertEquals("decimal", property(run, "Customer", "age").get("type").asText());
        assertEquals(3, run.item("constraints", "kind", "enum").get("values").size());
        assertTrue(inference(run, "nullable", "email").isEmpty() && inference(run, "enum", "department").isEmpty());
        assertTrue(run.err().contains("declared required, but 1 of 3 records have no value"));
        Path model = folder.resolve("model.json");
        assertEquals(0, Cli.piped(run.out(), "generate", "model", "-", "--output", model.toString()).exit());
        Cli again = Cli.run("infer", model.toString());
        assertEquals(run.result().get("entities"), again.result().get("entities"));
        assertEquals(run.result().get("constraints"), again.result().get("constraints"));
        assertEquals(run.result().get("inferences"), again.result().get("inferences"));
    }

    @Test
    void partsAndProseAreHandled() {
        Cli entity = Cli.run("infer", "entity", Cli.fixture("customers.csv"));
        assertTrue(entity.result().has("entities") && !entity.result().has("inferences") && !entity.result().has("contract"));
        assertTrue(Cli.run("infer", "constraints", Cli.fixture("customers.csv")).result().has("inferences"));
        Cli prose = Cli.piped("Write to jane@example.com about it.\nThanks!", "infer");
        assertEquals(0, prose.result().get("entities").size());
        assertEquals("email", prose.result().at("/values/0/type").asText());
        assertTrue(prose.diagnosed("no-structure"));
    }

    @Test
    void collidingNamesAreNumberedAndReported() {
        Cli run = Cli.piped("First Name,firstName\nAna,Ben\nCy,Di\n", "infer");
        assertEquals("firstName2", property(run, "Record", "firstName2").get("name").asText());
        assertTrue(run.diagnosed("name-collision"));
    }
}
