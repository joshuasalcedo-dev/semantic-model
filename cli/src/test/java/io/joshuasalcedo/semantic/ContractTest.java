package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SpecVersion;
import io.joshuasalcedo.semantic.cli.Io;
import io.joshuasalcedo.semantic.cli.SemanticCli;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import picocli.CommandLine;

/** Milestone 08, the contract half: every command against the published schemas, in every format. */
class ContractTest {

    @TempDir
    Path folder;

    /** At least one working line for every operation; the last ones answer no. */
    private List<String[]> lines() throws IOException {
        String model = folder.resolve("model.json").toString();
        if (Files.notExists(Path.of(model))) {
            Cli.run("generate", "model", Cli.fixture("v1.sql"), "--output", model);
        }
        String csv = Cli.fixture("customers.csv");
        String data = Cli.fixture("dataset.json");
        List<String[]> lines = new ArrayList<>();
        for (String line : List.of("identify|149.99 USD", "identify|jane@example.com", "identify|PH", "detect|jane@example.com INV-12 01/02/2026", "scan|" + Cli.fixture("support.txt"),
                "parse|2.5 kg", "parse|nothing here", "parse|01/02/2026", "collections|" + data, "collections|examples", "discover|" + data, "discover|" + csv, "profile|" + data, "profile|" + Cli.fixture("maintenance.yaml") + "|--sample|1", "columns|" + csv, "check|" + csv, "check|examples", "check|" + data + "|--fail-on|warning",
                "patterns|" + csv, "patterns|" + Cli.fixture("support.txt"), "variables|" + Cli.fixture("replies.txt") + "|--show-values", "infer|" + csv, "infer|" + data, "infer|some free text",
                "infer|" + Cli.fixture("v1.sql"), "infer|entity|" + csv, "infer|relationships|" + data, "infer|constraints|" + csv, "schemaorg|search|invoice", "schemaorg|describe|Invoice",
                "schemaorg|describe|Nope", "schemaorg|property|paymentDueDate", "schemaorg|property|nope", "schemaorg|properties|Person", "schemaorg|properties|Nope", "schemaorg|suggest|" + csv,
                "schemaorg|match|" + csv, "generate|sql|" + csv + "|--envelope", "generate|java|" + csv + "|--envelope", "generate|json-schema|" + csv + "|--envelope",
                "generate|openapi|" + csv + "|--envelope", "generate|mermaid|" + csv + "|--envelope", "generate|model|" + csv + "|--envelope", "validate|value|x|--type|email",
                "validate|value|jane@example.com|--type|email", "validate|model|" + model, "validate|schema|" + Cli.fixture("v1.sql"), "validate|record|" + csv + "|--model|" + model + "|--entity|Customer",
                "compare|" + Cli.fixture("v1.sql") + "|" + Cli.fixture("v2.sql"), "compare|{\"a\":1}|{\"a\":2}")) {
            lines.add(line.split("\\|"));
        }
        return lines;
    }

    private static JsonSchema schema(String name) {
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(SchemaLocation.of(Path.of("schemas", name).toUri().toString()));
    }

    @Test
    void everyResultMatchesThePublishedSchema() throws IOException {
        JsonSchema schema = schema("semantic-result-1.schema.json");
        TreeSet<String> covered = new TreeSet<>();
        for (String[] line : lines()) {
            Cli run = Cli.run(line);
            assertTrue(run.exit() <= 1, String.join(" ", line) + run.err());
            assertEquals(List.of(), List.copyOf(schema.validate(run.json())), String.join(" ", line));
            covered.add(run.json().get("operation").asText());
        }
        CommandLine root = SemanticCli.commandLine(new Io(null, System.out, System.err, false, false));
        TreeSet<String> all = new TreeSet<>();
        collect(root, "", all);
        all.removeAll(List.of("shell", "schemaorg", "generate", "validate"));
        assertEquals(all, covered);
    }

    private static void collect(CommandLine command, String path, TreeSet<String> out) {
        command.getSubcommands().values().stream().distinct().forEach(c -> {
            String name = (path + " " + c.getCommandName()).strip();
            out.add(name);
            collect(c, name, out);
        });
    }

