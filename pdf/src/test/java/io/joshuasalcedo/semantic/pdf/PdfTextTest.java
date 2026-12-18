package io.joshuasalcedo.semantic.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.ports.Extractors;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.junit.jupiter.api.Test;

class PdfTextTest {

    /** One page per text; null for a page without any. */
    private static byte[] pdf(String password, boolean mayExtract, String... pages) throws IOException {
        try (PDDocument pdf = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String text : pages) {
                PDPage page = new PDPage();
                pdf.addPage(page);
                if (text != null) {
                    try (PDPageContentStream content = new PDPageContentStream(pdf, page)) {
                        content.beginText();
                        content.setFont(new PDType1Font(FontName.HELVETICA), 12);
                        content.newLineAtOffset(72, 700);
                        content.showText(text);
                        content.endText();
                    }
                }
            }
            if (password != null) {
                AccessPermission may = new AccessPermission();
                may.setCanExtractContent(mayExtract);
                pdf.protect(new StandardProtectionPolicy("owner", password, may));
            }
            pdf.save(out);
            return out.toByteArray();
        }
    }

    private static Input open(byte[] content) {
        return Input.stream("x.pdf", new ByteArrayInputStream(content), null, 1 << 20, Extractors.installed());
    }

    private static String code(byte[] content) {
        return assertThrows(InputException.class, () -> open(content)).code();
    }

    @Test
    void itIsFoundAndReadsPageByPage() throws IOException {
        assertInstanceOf(PdfText.class, Extractors.installed().all().getFirst());
        byte[] content = pdf(null, true, "Work order WO-1", null, "Status COMPLETED");
        try (Input input = open(content)) {
            assertEquals("Work order WO-1\nStatus COMPLETED\n", input.readAll());
            assertEquals(new Input.Extracted("pdf", 3, 1, content.length), input.extracted());
        }
    }

    @Test
    void scansLocksAndDamageAreToldApart() throws IOException {
        assertEquals("no-text", code(pdf(null, true, null, null)));
        assertEquals("locked", code(pdf("secret", true, "x")));
        assertEquals("locked", code(pdf("", false, "x")));
        assertEquals("malformed", code("%PDF-1.7 and then nothing".getBytes()));
    }
}
