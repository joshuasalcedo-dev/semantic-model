package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Groups of like things: lists at any depth, objects keyed by data, and folders. */
class CollectionTest {

    private static final String WRAPPED = """
            {"meta":{"page":1,"tags":["a","b"]},"data":{"orders":[
              {"id":"A1","lines":[{"sku":"x","qty":1},{"sku":"y","qty":2}]},{"id":"A2","lines":[{"sku":"z","qty":3}]},{"id":"A3","lines":[],"note":"n"}]},
             "refunds":[{"sku":"x","qty":1}]}""";

    @TempDir
    Path folder;

    private static List<String> paths(Cli run) {
        return run.result().get("collections").valueStream().map(c -> c.get("path").asText()).toList();
    }

    @Test
    void everyListIsACollectionAtAnyDepth() {
        Cli run = Cli.piped(WRAPPED, "collections");
        assertEquals(List.of("data.orders", "data.orders.lines", "refunds", "(document)", "meta.tags"), paths(run));
        JsonNode orders = run.item("collections", "path", "data.orders");
        assertEquals("records 3 alike 2", orders.get("of").asText() + " " + orders.get("items").asInt() + " " + orders.get("verdict").asText() + " " + orders.get("shapes").asInt());
        JsonNode lines = run.item("collections", "path", "data.orders.lines");
        assertEquals("3 items in 3 lists, 0 to 2", lines.get("items").asInt() + " items in " + lines.get("lists").asInt() + " lists, " + lines.get("fewest").asInt() + " to " + lines.get("most").asInt());
        assertEquals("data.orders.lines", run.item("collections", "path", "refunds").get("like").asText());
        assertEquals("values", run.item("collections", "path", "meta.tags").get("of").asText());
        assertEquals("(records)", Cli.piped("[{\"a\":1},{\"a\":2}]", "collections").result().at("/collections/0/path").asText());
    }

    @Test
    void aWrapperIsOpenedForProfiling() {
        Cli run = Cli.piped(WRAPPED, "profile");
        assertEquals(3, run.item("fields", "collection", "data.orders").get("observations").asInt());
        assertEquals("id", run.item("fields", "collection", "data.orders").get("path").asText());
        assertTrue(run.result().get("fields").valueStream().anyMatch(f -> f.get("collection").asText().equals("(document)") && f.get("path").asText().equals("meta.page")));
    }

    @Test
    void anyListCanBeTheRecords() {
        for (String path : List.of("data.orders.lines", "data.orders[].lines")) {
            Cli run = Cli.piped(WRAPPED, "columns", "--collection", path);
            assertEquals(0, run.exit(), run.err());
            assertEquals(3, run.item("columns", "path", "qty").get("usable").asInt());
        }
        assertTrue(Cli.piped(WRAPPED, "generate", "sql", "--collection", "data.orders.lines").out().contains("sku TEXT"));
        assertEquals(2, Cli.piped("{\"a\":[{\"x\":1},{\"x\":2}],\"b\":[{\"y\":1}]}", "columns", "--collection", "a").item("columns", "path", "x").get("usable").asInt());
        assertEquals(2, Cli.piped("{\"m\":[\"p\",\"q\"]}\n{\"m\":[]}\n", "columns", "--input-format", "jsonl", "--collection", "m").item("columns", "path", "value").get("usable").asInt());
        Cli none = Cli.piped(WRAPPED, "columns", "--collection", "nope");
        assertEquals(3, none.exit());
        assertTrue(none.err().contains("no-collection"));
    }

    @Test
    void anObjectKeyedByDataIsAList() {
        String users = "{\"total\":3,\"users\":{\"u-1001\":{\"name\":\"Ana\",\"age\":3},\"u-1002\":{\"name\":\"Ben\",\"age\":4},\"u-1003\":{\"name\":\"Cy\",\"age\":5}}}";
        Cli run = Cli.piped(users, "profile");
        assertEquals(3, run.item("fields", "path", "key").get("distinct").asInt());
        assertEquals("integer", run.item("fields", "path", "age").get("type").asText());
        Cli model = Cli.piped(users, "infer");
        assertEquals(List.of("Record", "User"), model.result().get("entities").valueStream().map(e -> e.get("name").asText()).toList());
        assertEquals("many", model.item("relationships", "name", "users").get("cardinality").asText());
        assertTrue(model.diagnosed("keyed-collection"));
        assertEquals(5, Cli.piped("{\"2026-01-01\":1,\"2026-01-02\":2,\"2026-01-03\":3,\"2026-01-04\":4,\"2026-01-05\":5}", "columns").item("columns", "path", "value").get("usable").asInt());
    }

