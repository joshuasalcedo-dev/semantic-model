package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Milestone 01: where input comes from, what it is read as, and what happens when it is bad. */
class InputTest {

    @Test
    void oneCommandWorksOnTextAPathAndStdin() {
        String csv = "a,b\n1,x\n2,y\n";
        for (Cli run : List.of(Cli.run("columns", csv), Cli.piped(csv, "columns"), Cli.piped(csv, "columns", "-"),
                Cli.piped(csv, "columns", "--source", "stdin"))) {
            assertEquals(0, run.exit(), run.err());
            assertEquals("integer", run.item("columns", "path", "a").get("type").asText());
        }
        assertEquals("file", Cli.run("columns", Cli.fixture("customers.csv")).json().at("/input/source").asText());
        assertEquals("inline", Cli.run("columns", csv).json().at("/input/source").asText());
    }

    @ParameterizedTest
    @CsvSource({"customers.csv,csv", "customers.json,json", "transactions.jsonl,jsonl", "maintenance.yaml,yaml", "inventory.xml,xml",
            "support.txt,text", "application.properties,key-value", "invoices.csv,csv"})
    void readsEveryFixture(String file, String format) {
        Cli run = Cli.run("columns", Cli.fixture(file));
        assertEquals(0, run.exit(), run.err());
        assertEquals(format, run.json().at("/input/format").asText());
        assertFalse(run.result().get("columns").isEmpty());
    }

    @Test
    void detectsFormatsFromContentAlone() {
        assertEquals("csv", format("a,b\n1,2\n3,4"));
        assertEquals("tsv", format("a\tb\n1\t2"));
        assertEquals("delimited", format("a;b\n1;2"));
        assertEquals("json", format("{\"a\": 1}"));
        assertEquals("json", format("[1, 2]"));
        assertEquals("jsonl", format("{\"a\": 1}\n{\"a\": 2}"));
        assertEquals("yaml", format("- a: 1\n- a: 2"));
        assertEquals("xml", format("<a><b>1</b></a>"));
        assertEquals("key-value", format("Name: Ana\nPlan: gold"));
        assertEquals("text", format("Hello Joshua, how are you?\nFine, thanks."));
    }

    private static String format(String text) {
        Cli run = Cli.piped(text, "columns");
        assertEquals(0, run.exit(), run.err());
        return run.json().at("/input/format").asText();
    }

    @Test
    void readsStructureFormatsAsModels() {
        for (String text : List.of("CREATE TABLE t (id INT PRIMARY KEY);",
                "{\"$schema\":\"https://json-schema.org/draft/2020-12/schema\",\"type\":\"object\",\"properties\":{\"a\":{\"type\":\"string\"}}}",
                "openapi: 3.1.0\ncomponents:\n  schemas:\n    Pet:\n      type: object\n      properties:\n        name: {type: string}\n",
                "{\"contract\":\"semantic-model/1\",\"entities\":[{\"name\":\"Pet\",\"properties\":[{\"name\":\"a\",\"type\":\"string\"}]}]}")) {
            Cli run = Cli.piped(text, "infer");
            assertEquals(0, run.exit(), run.err());
            assertEquals("declared", run.result().at("/entities/0/basis").asText());
        }
    }

    @Test
    void reportsAmbiguityAndObeysOverrides() {
        String pairs = "Name: Ana\nPlan: gold";
        Cli guessed = Cli.piped(pairs, "columns");
        assertTrue(guessed.diagnosed("format-guess"));
        assertTrue(guessed.json().at("/input/alternatives").toString().contains("yaml"));
        assertEquals("option", Cli.piped(pairs, "columns", "--input-format", "yaml").json().at("/input/formatBasis").asText());
        assertEquals("text", Cli.piped(pairs, "columns", "--input-format", "text").result().at("/columns/0/path").asText());
        assertEquals(2, Cli.piped("a~b\n1~2", "columns", "--delimiter", "~").result().get("columns").size());
        assertEquals(2, Cli.run("columns", "--input-format", "nope", "x").exit());
    }

