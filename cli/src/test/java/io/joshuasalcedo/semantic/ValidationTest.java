package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Milestone 06, second half: models, schemas and records against rules. */
class ValidationTest {

    @TempDir
    Path folder;

    private String file(String name, String text) throws IOException {
        return Files.writeString(folder.resolve(name), text).toString();
    }

    private static List<String> codes(Cli run, String list) {
        return run.result().get(list).valueStream().map(p -> p.get("code").asText()).distinct().sorted().toList();
    }

    @Test
    void reportsEveryProblemOfAModelAtOnce() {
        Cli run = Cli.piped("""
                {"contract":"semantic-model/1","entities":[
                  {"name":"A","properties":[{"name":"id","type":"integer"},{"name":"id","type":"integer"},{"name":"userId","type":"string"},
                    {"name":"user_id","type":"string"},{"name":"bad name","type":"text"},{"name":"n","type":"string","length":-1}]},
                  {"name":"B","properties":[{"name":"aId","type":"string"}]},{"name":"B","properties":[]}],
                 "relationships":[{"name":"a","from":"B","fromProperties":["aId"],"to":"A","toProperties":["id"]},
                  {"name":"gone","from":"B","fromProperties":["aId"],"to":"Nowhere"}],
                 "constraints":[{"kind":"enum","entity":"A","properties":["userId"],"values":[]},{"kind":"minimum","entity":"A","properties":["userId"],"values":["1"]},
                  {"kind":"unique","entity":"A","properties":["nope"]},{"kind":"wish","entity":"A","properties":["id"]},
                  {"kind":"minimum","entity":"A","properties":["id"],"values":["9"]},{"kind":"maximum","entity":"A","properties":["id"],"values":["1"]}]}""",
                "validate", "model", "-");
        assertEquals(1, run.exit());
        assertFalse(run.result().get("valid").asBoolean());
        assertEquals(List.of("contradiction", "duplicate-entity", "duplicate-property", "invalid-constraint", "invalid-length", "invalid-name",
                "invalid-type", "missing-target", "name-collision", "reference-not-unique", "reference-type-mismatch", "unknown-property"), codes(run, "problems"));
    }

    @Test
    void acceptsWhatItInfers() {
        for (String fixture : List.of("customers.csv", "dataset.json", "maintenance.yaml", "invoices.csv")) {
            Cli check = Cli.piped(Cli.run("infer", Cli.fixture(fixture)).out(), "validate", "model");
            assertEquals(0, check.exit(), check.out());
        }
    }

    @Test
    void checksSchemas() {
        Cli good = Cli.run("validate", "schema", Cli.fixture("v1.sql"));
        assertEquals(0, good.exit(), good.out());
        assertTrue(good.diagnosed("skipped-statement"));
        Cli bad = Cli.piped("CREATE TABLE a (id INT, ID TEXT, b_id INT REFERENCES b(id));\nCREATE TABLE a (x INT);\nCREATE TABLE c (x INT, FOREIGN KEY (x, y) REFERENCES a(id)",
                "validate", "schema", "-");
        assertEquals(1, bad.exit());
        assertTrue(codes(bad, "problems").containsAll(List.of("duplicate-property", "malformed-sql", "missing-target")), bad.out());
        Cli json = Cli.piped("{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\",\"type\":\"object\",\"required\":[\"gone\"],"
                + "\"properties\":{\"a\":{\"$ref\":\"#/$defs/Nope\"},\"b\":{\"$ref\":\"http://127.0.0.1/x.json\"}}}", "validate", "schema", "-");
        assertEquals(1, json.exit());
        assertEquals(List.of("unknown-property", "unresolved-reference"), codes(json, "problems"));
        assertEquals(3, Cli.piped("a,b\n1,2\n", "validate", "schema", "-").exit());
        assertEquals(3, Cli.piped("{\"contract\":\"semantic-model/9\",\"entities\":[]}", "validate", "model", "-").exit());
    }

