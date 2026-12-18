package io.joshuasalcedo.semantic.ports;

import java.io.IOException;
import java.io.InputStream;

/**
 * Port: gets the text out of a file that is not text, such as a PDF, a scan or an office document. The core has none of
 * its own. An implementation on the class path that is named in {@code META-INF/services} is found by
 * {@link Extractors#installed()}; an application can also hand its own to {@link Extractors#of}.
 *
 * <p>What comes back is treated as plain text: limits, detection and redaction work as for any other text.
 */
public interface TextExtractor {

    /** Short and stable, such as {@code pdf}; results name it. */
    String id();

    /**
     * Whether it reads this file. Judge by the content where the format has a signature; names can be wrong.
     *
     * @param start    the first bytes, at most 1024
     * @param fileName without its folder, or null when there is none
     */
    boolean accepts(byte[] start, String fileName);

    /**
     * @param content  the whole file; the caller closes it
     * @param maxChars more text than this is refused
     * @throws io.joshuasalcedo.semantic.adapters.InputException when the file is locked or damaged, saying which
     * @throws IOException when it cannot be read
     */
    Extraction extract(InputStream content, int maxChars) throws IOException;

    /**
     * @param text        with a line break after each part
     * @param parts       pages, slides, sheets: whatever the format is made of
     * @param withoutText parts that gave no text, such as scanned pages
     */
    record Extraction(String text, int parts, int withoutText) {}
}
