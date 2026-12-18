package io.joshuasalcedo.semantic.detection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.joshuasalcedo.valueobject.Found;
import io.joshuasalcedo.valueobject.ValueObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** The faster scan finds exactly what the library's own does. */
class ValueObjectAdapterTest {

    private static List<String> brief(List<Found> found) {
        return found.stream().map(f -> f.type() + " " + f.start() + " " + f.end() + " " + f.value()).toList();
    }

    @Test
    void agreesWithTheLibrary() throws IOException {
        List<String> texts = new ArrayList<>();
        try (var files = Files.list(Path.of("fixtures"))) {
            for (Path file : files.sorted().toList()) {
                texts.addAll(Files.readAllLines(file));
            }
        }
        List<String> values = new ArrayList<>(Files.readAllLines(Path.of("fixtures/values.tsv")).stream().map(l -> l.split("\t")[1]).toList());
        values.addAll(List.of("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc", "visa ending in 1234", "**** **** **** 4242", "t.me/someone", "@someone_here", "P3D", "PT2H",
                "rgb(1, 2, 3)", "#fff", "::1", "10%", "00-1B-44-11-3A-B7", "Sept 5, 2026", "5.5.2026", "xxxx xxxx xxxx 1111", "amex - 1234", "pt5m"));
        Random random = new Random(7);
        for (int i = 0; i < 3_000; i++) { // values next to each other, with the separators text has
            Collections.shuffle(values, random);
            texts.add(String.join(List.of(" ", ", ", "; ", "\n", " and ", "/", "").get(i % 7), values.subList(0, 1 + i % 5)));
        }
        int found = 0;
        for (String text : texts) {
            var expected = ValueObject.scan(text);
            assertEquals(brief(expected), brief(ValueObjectAdapter.library(text)), text);
            found += expected.size();
        }
        assertTrue(found > 3_000, "only " + found + " values compared");
    }
}