    @Test
    void ordinaryObjectsStayObjects() {
        Cli run = Cli.piped("{\"name\":\"Ana\",\"home\":{\"city\":\"X\"},\"work\":{\"company\":\"Y\"},\"pet\":{\"kind\":\"cat\"},\"a1\":1}", "columns");
        assertTrue(run.out().contains("home.city"), run.out());
        assertFalse(run.diagnosed("keyed-collection"));
        assertFalse(Cli.piped("{\"a\":1,\"b\":2,\"c\":3,\"d\":4,\"e\":5}", "columns").out().contains("\"key\""));
    }

    @Test
    void saysWhenAListIsNotOneKindOfThing() {
        Cli run = Cli.piped("[{\"type\":\"click\",\"x\":1,\"y\":2},{\"type\":\"key\",\"code\":7,\"shift\":true},{\"type\":\"click\",\"x\":3,\"y\":4},{\"type\":\"load\",\"url\":\"u\",\"ms\":5}]", "collections");
        assertEquals("mixed", run.result().at("/collections/0/verdict").asText());
        assertEquals("type", run.result().at("/collections/0/variesBy").asText());
        assertEquals("mixed", Cli.piped("{\"v\":[1,\"a\",{\"b\":1}]}", "collections").item("collections", "path", "v").get("verdict").asText());
    }

    @Test
    void recoversWhatIsCompleteOnlyWhenAsked() {
        String cut = "{\"log\":{\"version\":\"1\",\"entries\":[{\"a\":1,\"b\":{\"c\":[1,2]}},{\"a\":2,\"b\":{\"c\":[3]}},{\"a\":3,\"b\":{\"c\":[4,";
        Cli refused = Cli.piped(cut, "profile");
        assertEquals(3, refused.exit());
        assertTrue(refused.err().contains("--recover"));
        Cli run = Cli.piped(cut, "profile", "--recover");
        assertEquals(0, run.exit(), run.err());
        assertEquals(2, run.item("fields", "path", "a").get("observations").asInt());
        assertTrue(run.diagnosed("recovered"));
        assertTrue(run.result().at("/sampling/population").isNull());
        assertEquals(1, Cli.piped("[{\"a\":1},{\"a\":", "profile", "--recover").item("fields", "path", "a").get("usable").asInt());
    }

    private void write(String name, String text) throws IOException {
        Path file = folder.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    @Test
    void aFolderOfLikeFilesIsOneCollection() throws IOException {
        for (int day = 1; day <= 60; day++) {
            write("daily/2026-%02d-%02d.csv".formatted(1 + day / 31, 1 + day % 28), "day,depot,trains\n" + day + ",North," + day * 2 + "\n" + day + ",South,1\n");
        }
        write("orders-1.json", "[{\"order\":1,\"total\":5}]");
        write("orders-2.json", "[{\"order\":2,\"total\":6}]");
        write("notes.md", "# Notes\n\nHello, there.");
        write("scan.pdf", "%PDF-1.7 \u0000");
        write(".git/config.csv", "a,b\n1,2\n");
        Cli run = Cli.run("discover", folder.toString());
        assertEquals(0, run.exit(), run.err());
        int files = run.json().at("/input/files").asInt();
        assertEquals("folder several", run.json().at("/input/source").asText() + " " + run.json().at("/input/format").asText());
        assertEquals(2 * (files - 2), run.item("collections", "name", "daily").get("records").asInt());
        assertEquals(2, run.item("collections", "name", "orders").get("records").asInt());
        assertEquals(2, run.json().at("/input/skipped").size());
        assertEquals(run.out(), Cli.run("discover", folder.toString()).out());
        Cli model = Cli.run("infer", folder.toString());
        assertEquals(List.of("Daily", "Order"), model.result().get("entities").valueStream().map(e -> e.get("name").asText()).toList());
        assertEquals(0, Cli.run("generate", "sql", folder.toString(), "--accept-suggestions", "low").exit());
        assertEquals(3, Cli.run("columns", folder.resolve("scan.pdf").toString()).exit());
        assertEquals(10, Cli.run("profile", folder.resolve("daily").toString(), "--sample", "10").result().at("/sampling/analyzed").asInt());
    }

    @Test
    void oneBadFileDoesNotSpoilAFolder() throws IOException {
        write("a.json", "[{\"x\":1}]");
        write("b.json", "[{\"x\":");
        Cli run = Cli.run("profile", folder.toString());
        assertEquals(0, run.exit());
        assertTrue(run.err().contains("1 files were not read: malformed"));
    }
}
