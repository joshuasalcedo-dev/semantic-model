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

/** What {@code check} reports, and the keys, references and dates it depends on. */
class CheckTest {

    private static final String KEY = "AKIA" + "ABCDEFGHIJKLMNOP";

    @TempDir
    Path folder;

    private static List<JsonNode> findings(Cli run, String code) {
        return run.result().get("findings").valueStream().filter(f -> f.get("code").asText().equals(code)).toList();
    }

    private static JsonNode only(Cli run, String code) {
        List<JsonNode> found = findings(run, code);
        assertEquals(1, found.size(), code + " in " + run.out());
        return found.getFirst();
    }

    /** 40 customers with ids from 000100, then the rows given; and 40 orders, the first two of unknown customers. */
    private Path shop(String... rows) throws IOException {
        StringBuilder customers = new StringBuilder("id,name\n");
        StringBuilder orders = new StringBuilder("orderNo,customerId\n");
        for (int i = 0; i < 40; i++) {
            customers.append("%06d,Shop %d\n".formatted(100 + i, i));
            orders.append("SO-%d,%06d\n".formatted(1000 + i, i < 2 ? 900 : 100 + i));
        }
        for (String row : rows) {
            customers.append(row).append('\n');
        }
        Files.writeString(folder.resolve("customers.csv"), customers);
        Files.writeString(folder.resolve("orders.csv"), orders);
        return folder;
    }

    @Test
    void copiesOfARecordDoNotHideAKeyOrItsReferences() throws IOException {
        String shop = shop("000100,Shop 0", "000101,Shop 1", "000101,Shop 1").toString();
        Cli run = Cli.run("check", shop);
        assertEquals(3, only(run, "exact-copies").get("count").asInt());
        assertEquals("2 records without a match in customers.id", only(run, "no-match").get("finding").asText());
        assertEquals("orders", only(run, "no-match").get("collection").asText());
        assertTrue(findings(run, "repeated-key").isEmpty());

        Cli model = Cli.run("infer", shop);
        assertEquals("customerId", model.item("relationships", "kind", "reference").at("/fromProperties/0").asText());
        JsonNode key = model.item("inferences", "kind", "candidateKey");
        assertEquals("id", key.at("/properties/0").asText());
        assertTrue(key.get("evidence").toString().contains("{\"fact\":\"exact copies\",\"value\":\"3\"}"));
        assertTrue(key.get("limitations").toString().contains("have to be removed first"));
    }

    @Test
    void aValueSharedByDifferentRecordsIsNoKey() throws IOException {
        String shop = shop("000100,Another shop", "000101,Shop 1").toString();
        Cli run = Cli.run("check", shop);
        assertEquals(1, only(run, "exact-copies").get("count").asInt());
        assertEquals(1, only(run, "repeated-key").get("count").asInt());
        assertEquals("id", only(run, "repeated-key").get("path").asText());

        Cli model = Cli.run("infer", shop);
        assertTrue(model.result().get("relationships").isEmpty());
        assertTrue(model.result().get("inferences").valueStream().noneMatch(i -> i.get("entity").asText().equals("Customer")
                && i.get("kind").asText().equals("candidateKey")));
        assertTrue(model.diagnosed("nearly-key"));
    }

    @Test
    void aBlankIsNotMadeUpForByACopy() throws IOException {
        // 41 different records and 40 ids: as many values as rows without the blank, but one record has none
        Cli run = Cli.run("infer", shop(",Nameless", "000100,Shop 0").toString());
        assertTrue(run.result().get("relationships").isEmpty(), run.out());
    }