    @Test
    void checksRecordsAgainstDeclaredRulesWithoutQuotingThem() throws IOException {
        String sql = file("rules.sql", """
                CREATE TABLE people (id INT PRIMARY KEY, name VARCHAR(5) NOT NULL, tier TEXT CHECK (tier IN ('gold','silver')),
                  age INT CHECK (age >= 18), balance NUMERIC(5,2), born DATE, CHECK (age < 200));""");
        Cli run = Cli.piped("id,name,tier,age,balance,born\n1,Ana,gold,20,1.50,2000-01-01\n1,Benjamin,bronze,17,12345.6,2000-02-31\n,,,x,,\n",
                "validate", "record", "-", "--model", sql);
        assertEquals(1, run.exit());
        assertEquals(3, run.result().get("records").asInt());
        assertEquals(2, run.result().get("invalidRecords").asInt());
        assertEquals("{\"blank\":2,\"duplicate\":1,\"enum\":1,\"length\":1,\"minimum\":1,\"precision\":1,\"type\":2}", run.result().get("counts").toString());
        assertEquals(3, run.item("violations", "code", "length").get("line").asInt());
        assertFalse((run.out() + run.err()).contains("Benjamin") || run.out().contains("bronze"));
        assertTrue(run.diagnosed("rule-not-checked"));
        assertEquals(0, Cli.piped("{\"id\":1,\"name\":\"Ana\"}", "validate", "record", "--model", sql).exit());
        assertEquals(1, Cli.piped("{\"id\":\"1\",\"name\":\"Ana\"}", "validate", "record", "--model", sql).exit());
        assertEquals(1, Cli.piped("{\"id\":1,\"name\":\"Ana\",\"x\":1}", "validate", "record", "--model", sql, "--strict").exit());
    }

    @Test
    void checksNestingAndReferencesInsideOneInput() throws IOException {
        String model = file("m.json", Cli.run("generate", "model", Cli.fixture("dataset.json"), "--accept-suggestions", "low").out());
        Cli good = Cli.run("validate", "record", Cli.fixture("dataset.json"), "--model", model);
        assertEquals(0, good.exit(), good.out());
        Cli orphan = Cli.piped("{\"customers\":[{\"id\":\"C-001\",\"name\":\"N\"}],\"orders\":[{\"orderId\":1,\"customerId\":\"C-001\",\"code\":1},{\"orderId\":2,\"customerId\":\"C-777\",\"code\":2}]}",
                "validate", "record", "--model", model);
        assertEquals(1, orphan.exit());
        assertEquals("{\"unresolved-reference\":1}", orphan.result().get("counts").toString());
        String nested = file("n.json", Cli.run("generate", "json-schema", Cli.fixture("maintenance.yaml"), "--accept-suggestions", "low").out());
        assertEquals(0, Cli.run("validate", "record", Cli.fixture("maintenance.yaml"), "--model", nested).exit());
        Cli wrong = Cli.piped("[{\"workOrder\":\"1\",\"facility\":{\"code\":5},\"opened\":\"2026-01-01\",\"priority\":\"high\",\"tasks\":{}}]", "validate", "record", "--model", nested,
                "--entity", "Maintenance");
        assertTrue(wrong.out().contains("\"path\":\"facility.code\""), wrong.out() + wrong.err());
    }

    @Test
    void refusesUnusableModelsAndAmbiguousEntities() throws IOException {
        String two = file("two.sql", "CREATE TABLE a (id INT); CREATE TABLE b (id INT);");
        assertEquals(3, Cli.piped("{\"id\":1}", "validate", "record", "--model", two).exit());
        assertEquals(0, Cli.piped("{\"id\":1}", "validate", "record", "--model", two, "--entity", "b").exit());
        assertEquals(3, Cli.piped("{\"id\":1}", "validate", "record", "--model", two, "--entity", "z").exit());
        assertEquals(2, Cli.piped("{\"id\":1}", "validate", "record", "--model", "-").exit());
        String bad = file("bad.sql", "CREATE TABLE a (id INT REFERENCES nowhere(id));");
        Cli run = Cli.piped("{\"id\":1}", "validate", "record", "--model", bad);
        assertEquals(3, run.exit());
        assertTrue(run.err().contains("missing-target") && run.err().contains("invalid-model"));
    }

    @Test
    void aPatternThatBacktracksForeverIsStopped() throws IOException {
        String model = file("p.json", "{\"contract\":\"semantic-model/1\",\"entities\":[{\"name\":\"A\",\"properties\":[{\"name\":\"v\",\"type\":\"string\"}]}],"
                + "\"constraints\":[{\"kind\":\"pattern\",\"entity\":\"A\",\"properties\":[\"v\"],\"values\":[\"^(a+)+$\"]}]}");
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            Cli run = Cli.piped("{\"v\":\"" + "a".repeat(60) + "!\"}", "validate", "record", "--model", model);
            assertEquals(1, run.exit());
        });
        assertEquals(0, Cli.piped("{\"v\":\"aaa\"}", "validate", "record", "--model", model).exit());
    }
}
