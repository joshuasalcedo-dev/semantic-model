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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Fixed-width text, large documents, and saying so when something was not read. */
class ReadingTest {

    private static final String PLAYERS = """
            ID Number      Name                 Fed Tit  WTit Rtng Flag
            21306982       'Musi, Molato        LES           0        \s
            1074563        't Hart, Johan       NED FM        1829 i   \s
            1026321        Abad, Maria Luisa    ESP           950      \s
            40101800       Li, Wei              CHN GM        2510     \s
            """;

    private static List<String> paths(Cli run) {
        assertEquals(0, run.exit(), run.err());
        return run.result().get("columns").valueStream().map(c -> c.get("path").asText()).toList();
    }

    private static List<JsonNode> findings(Cli run, String code) {
        return run.result().get("findings").valueStream().filter(f -> f.get("code").asText().equals(code)).toList();
    }

    @Test
    void findsTheColumnsOfFixedWidthText() {
        Cli run = Cli.piped(PLAYERS, "columns");
        assertEquals(List.of("ID Number", "Name", "Fed", "Tit", "WTit", "Rtng", "Flag"), paths(run));
        assertEquals("fixed-width", run.json().at("/input/format").asText());
        assertTrue(run.diagnosed("columns-found"));
        assertEquals("integer", run.item("columns", "path", "Rtng").get("type").asText());
        assertEquals(4, run.item("columns", "path", "Name").get("usable").asInt());
        assertEquals(0, run.item("columns", "path", "WTit").get("usable").asInt());
    }

    @Test
    void numbersSetToTheRightKeepTheirFirstDigits() {
        StringBuilder text = new StringBuilder("item          price  stock\n");
        for (int i = 1; i <= 12; i++) {
            text.append("%-10s %8d %6d%n".formatted("part" + i, i * 7, i * 90));
        }
        text.append("%-10s %8d %6d%n".formatted("last", 12345678, 654321));
        Cli run = Cli.piped(text.toString(), "profile");
        assertEquals("fixed-width", run.json().at("/input/format").asText());
        assertEquals("12345678", run.item("fields", "path", "price").get("maximum").asText());
        assertEquals("654321", run.item("fields", "path", "stock").get("maximum").asText());
    }