    @Test
    void secretsAreLocatedAndNeverShown() throws IOException {
        Files.writeString(folder.resolve("log.jsonl"), "{\"m\":{\"text\":[\"fine\"]}}\n{\"m\":{\"text\":[\"fine\",\"use " + KEY + "\"]}}\n");
        for (String input : List.of(folder.toString(), folder.resolve("log.jsonl").toString())) {
            Cli run = Cli.run("check", input);
            JsonNode secret = only(run, "secret");
            assertEquals("error", secret.get("severity").asText());
            assertEquals("m.text[]", secret.get("path").asText());
            assertEquals(input.equals(folder.toString()) ? "[\"log.jsonl, line 2\"]" : "[\"line 2\"]", secret.get("places").toString());
            assertEquals(secret, run.result().at("/findings/0"), "the worst comes first");
            assertFalse(run.out().contains(KEY) || run.err().contains(KEY));
        }
    }

    @Test
    void oneClearDateSettlesTheOrder() {
        assertEquals("the day comes first in these dates", dates("01/02/2026", "26/03/2026", "03/04/2026"));
        assertEquals("the month comes first in these dates", dates("01/02/2026", "03/26/2026", "03/04/2026"));
        assertEquals("some dates have the day first and some the month", dates("26/03/2026", "03/26/2026", "03/04/2026"));
        assertEquals("the dates do not say if day or month comes first", dates("01/02/2026", "02/03/2026", "03/04/2026"));
        assertTrue(findings(Cli.piped("d\n2026-01-02\n2026-03-04\n", "check", "--input-format", "csv"), "date-order").isEmpty());
        assertEquals("day-first", Cli.piped("d\n01/02/2026\n26/03/2026\n", "profile", "--input-format", "csv")
                .result().at("/fields/0/dateOrder").asText());
    }

    private static String dates(String... values) {
        return only(Cli.piped("d\n" + String.join("\n", values) + "\n", "check", "--input-format", "csv"), "date-order").get("finding").asText();
    }

    @Test
    void wordsAmongNumbersAreReportedAndNumbersAmongWordsAreNot() {
        StringBuilder csv = new StringBuilder("amount,label\n");
        for (int i = 0; i < 30; i++) {
            csv.append(i == 7 ? "N/A" : i + ".50").append(',').append(i == 9 ? "12" : "word" + i).append('\n');
        }
        Cli run = Cli.piped(csv.toString(), "check");
        assertEquals("1 of 30 values are not numbers", only(run, "mixed-types").get("finding").asText());
        assertEquals("amount", only(run, "mixed-types").get("path").asText());
    }

    @Test
    void gapsAreCountedByKind() {
        Cli run = Cli.piped("[{\"a\":1,\"b\":\"x\"},{\"a\":2,\"b\":null},{\"a\":3,\"b\":\"\"},{\"a\":4}]", "check");
        assertEquals("1 missing, 1 null, 1 blank of 4", only(run, "incomplete").get("finding").asText());
        assertEquals("no value in any of 2", only(Cli.piped("[{\"a\":1,\"b\":null},{\"a\":2,\"b\":null}]", "check"), "empty").get("finding").asText());
    }

    @Test
    void theExitCodeFollowsTheWorstFinding() {
        String clean = "[{\"a\":1},{\"a\":2}]";
        String info = "[{\"a\":1,\"b\":1},{\"a\":2}]";
        String warning = "[{\"a\":1},{\"a\":1}]";
        String error = "[{\"a\":\"" + KEY + "\"},{\"a\":\"x\"}]";
        assertEquals(0, Cli.piped(error, "check").exit());
        assertEquals(0, Cli.piped(clean, "check", "--fail-on", "any").exit());
        assertEquals(1, Cli.piped(info, "check", "--fail-on", "any").exit());
        assertEquals(0, Cli.piped(info, "check", "--fail-on", "warning").exit());
        assertEquals(1, Cli.piped(warning, "check", "--fail-on", "warning").exit());
        assertEquals(0, Cli.piped(warning, "check", "--fail-on", "error").exit());
        assertEquals(1, Cli.piped(error, "check", "--fail-on", "error").exit());
        assertEquals(2, Cli.piped(clean, "check", "--fail-on", "never").exit());
    }
}