    @Test
    void modelsMatchTheirSchema() {
        JsonSchema schema = schema("semantic-model-1.schema.json");
        for (String file : List.of("customers.csv", "dataset.json", "maintenance.yaml", "v1.sql", "v2.sql")) {
            assertEquals(List.of(), List.copyOf(schema.validate(Cli.run("generate", "model", Cli.fixture(file)).json())), file);
        }
    }

    @Test
    void yamlSaysWhatJsonSays() throws IOException {
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        for (String[] line : lines()) {
            Cli yaml = Cli.run(with(line, "--format", "yaml"));
            Object read = new Load(LoadSettings.builder().build()).loadFromString(yaml.out());
            assertEquals(json.readTree(Cli.run(line).out()).toString(), json.readTree(json.writeValueAsString(read)).toString(), String.join(" ", line));
        }
    }

    private static String[] with(String[] line, String... more) {
        List<String> out = new ArrayList<>(List.of(line));
        out.addAll(List.of(more));
        return out.toArray(String[]::new);
    }

    @Test
    void textAndTablesHaveNoControlCharacters() throws IOException {
        for (String[] line : lines()) {
            for (String format : List.of("text", "table")) {
                Cli run = Cli.run(with(line, "--format", format));
                assertFalse(run.out().isBlank());
                assertFalse(run.out().contains("\u001b"));
            }
        }
        Cli hostile = Cli.piped("[{\"a\":\"\\u001b]0;x\\u0007\"},{\"a\":\"\\u001b]0;x\\u0007\"}]", "infer", "constraints", "--format", "table");
        assertFalse(hostile.out().contains("\u001b"));
    }

    @Test
    void everyCommandIsDeterministic() throws IOException {
        for (String[] line : lines()) {
            assertEquals(Cli.run(line).out(), Cli.run(line).out());
        }
    }

    @Test
    void everyCommandHasHelpWithExamples() throws IOException {
        TreeSet<String> all = new TreeSet<>();
        collect(SemanticCli.commandLine(new Io(null, System.out, System.err, false, false)), "", all);
        for (String command : all) {
            Cli run = Cli.run(with(command.split(" "), "--help"));
            assertEquals(0, run.exit());
            assertTrue(List.of("shell", "schemaorg", "generate", "validate").contains(command) || run.out().contains("Example"), command);
            assertTrue(run.out().lines().allMatch(l -> l.length() <= 110 || l.startsWith("  semantic")), command);
        }
    }

    @Test
    void listsAreLimitedAndProjected() {
        Cli run = Cli.run("columns", Cli.fixture("customers.csv"), "--limit", "2", "--fields", "path,nope");
        assertEquals("[{\"path\":\"name\"},{\"path\":\"email\"}]", run.result().get("columns").toString());
        assertEquals(4, run.result().get("total").asInt());
        assertTrue(run.diagnosed("unknown-field"));
        assertEquals(2, Cli.run("columns", Cli.fixture("customers.csv"), "--limit", "-1").exit());
        assertTrue(Cli.run("columns", Cli.fixture("customers.csv"), "--limit", "1", "--format", "table").out().contains("(1 of 4)"));
    }

    @Test
    void prettyIsTheSameJson() {
        Cli pretty = Cli.run("infer", Cli.fixture("customers.csv"), "--pretty");
        assertTrue(pretty.out().lines().count() > 20);
        assertEquals(Cli.run("infer", Cli.fixture("customers.csv")).json(), pretty.json());
        assertFalse(pretty.out().contains("\r"));
    }

    @Test
    void writesFilesWholeAndNeverOverWithoutForce() throws IOException {
        Path file = folder.resolve("out.json");
        Cli run = Cli.run("columns", Cli.fixture("customers.csv"), "-o", file.toString());
        assertEquals("", run.out());
        JsonNode first = new Cli(0, Files.readString(file), "").json();
        assertEquals("columns", first.get("operation").asText());
        assertEquals(4, Cli.run("identify", "x", "-o", file.toString()).exit());
        assertEquals(first, new Cli(0, Files.readString(file), "").json());
        assertEquals(0, Cli.run("identify", "x", "-o", file.toString(), "--force").exit());
        assertEquals(4, Cli.run("identify", "x", "-o", folder.resolve("no/such/dir.json").toString()).exit());
        try (var left = Files.list(folder)) {
            assertTrue(left.noneMatch(p -> p.toString().endsWith(".part")));
        }
    }
}
