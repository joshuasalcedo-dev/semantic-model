package io.joshuasalcedo.semantic.profiling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Distinct counts past what memory holds. */
class HashesTest {

    private static long left() throws IOException {
        try (var files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(f -> f.getFileName().toString().matches("semantic-.*\\.hashes")).count();
        }
    }

    @Test
    void countsExactlyThroughATemporaryFileAndLeavesNone() throws IOException {
        long before = left();
        Hashes hashes = new Hashes();
        int distinct = 5_300_000; // a million in memory, the rest in the file, counted in three parts
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < distinct; i++) {
                hashes.add(Hashes.mix(i + 1));
            }
        }
        assertEquals(distinct, hashes.size());
        assertEquals(distinct, hashes.size());
        assertTrue(hashes.exact());
        assertEquals(before, left());
    }
}