    @Test
    void aLineOfDashesSaysWhereTheColumnsAre() {
        Cli run = Cli.piped("id   full name  note\n---- ---------- ----\n1    Ana Reyes  a b\n2    Ben Cruz\n", "columns");
        assertEquals(List.of("id", "full name", "note"), paths(run));
        assertEquals(1, run.item("columns", "path", "note").get("usable").asInt());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Dear Sir\nthe cat sat on the mat and\nwas the one to go for it\nand she has had it all 10\n",
            "INFO  started server 1\nWARN  disk is low 20%\nINFO  started server 2\nINFO  stopped server 3\n",
            "We ship on Monday.\nWe pack on Friday.\nWe rest on Sunday.\nWe work on Tuesday.\n",
            "a b\n1 2\n3 4\n",
            "Total\n100\n200\n300\n400\n"})
    void ordinaryTextIsNoTable(String text) {
        Cli run = Cli.piped(text, "columns");
        assertEquals(List.of("text"), paths(run), run.out());
    }

    @Test
    void givenColumnsDecide() {
        Cli run = Cli.piped("1001Ana Reyes 2010\n1002Ben Cruz  1985\n", "columns", "--columns", "id=1-4, name=5-14, year=15-");
        assertEquals(List.of("id", "name", "year"), paths(run));
        assertEquals(2, run.item("columns", "path", "id").get("usable").asInt());
        Cli named = Cli.piped("id  name\n1001Ana\n", "columns", "--columns", "id=1-4,name=5-");
        assertEquals(1, named.item("columns", "path", "id").get("usable").asInt());
        for (String wrong : List.of("id", "id=0-4", "id=5-2", "a=1-5,b=3-9", "a=1-2,a=3-4")) {
            assertEquals(2, Cli.piped("1001Ana\n", "columns", "--columns", wrong).exit(), wrong);
        }
        assertEquals(2, Cli.piped("1001Ana\n", "columns", "--columns", "id=1-4", "--input-format", "csv").exit());
        assertEquals(3, Cli.piped("only words here\n", "columns", "--input-format", "fixed-width").exit());
    }

    @Test
    void aLineThatIsTooLongIsLeftOutAndReported() {
        String good = PLAYERS.substring(PLAYERS.indexOf('\n') + 1);
        String shifted = PLAYERS + "1026322        Abad,  Ana Maria     ESP           950        \n" + good.repeat(5);
        Cli run = Cli.piped(shifted, "check");
        assertEquals(1, findings(run, "rejected").getFirst().get("count").asInt());
        assertTrue(run.err().contains("line 6"));
        assertEquals(1, Cli.piped(shifted, "check", "--fail-on", "warning").exit());
    }

    @Test
    void checkSaysWhatItDidNotUnderstandOrRead(@TempDir Path folder) throws IOException {
        Cli text = Cli.piped("just some words\nand some more\n", "check", "--fail-on", "warning");
        assertEquals(1, text.exit());
        assertEquals(1, findings(text, "no-fields").size());
        assertTrue(findings(Cli.piped("just some words\n", "check", "--input-format", "text"), "no-fields").isEmpty());
        assertEquals(1, findings(Cli.piped("a,b\n1,2\n3,4\n5,6\n", "check", "--max-records", "2"), "partial").size());
        Files.writeString(folder.resolve("a.csv"), "a,b\n1,2\n3,4\n");
        Files.writeString(folder.resolve("notes.txt"), "just some words\n");
        assertEquals(1, findings(Cli.run("check", folder.toString()), "skipped-files").getFirst().get("count").asInt());
    }

    @Test
    void readsMoreThanAMillionRecords() {
        Cli run = Cli.piped("n\n" + "7\n".repeat(1_000_001), "profile", "--input-format", "csv");
        assertEquals(1_000_001, run.result().at("/sampling/population").asInt());
    }

    /** @param customers enough of them make the document too large to be read whole */
    private static String shop(int customers) {
        StringBuilder xml = new StringBuilder("<export version=\"3\"><made by=\"shop\"><at>2026-01-02</at></made><customers>\n");
        for (int i = 0; i < customers; i++) {
            xml.append("<customer id=\"").append(i).append("\"><name>Ana &amp; ").append("x".repeat(300)).append("</name><phones><phone>1</phone><phone>2</phone></phones></customer>\n");
        }
        return xml.append("</customers><orders><order><no>1</no></order><order><no>2</no></order><order><no>3</no></order></orders></export>").toString();
    }

    @Test
    void aLargeDocumentGivesTheSameAsASmallOne() {
        Cli small = Cli.piped(shop(50), "discover");
        Cli large = Cli.piped(shop(45_000), "discover");
        assertFalse(small.diagnosed("read-in-parts"));
        assertTrue(large.diagnosed("read-in-parts"));
        for (Cli run : List.of(small, large)) {
            assertEquals(0, run.exit(), run.err());
            assertEquals(3, run.item("collections", "name", "orders.order").get("records").asInt(), run.out());
            assertEquals(1, run.item("collections", "name", "(document)").get("records").asInt());
        }
        assertEquals(50, small.item("collections", "name", "customers.customer").get("records").asInt());
        assertEquals(45_000, large.item("collections", "name", "customers.customer").get("records").asInt());
        assertEquals(paths(Cli.piped(shop(50), "columns")).stream().sorted().toList(), paths(Cli.piped(shop(45_000), "columns")).stream().sorted().toList());
        Cli one = Cli.piped(shop(45_000), "profile", "--collection", "customers.customer");
        assertEquals(45_000, one.result().at("/sampling/analyzed").asInt());
    }

    @Test
    void aDocumentCutShortGivesItsCompleteRecords() {
        Cli run = Cli.piped(shop(50), "profile", "--max-bytes", "5000");
        assertEquals(0, run.exit(), run.err());
        assertEquals("truncated", run.result().at("/sampling/method").asText());
        assertTrue(run.result().at("/sampling/analyzed").asInt() > 5);
        assertEquals(3, Cli.piped("<a><b>1</b><c>2</c></a>", "columns", "--max-bytes", "12").exit());
    }

    @Test
    void aLargeDocumentIsHeldToTheSameRules() {
        String large = shop(45_000);
        Cli broken = Cli.piped(large.replace("</orders>", "</order>"), "columns");
        assertEquals(3, broken.exit());
        assertTrue(broken.err().contains("[malformed]"), broken.err());
        Cli doctype = Cli.piped("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]>" + large, "columns");
        assertEquals(3, doctype.exit());
        assertTrue(doctype.err().contains("unsafe"));
    }
}
