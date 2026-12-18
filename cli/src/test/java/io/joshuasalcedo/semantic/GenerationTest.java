package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.swagger.v3.parser.OpenAPIV3Parser;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import javax.tools.ToolProvider;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.alter.Alter;
import net.sf.jsqlparser.statement.create.table.CreateTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Milestone 06, first half: generated source is read back by parsers and compilers this tool does not use. */
class GenerationTest {

    private static final String[] DATA = {"customers.csv", "transactions.jsonl", "maintenance.yaml", "inventory.xml", "dataset.json", "v1.sql", "invoices.csv"};

    @TempDir
    Path folder;

    private static List<Statement> sql(String text) throws Exception {
        return CCJSqlParserUtil.parseStatements(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"customers.csv", "transactions.jsonl", "maintenance.yaml", "inventory.xml", "dataset.json", "v1.sql", "invoices.csv"})
    void sqlParsesAndReadsBackAsTheSameModel(String file) throws Exception {
        Cli run = Cli.run("generate", "sql", Cli.fixture(file), "--surrogate-keys", "--accept-suggestions", "low", "--name", "thing");
        assertEquals(0, run.exit(), run.err());
        assertTrue(sql(run.out()).stream().allMatch(s -> s instanceof CreateTable || s instanceof Alter));
        Cli check = Cli.piped(run.out(), "validate", "schema", "-", "--input-format", "sql");
        assertEquals(0, check.exit(), check.out() + run.out());
        Cli again = Cli.piped(run.out(), "generate", "sql", "-", "--input-format", "sql");
        assertEquals(strip(run.out()), strip(again.out()));
    }

    private static String strip(String sql) {
        return sql.lines().map(l -> l.replaceAll("\\s*-- .*", "").stripTrailing().replaceAll(",$", "").strip()).filter(l -> !l.isEmpty()
                && !l.startsWith("id BIGINT") && !l.equals("PRIMARY KEY (id)")).sorted().toList().toString();
    }

    @Test
    void sqlKeepsKeysNullabilityAndReferences() throws Exception {
        String text = Cli.run("generate", "sql", Cli.fixture("v1.sql")).out();
        CreateTable customers = (CreateTable) sql(text).getFirst();
        assertEquals("customers", customers.getTable().getName());
        String columns = customers.getColumnDefinitions().toString();
        assertTrue(columns.contains("id BIGINT NOT NULL") && columns.contains("full_name VARCHAR (50) NOT NULL"), columns);
        assertTrue(text.contains("PRIMARY KEY (id)") && text.contains("UNIQUE (email)") && text.contains("CHECK (level IN ('gold', 'silver'))"));
        assertTrue(text.contains("ADD FOREIGN KEY (customer_id) REFERENCES customers (id)"));
        assertTrue(text.contains("DEFAULT 'a; b'") && text.contains("DEFAULT gen_random_uuid()"));
        assertFalse(text.contains("email TEXT NOT NULL"));
    }

    @Test
    void suggestionsStayCommentsUntilAccepted() {
        Cli plain = Cli.run("generate", "sql", Cli.fixture("customers.csv"));
        assertTrue(plain.out().lines().map(l -> l.replaceAll("--.*", "")).noneMatch(l -> l.contains("NOT NULL") || l.contains("CHECK")));
        assertTrue(plain.out().contains("-- may be NOT NULL (low)"));
        assertTrue(plain.err().contains("assumption: entities and types were inferred from 3 records"));
        Cli medium = Cli.run("generate", "sql", Cli.fixture("customers.csv"), "--accept-suggestions", "medium");
        assertFalse(medium.out().replaceAll("--.*", "").contains("NOT NULL"));
        Cli low = Cli.run("generate", "sql", Cli.fixture("customers.csv"), "--accept-suggestions", "low");
        assertTrue(low.out().contains("name TEXT NOT NULL") && low.out().contains("CHECK (department IN"));
        assertFalse(low.out().contains("email TEXT NOT NULL") || low.out().contains("UNIQUE"));
        assertTrue(low.err().contains("accepted as a rule: Customer.department"));
    }

