package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.joshuasalcedo.semantic.detection.Match;
import io.joshuasalcedo.semantic.detection.Recognizer;
import io.joshuasalcedo.semantic.model.SemanticType;
import io.joshuasalcedo.valueobject.ValueObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Milestone 02: values, alone and inside text. */
class DetectionTest {

    private record Score(int hits, int wrong, int missed, List<String> errors) {
        double precision() {
            return hits + wrong == 0 ? 1 : (double) hits / (hits + wrong);
        }

        double recall() {
            return hits + missed == 0 ? 1 : (double) hits / (hits + missed);
        }
    }

    private static Score score(List<String[]> rows, Function<String, String> reader) {
        int hits = 0;
        int wrong = 0;
        int missed = 0;
        List<String> errors = new ArrayList<>();
        for (String[] row : rows) {
            String expected = row[0].equals("-") ? null : row[0];
            String actual = reader.apply(row[1]);
            if (expected != null && expected.equals(actual)) {
                hits++;
                continue;
            }
            wrong += actual == null ? 0 : 1;
            missed += expected == null ? 0 : 1;
            if (expected != null || actual != null) {
                errors.add(row[1] + " : expected " + row[0] + ", read as " + actual);
            }
        }
        return new Score(hits, wrong, missed, errors);
    }

    private static String alone(String text) {
        Map<String, String> names = Map.of("PHONE_NUMBER", "phone", "FIAT_CURRENCY", "currency", "LINK", "url", "UNIQUE_ID", "uuid",
                "IPV4_ADDRESS", "ip-address", "IPV6_ADDRESS", "ip-address", "CALENDAR_DATE", "date", "SEMANTIC_VERSION", "version",
                "DATE_TIME_WITH_ZONE", "timestamp", "DOMAIN_NAME", "domain");
        return ValueObject.identify(text).map(t -> names.getOrDefault(t.name(), t.name().toLowerCase(Locale.ROOT).replace('_', '-'))).orElse(null);
    }

    private static String ours(String text) {
        return Recognizer.identify(text).stream().filter(m -> m.confidence() >= 0.5).findFirst().map(m -> m.type().id()).orElse(null);
    }

