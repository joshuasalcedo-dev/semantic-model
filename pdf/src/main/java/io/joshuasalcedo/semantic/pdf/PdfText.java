package io.joshuasalcedo.semantic.pdf;

import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.ports.TextExtractor;
import java.io.IOException;
import java.io.InputStream;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

/** The text a PDF holds, page by page and in reading order. Scripts, forms and attachments are left alone; nothing runs. */
public final class PdfText implements TextExtractor {

    /** Held, so that it stays off: PDFBox reports every oddity of a font, and stderr is for our own diagnostics. */
    private static final Logger QUIET = Logger.getLogger("org.apache");

    static {
        QUIET.setLevel(Level.OFF);
    }

    @Override
    public String id() {
        return "pdf";
    }

    @Override
    public boolean accepts(byte[] start, String fileName) {
        return start.length > 4 && start[0] == '%' && start[1] == 'P' && start[2] == 'D' && start[3] == 'F';
    }

    @Override
    public Extraction extract(InputStream content, int maxChars) throws IOException {
        try (PDDocument pdf = Loader.loadPDF(new RandomAccessReadBuffer(content), "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            if (!pdf.getCurrentAccessPermission().canExtractContent()) {
                throw new InputException("locked", "the PDF does not permit taking its text out");
            }
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            StringBuilder text = new StringBuilder();
            int pages = pdf.getNumberOfPages();
            int empty = 0;
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String found = stripper.getText(pdf);
                if (found.isBlank()) {
                    empty++;
                    continue;
                }
                text.append(found.strip()).append('\n');
                if (text.length() > maxChars) {
                    throw new InputException("too-large", "the PDF holds over " + maxChars + " characters");
                }
            }
            return new Extraction(text.toString(), pages, empty);
        } catch (InvalidPasswordException e) {
            throw new InputException("locked", "the PDF needs a password");
        }
    }
}
