package io.joshuasalcedo.semantic.ports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.FormatDetector;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.Limits;
import io.joshuasalcedo.semantic.adapters.ModelJson;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.discovery.Discovery;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** The core as a library: no command line, and an extractor of the application's own. */
class ExtractorsTest {

    /** Files that begin with {@code TICKET} and hold their text backwards. */
    private static final class Backwards implements TextExtractor {
        @Override
        public String id() {
            return "ticket";
        }

        @Override
        public boolean accepts(byte[] start, String fileName) {
            return new String(start, StandardCharsets.US_ASCII).startsWith("TICKET");
        }

        @Override
        public Extraction extract(InputStream content, int maxChars) throws IOException {
            String body = new String(content.readAllBytes(), StandardCharsets.UTF_8).substring("TICKET".length());
            if (body.equals("broken")) {
                throw new IOException("secret detail");
            }
            return new Extraction(new StringBuilder(body).reverse().toString(), 3, 1);
        }
    }

    private static Input open(String content, long maxBytes) {
        return Input.stream("a.bin", new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), null, maxBytes, Extractors.of(new Backwards()));
    }

    private static String ticket(String text) {
        return "TICKET" + new StringBuilder(text).reverse();
    }

    @Test
    void itsTextIsReadLikeAnyOtherText() {
        String content = ticket("mail jane@example.com\nsecond line\n");
        try (Input input = open(content, 1000)) {
            var format = FormatDetector.detect(input, null, null);
            assertEquals(InputFormat.TEXT, format.format());
            assertEquals(new Input.Extracted("ticket", 3, 1, content.length()), input.extracted());
            Discovery.Result found = Discovery.run(input, format, new Readers.Options(Limits.DEFAULT, null), Discovery.Sample.ALL, new Diagnostics());
            var profile = found.collections().values().iterator().next();
            assertEquals(2, profile.records());
            JsonNode json = ModelJson.profile(profile.fields(false).getFirst());
            assertEquals("text", json.get("path").asText());
            assertFalse(json.toString().contains("jane@example.com"), "a library user gets masked results too");
        }
    }

    @Test
    void failuresSayWhatAndNotWhy() {
        assertEquals("no-text", assertThrows(InputException.class, () -> open(ticket("  \n "), 1000)).code());
        assertEquals("too-large", assertThrows(InputException.class, () -> open(ticket("x".repeat(50)), 20)).code());
        InputException broken = assertThrows(InputException.class, () -> open("TICKETbroken", 1000));
        assertEquals("malformed", broken.code());
        assertFalse(broken.getMessage().contains("secret"));
    }

    @Test
    void textPassesThemByAndWithoutOneNothingChanges() {
        try (Input input = open("a,b\n1,2\n", 1000)) {
            assertNull(input.extracted());
            assertEquals(InputFormat.CSV, FormatDetector.detect(input, null, null).format());
        }
        InputException e = assertThrows(InputException.class, () -> FormatDetector.detect(Input.text("%PDF-1.7", 100), null, null));
        assertEquals("unsupported", e.code());
        assertEquals(0, Extractors.installed().all().size(), "the core brings none of its own");
    }
}