    /** Writes target/detection-report.txt, which the milestone's report quotes. */
    @Test
    void beatsTheLibraryAloneOnLabelledValues() throws IOException {
        List<String[]> rows = Files.readAllLines(Path.of(Cli.fixture("values.tsv"))).stream().map(l -> l.split("\t")).toList();
        Score library = score(rows, DetectionTest::alone);
        Score tool = score(rows, DetectionTest::ours);
        StringBuilder report = new StringBuilder(String.format(Locale.ROOT, "values %d%nvalue-object alone: precision %.3f recall %.3f%nrecognizer: precision %.3f recall %.3f%n",
                rows.size(), library.precision(), library.recall(), tool.precision(), tool.recall()));
        Map<String, List<String[]>> families = new TreeMap<>();
        rows.forEach(r -> families.computeIfAbsent(r[0], k -> new ArrayList<>()).add(r));
        families.forEach((family, of) -> {
            long right = of.stream().filter(r -> r[0].equals(String.valueOf(ours(r[1])).replace("null", "-"))).count();
            long before = of.stream().filter(r -> r[0].equals(String.valueOf(alone(r[1])).replace("null", "-"))).count();
            report.append(String.format("%-18s %d labelled, library %d right, recognizer %d right%n", family, of.size(), before, right));
        });
        for (var run : Map.<String, Function<String, String>>of("library", DetectionTest::alone, "recognizer", DetectionTest::ours).entrySet()) {
            long start = 0;
            for (int i = 0; i < 400; i++) {
                if (i == 200) {
                    start = System.nanoTime();
                }
                rows.forEach(r -> run.getValue().apply(r[1]));
            }
            report.append(String.format(Locale.ROOT, "%s: %.1f us per value%n", run.getKey(), (System.nanoTime() - start) / 1000.0 / 200 / rows.size()));
        }
        library.errors().forEach(e -> report.append("library  ").append(e).append('\n'));
        tool.errors().forEach(e -> report.append("recognizer  ").append(e).append('\n'));
        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target/detection-report.txt"), report);
        assertTrue(tool.precision() >= 0.95 && tool.recall() >= 0.95, report.toString());
        assertTrue(tool.recall() > library.recall() && tool.precision() > library.precision(), report.toString());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"149.99 USD|money|149.99 USD", "₱1,500.50|money|1500.50 PHP", "2.5 kg|quantity|2.5 kg", "+63 917 555 0142|phone|+639175550142",
            "JANE@EXAMPLE.ORG|email|JANE@example.org", "31 Jan 2026|date|2026-01-31", "2026-01-31 10:00:00|timestamp|2026-01-31T10:00", "kg|measurement-unit|kilogram"})
    void parseNormalizes(String value, String type, String normalized) {
        Cli run = Cli.run("parse", value);
        assertEquals(0, run.exit());
        assertEquals(type, run.result().get("type").asText());
        assertEquals(normalized, run.result().get("normalized").asText());
    }

    @Test
    void ambiguityIsReportedAndNotResolved() {
        Cli date = Cli.run("parse", "01/02/2026");
        assertTrue(date.result().get("normalized").isNull());
        assertEquals("2026-02-01", date.result().at("/parts/dayFirst").asText());
        assertEquals("2026-01-02", date.result().at("/parts/monthFirst").asText());
        Cli money = Cli.run("parse", "$20");
        assertTrue(money.result().get("normalized").isNull());
        assertEquals("ambiguous", money.result().at("/parts/currency").asText());
        assertTrue(Cli.run("identify", "PH").result().has("alternatives"));
    }

    @Test
    void validateValueAnswersWithItsExitCode() {
        assertEquals(0, Cli.run("validate", "value", "jane@example.com", "--type", "email").exit());
        assertEquals(1, Cli.run("validate", "value", "jane@", "--type", "email").exit());
        assertEquals(1, Cli.run("parse", "hello there").exit());
        Cli unsupported = Cli.run("validate", "value", "x", "--type", "postcode");
        assertEquals(2, unsupported.exit());
        assertTrue(unsupported.err().contains("unsupported type 'postcode'") && unsupported.err().contains("email"));
        assertEquals(2, Cli.run("validate", "value", "x").exit());
    }

    @Test
    void offsetsAreCodePoints() {
        String text = "😀 Zoë: jane@example.com\r\nNext: INV-123 due tomorrow";
        Cli run = Cli.run("detect", text, "--show-values");
        int[] cps = text.codePoints().toArray();
        run.result().get("matches").forEach(m -> assertEquals(m.get("text").asText(),
                new String(cps, m.get("start").asInt(), m.get("end").asInt() - m.get("start").asInt())));
        assertEquals(3, run.result().get("total").asInt());
        assertEquals(2, run.item("matches", "type", "business-id").get("line").asInt());
        assertEquals(7, run.item("matches", "type", "business-id").get("column").asInt());
    }

    @Test
    void proseIsNotMoneyOrInches() {
        Cli run = Cli.run("detect", "All 5 of us try 20 times; 10 in stock, in 5 m");
        assertFalse(run.result().get("counts").has("money"), run.out());
        assertFalse(run.out().contains("10 in"), run.out());
    }

    @Test
    void sensitiveValuesAreMaskedUnlessAskedFor() {
        String text = "jane@example.com +63 917 555 0142 4111 1111 1111 1111 password=hunter22 GB82 WEST 1234 5698 7654 32";
        for (String command : List.of("detect", "identify", "scan")) {
            Cli run = Cli.piped(text, command, "-");
            for (String secret : List.of("jane@", "555", "4111", "hunter22", "WEST")) {
                assertFalse((run.out() + run.err()).contains(secret), command + " shows " + secret);
            }
        }
        assertFalse(Cli.run("identify", "jane@example.com").out().contains("jane@"));
        assertTrue(Cli.run("identify", "jane@example.com", "--show-values").out().contains("jane@example.com"));
        assertTrue(Cli.piped(text, "detect", "--show-values").out().contains("hunter22"));
    }

    @Test
    void scanCountsPastItsLimitAndFiltersTypes() {
        Cli run = Cli.piped("a@example.com\n".repeat(50) + "INV-123", "scan", "--limit", "3");
        assertEquals(51, run.result().get("total").asInt());
        assertEquals(3, run.result().get("returned").asInt());
        assertEquals(50, run.result().at("/counts/email").asInt());
        assertEquals(1, Cli.piped("a@example.com INV-123", "scan", "--type", "business-id").result().get("total").asInt());
    }

    @Test
    void findsValuesInSourceAndConfiguration() {
        assertTrue(Cli.run("scan", Cli.fixture("Source.java.txt")).result().at("/counts/url").asInt() == 1);
        assertTrue(Cli.run("scan", Cli.fixture("application.properties")).result().at("/counts/ip-address").asInt() == 1);
    }

    @Test
    void longHostileTextEndsQuickly() {
        for (String text : List.of("a".repeat(200_000), "1 ".repeat(50_000), "1 A".repeat(40_000), "-".repeat(100_000), "1,".repeat(50_000))) {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(10), () -> Recognizer.scan(text));
        }
    }

    @Test
    void everyTypeHasAnIdThatReadsBack() {
        for (SemanticType t : SemanticType.values()) {
            assertEquals(t, SemanticType.of(t.id()).orElseThrow());
        }
        assertTrue(Recognizer.identify("INV-123").stream().map(Match::type).toList().contains(SemanticType.BUSINESS_ID));
    }
}