    private Class<?> compile(String source, String name) throws IOException, ClassNotFoundException {
        Path file = folder.resolve(name.substring(name.lastIndexOf('.') + 1) + ".java");
        Files.writeString(file, source);
        var err = new java.io.ByteArrayOutputStream();
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, err, "-d", folder.toString(), "-Xlint:all", file.toString()), err + source);
        return new URLClassLoader(new URL[]{folder.toUri().toURL()}, null).loadClass(name);
    }

    @Test
    void javaCompilesForEveryFixture() throws Exception {
        for (String file : DATA) {
            Cli run = Cli.run("generate", "java", Cli.fixture(file), "--package", "com.example.m" + file.length(), "--accept-suggestions", "low", "--name", "thing");
            assertEquals(0, run.exit(), run.err());
            String outer = run.out().replaceAll("(?s).*public final class (\\w+) .*", "$1");
            assertTrue(compile(run.out(), "com.example.m" + file.length() + "." + outer).getDeclaredClasses().length > 0);
        }
    }

    @Test
    void javaFieldsHaveTheRightTypes() throws Exception {
        Class<?> types = compile(Cli.run("generate", "java", Cli.fixture("v1.sql")).out(), "V1Types");
        Class<?> order = Arrays.stream(types.getDeclaredClasses()).filter(c -> c.getSimpleName().equals("Order")).findFirst().orElseThrow();
        assertEquals("[java.util.UUID id, java.lang.Long customerId, java.math.BigDecimal total, java.lang.String phoneNumber, java.lang.String note]",
                Arrays.toString(order.getRecordComponents()));
        String nested = Cli.run("generate", "java", Cli.fixture("maintenance.yaml")).out();
        assertTrue(nested.contains("Facility facility") && nested.contains("List<Task> tasks") && nested.contains("LocalDate opened"));
    }

    private static JsonSchema schema(String text) throws IOException {
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(new ObjectMapper().readTree(text));
    }

    @Test
    void jsonSchemaIsValidAndAcceptsItsOwnData() throws Exception {
        JsonSchema meta = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(URI.create("https://json-schema.org/draft/2020-12/schema"));
        ObjectMapper json = new ObjectMapper();
        for (String file : DATA) {
            Cli run = Cli.run("generate", "json-schema", Cli.fixture(file));
            assertEquals(0, run.exit(), run.err());
            assertEquals(List.of(), List.copyOf(meta.validate(run.json())), file);
        }
        JsonSchema customer = schema(Cli.run("generate", "json-schema", Cli.fixture("customers.json"), "--accept-suggestions", "low").out());
        for (JsonNode record : json.readTree(Path.of(Cli.fixture("customers.json")).toFile())) {
            assertEquals(List.of(), List.copyOf(customer.validate(record)));
        }
        assertFalse(customer.validate(json.readTree("{\"name\":\"x\",\"age\":\"thirty\",\"department\":\"Sales\"}")).isEmpty());
        assertFalse(customer.validate(json.readTree("{\"name\":\"x\",\"age\":3,\"department\":\"Legal\"}")).isEmpty());
        assertFalse(customer.validate(json.readTree("{\"age\":3,\"department\":\"Sales\"}")).isEmpty());
    }

    @Test
    void openApiParsesWithoutMessages() {
        for (String file : DATA) {
            for (String format : List.of("json", "yaml")) {
                Cli run = Cli.run("generate", "openapi", Cli.fixture(file), "--format", format);
                assertEquals(0, run.exit(), run.err());
                var parsed = new OpenAPIV3Parser().readContents(run.out());
                assertEquals(List.of(), parsed.getMessages(), file);
                assertFalse(parsed.getOpenAPI().getComponents().getSchemas().isEmpty());
            }
        }
    }

    @Test
    void schemasRoundTripThroughTheModel() {
        for (String kind : List.of("json-schema", "openapi")) {
            String first = Cli.run("generate", kind, Cli.fixture("v2.sql")).out();
            Cli second = Cli.piped(first, "generate", kind, "-", "--name", "v2");
            assertEquals(0, second.exit(), second.err());
            assertEquals(new Cli(0, first, "").json().findValue("properties"), second.json().findValue("properties"));
            assertEquals(new Cli(0, first, "").json().findValues("required"), second.json().findValues("required"));
        }
    }

    @Test
    void mermaidDrawsKeysAndRelationships() {
        String declared = Cli.run("generate", "mermaid", Cli.fixture("v1.sql")).out();
        assertTrue(declared.startsWith("erDiagram\n"));
        assertTrue(declared.contains("integer id PK") && declared.contains("integer customer_id FK") && declared.contains("Customer ||--o{ Order : \"customer\""));
        assertTrue(Cli.run("generate", "mermaid", Cli.fixture("dataset.json")).out().contains("Customer ||..o{ Order"));
        Pattern line = Pattern.compile("erDiagram|    \\w+ \\{|        [a-z]+(\\[])? \\w+( (PK|FK|UK)(, (PK|FK|UK))*)?( \"[^\"]*\")?|    }|    \\w+ [|o}]{2}(--|\\.\\.)[|o{]{2} \\w+ : \"[^\"]*\"");
        for (String file : DATA) {
            Cli.run("generate", "mermaid", Cli.fixture(file)).out().lines().forEach(l -> assertTrue(line.matcher(l).matches(), l));
        }
    }

    @Test
    void hostileNamesAndTextCannotEscape() throws Exception {
        String model = """
                {"contract":"semantic-model/1","entities":[{"name":"Robert","description":"*/ class Evil {} /* \\u002a/","properties":[
                  {"name":"select","type":"string","semanticType":"email","default":"0); DROP TABLE x; --"},
                  {"name":"class","type":"string"},{"name":"note","type":"string","default":"'it''s'"}]}],
                 "constraints":[{"kind":"enum","entity":"Robert","properties":["note"],"values":["a'); DROP TABLE y; --","b\\"\\n"]},
                  {"kind":"check","entity":"Robert","properties":[],"expression":"1=1); DROP TABLE z; --"},
                  {"kind":"check","entity":"Robert","properties":[],"expression":"note <> ';'"}]}""";
        Cli sql = Cli.piped(model, "generate", "sql", "-");
        assertEquals(0, sql.exit(), sql.err());
        List<Statement> statements = sql(sql.out());
        assertEquals(1, statements.size(), sql.out());
        assertTrue(sql.out().contains("\"select\" TEXT") && sql.out().contains("DEFAULT 'it''s'") && sql.out().contains("CHECK (note <> ';')"));
        assertTrue(sql.err().contains("default-left-out") && sql.err().contains("check-left-out"));
        Cli java = Cli.piped(model, "generate", "java", "-", "--name", "x");
        assertEquals(0, java.exit(), java.err());
        Class<?> outer = compile(java.out(), java.out().replaceAll("(?s).*public final class (\\w+) .*", "$1"));
        assertEquals(1, outer.getDeclaredClasses().length);
        assertEquals(2, Cli.piped(model, "generate", "java", "-", "--package", "a;b").exit());
    }

    @Test
    void collisionsAndMissingTargetsFailWithoutSource() {
        String model = "{\"contract\":\"semantic-model/1\",\"entities\":[{\"name\":\"A\",\"properties\":[{\"name\":\"userId\",\"type\":\"string\"},{\"name\":\"user_id\",\"type\":\"string\"}]}],"
                + "\"relationships\":[{\"name\":\"gone\",\"from\":\"A\",\"fromProperties\":[\"userId\"],\"to\":\"Nowhere\"}]}";
        for (String kind : List.of("sql", "java", "json-schema", "mermaid")) {
            Cli run = Cli.piped(model, "generate", kind, "-");
            boolean refuses = !List.of("java", "json-schema").contains(kind);
            if (kind.equals("java") || refuses) {
                assertEquals(1, run.exit(), kind + run.out());
                assertEquals("", run.out());
            }
        }
        JsonNode envelope = Cli.piped(model, "generate", "sql", "-", "--envelope").json();
        assertFalse(envelope.at("/result/generated").asBoolean());
        assertTrue(envelope.get("diagnostics").toString().contains("missing-target"));
    }

    @Test
    void pipesFromInferenceAndIsDeterministic() {
        String model = Cli.run("infer", Cli.fixture("dataset.json"), "--quiet").out();
        for (String kind : List.of("sql", "java", "json-schema", "openapi", "mermaid", "model")) {
            Cli piped = Cli.piped(model, "generate", kind, "-");
            assertEquals(0, piped.exit(), piped.err());
            Cli direct = Cli.run("generate", kind, Cli.fixture("dataset.json"));
            if (kind.equals("model")) { // counts belong to the run that made them and are not carried over
                assertEquals(direct.json().get("entities"), piped.json().get("entities"));
                assertEquals(direct.json().get("inferences"), piped.json().get("inferences"));
            } else {
                assertEquals(direct.out(), piped.out());
            }
            assertEquals(piped.out(), Cli.piped(model, "generate", kind, "-").out());
        }
        Cli envelope = Cli.run("generate", "sql", Cli.fixture("customers.csv"), "--envelope");
        assertTrue(envelope.result().get("source").asText().contains("CREATE TABLE"));
        assertFalse(envelope.result().get("assumptions").isEmpty());
    }
}