    @Test
    void textCommandsTakeAFileNameAsText() {
        Cli run = Cli.run("identify", "pom.xml");
        assertEquals("inline", run.json().at("/input/source").asText());
        assertTrue(run.diagnosed("text-not-file"));
        assertEquals("file", Cli.run("identify", "pom.xml", "--source", "file", "--max-bytes", "99999").json().at("/input/source").asText());
    }

    @Test
    void aMistypedFileFailsInsteadOfBeingAnalysed() {
        Cli run = Cli.run("profile", "missing.csv");
        assertEquals(3, run.exit());
        assertEquals("", run.out());
        assertTrue(run.err().contains("not-found"));
    }

    @Test
    void aValueThatIsASubcommandCanBeData() {
        assertEquals("infer", Cli.run("infer", "--input", "entity").json().get("operation").asText());
        assertEquals("inline", Cli.run("infer", "--", "entity").json().at("/input/source").asText());
        assertEquals("infer", Cli.run("infer", "--", "entity").json().get("operation").asText());
        assertEquals(2, Cli.run("columns", "x", "--input", "y").exit());
    }

    @Test
    void readsQuotedCells() {
        Cli run = Cli.run("profile", Cli.fixture("invoices.csv"), "--show-values");
        assertEquals(3, run.item("fields", "path", "customer").get("usable").asInt());
        String all = run.out();
        assertTrue(all.contains("Reyes, Ana") && all.contains("said \\\"ok\\\"") && all.contains("two\\nlines") && all.contains("Zoë 日本"));
        assertEquals(1, run.item("fields", "path", "notes").get("blank").asInt());
    }

    @Test
    void keepsUnicodeAndByteOrderMarks() {
        byte[] utf16 = "﻿nom,ville\nZoé,Łódź\n".getBytes(StandardCharsets.UTF_16LE);
        Cli run = Cli.piped(utf16, "profile", "--show-values");
        assertEquals(0, run.exit(), run.err());
        assertTrue(run.out().contains("Łódź"));
        assertEquals("nom", Cli.piped("﻿nom,ville\nZoé,Łódź\n", "columns").result().at("/columns/0/path").asText());
    }

    @Test
    void refusesBytesThatAreNotTheEncoding() {
        byte[] latin = "a,b\né,1\n".getBytes(StandardCharsets.ISO_8859_1);
        Cli run = Cli.piped(latin, "columns");
        assertEquals(3, run.exit());
        assertTrue(run.err().contains("--encoding"));
        assertTrue(Cli.piped(latin, "profile", "--encoding", "ISO-8859-1", "--show-values").out().contains("é"));
        assertEquals(2, Cli.piped(latin, "columns", "--encoding", "nope").exit());
    }

    @Test
    void keepsTheSpellingOfIdentifiersAndNumbers() {
        Cli yaml = Cli.piped("- code: 000123\n  price: 1.50\n", "profile", "--show-values");
        assertEquals("string", yaml.item("fields", "path", "code").get("type").asText());
        assertEquals("000123", yaml.item("fields", "path", "code").at("/frequent/0/value").asText());
        assertEquals("1.50", yaml.item("fields", "path", "price").get("minimum").asText());
        assertEquals("1.50", Cli.piped("[{\"p\":1.50}]", "profile").item("fields", "path", "p").get("minimum").asText());
    }

    @Test
    void leavesMalformedRecordsOutAndSaysWhere() {
        Cli csv = Cli.piped("a,b\n1,2\n3,4,5\n6\n\"x\"y,7\n", "profile");
        assertEquals(0, csv.exit());
        assertEquals(2, csv.result().get("rejected").asInt());
        assertEquals(2, csv.item("fields", "path", "a").get("observations").asInt());
        assertEquals(1, csv.item("fields", "path", "b").get("missing").asInt());
        assertTrue(csv.err().contains("line 3") && csv.err().contains("line 5"));
        Cli lines = Cli.piped("{\"a\":1}\n{bad}\n{\"a\":2}\n", "profile", "--input-format", "jsonl");
        assertEquals(1, lines.result().get("rejected").asInt());
        assertEquals(3, Cli.piped("{bad}\n{worse}\n", "profile", "--input-format", "jsonl").exit());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"secret\": hunter2", "{\"a\":1} trailing", "<a><b></a>", "- a: [1, 2\n- b", "[1,"})
    void malformedDocumentsFailWithoutQuotingTheInput(String text) {
        Cli run = Cli.piped(text, "columns", "--input-format", text.startsWith("<") ? "xml" : text.startsWith("-") ? "yaml" : "json");
        assertEquals(3, run.exit());
        assertEquals("", run.out());
        assertTrue(run.err().startsWith("error [malformed]"), run.err());
        assertFalse(run.err().contains("hunter2"));
    }

    @Test
    void boundsWhatItReads() {
        StringBuilder csv = new StringBuilder("id,v\n");
        for (int i = 0; i < 5000; i++) {
            csv.append(i).append(",x\n");
        }
        Cli bytes = Cli.piped(csv.toString(), "profile", "--max-bytes", "1000");
        assertTrue(bytes.json().at("/input/truncated").asBoolean());
        assertEquals("truncated", bytes.result().at("/sampling/method").asText());
        assertTrue(bytes.result().at("/sampling/population").isNull());
        Cli records = Cli.piped(csv.toString(), "profile", "--max-records", "10");
        assertEquals(10, records.result().at("/sampling/analyzed").asInt());
        assertTrue(records.diagnosed("truncated"));
        String deep = "[".repeat(80) + "]".repeat(80);
        assertTrue(Cli.piped(deep, "columns").err().contains("over-limit"));
        assertTrue(Cli.piped("- ".repeat(80) + "x", "columns", "--input-format", "yaml").err().contains("over-limit"));
        assertTrue(Cli.piped("<a>".repeat(80) + "</a>".repeat(80), "columns").err().contains("over-limit"));
        assertEquals(3, Cli.piped("{\"a\":1,\"b\":2,\"c\":3}", "columns", "--max-fields", "2").exit());
    }

    @Test
    void neverExpandsOrResolvesAnything() {
        Cli entity = Cli.piped("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><a>&x;</a>", "columns");
        assertEquals(3, entity.exit());
        assertTrue(entity.err().contains("unsafe"));
        String bomb = "a: &a [x,x,x,x,x,x,x,x,x]\n" + "bcdefghi".chars().mapToObj(c -> {
            String before = "*" + (char) (c - 1);
            return (char) c + ": &" + (char) c + " [" + String.join(",", java.util.Collections.nCopies(9, before)) + "]\n";
        }).reduce("", String::concat);
        assertEquals(3, Cli.piped(bomb, "columns", "--input-format", "yaml").exit());
        Cli tag = Cli.piped("- a: !!javax.script.ScriptEngineManager [x]\n  b: !!java.net.URL 'http://127.0.0.1'\n", "columns", "--input-format", "yaml");
        assertEquals(0, tag.exit(), tag.err());
        assertTrue(tag.diagnosed("ignored-tag"));
    }

    @Test
    void stdoutHoldsOnlyTheResult() {
        Cli run = Cli.piped("a,b\n1,2\n3\n", "columns");
        run.json();
        assertFalse(run.out().contains("\u001b") || run.out().contains("warning ["));
        assertTrue(run.err().contains("short-record"));
        assertEquals("", Cli.piped("a,b\n1,2\n3\n", "columns", "--quiet").err());
        assertEquals(2, Cli.run().exit());
        assertEquals(2, Cli.run("nonsense").exit());
        assertEquals("", Cli.run("nonsense").out());
        assertEquals(0, Cli.run("--version").exit());
    }

    @Test
    void emptyInputIsNotACrash() {
        for (String command : List.of("identify", "detect", "scan", "discover", "profile", "columns")) {
            assertEquals(0, Cli.piped("", command).exit(), command);
        }
        assertEquals(1, Cli.piped("", "parse").exit());
        assertEquals(3, Cli.piped("", "infer", "--input-format", "csv").exit());
        assertEquals(3, Cli.piped("", "variables").exit());
        assertEquals(3, Cli.piped("", "generate", "sql").exit());
    }
}
