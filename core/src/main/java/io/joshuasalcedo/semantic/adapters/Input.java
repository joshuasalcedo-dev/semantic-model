package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.ports.Extractors;
import io.joshuasalcedo.semantic.ports.TextExtractor;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/** One input, opened once, bounded, and decoded strictly. */
public final class Input implements AutoCloseable {

    private static final int HEAD = 64 * 1024;
    /** Enough to recognise a file that is not text. */
    private static final int START = 1024;

    private final String source;
    private final String fileName;
    private final Bounded bounded;
    private final BufferedInputStream stream;
    private final Charset charset;
    private final String head;
    private final Extracted extracted;
    private boolean opened;
    private boolean held;

    /**
     * How the text was got out of a file that is not text.
     *
     * @param by          the extractor
     * @param parts       pages, for a PDF
     * @param withoutText parts that gave none
     * @param bytes       size of the file itself
     */
    public record Extracted(String by, int parts, int withoutText, long bytes) {}

    private Input(String source, String fileName, InputStream raw, Charset requested, long maxBytes, Extracted extracted) throws IOException {
        this.extracted = extracted;
        this.source = source;
        this.fileName = fileName;
        this.bounded = new Bounded(raw, maxBytes);
        this.stream = new BufferedInputStream(bounded, HEAD);
        stream.mark(HEAD);
        byte[] first = stream.readNBytes(HEAD - 1);
        stream.reset();
        int bom = 0;
        Charset detected = StandardCharsets.UTF_8;
        if (first.length >= 3 && first[0] == (byte) 0xEF && first[1] == (byte) 0xBB && first[2] == (byte) 0xBF) {
            bom = 3;
        } else if (first.length >= 2 && first[0] == (byte) 0xFF && first[1] == (byte) 0xFE) {
            bom = 2;
            detected = StandardCharsets.UTF_16LE;
        } else if (first.length >= 2 && first[0] == (byte) 0xFE && first[1] == (byte) 0xFF) {
            bom = 2;
            detected = StandardCharsets.UTF_16BE;
        }
        this.charset = bom > 0 || requested == null ? detected : requested;
        stream.skipNBytes(bom);
        this.head = charset.decode(ByteBuffer.wrap(first, bom, first.length - bom)).toString();
    }

    public static Input text(String text, long maxBytes) {
        return open("inline", null, new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), null, maxBytes, Extractors.NONE);
    }

    public static Input stdin(InputStream in, Charset charset, long maxBytes) {
        return stdin(in, charset, maxBytes, Extractors.NONE);
    }

    public static Input stdin(InputStream in, Charset charset, long maxBytes, Extractors extractors) {
        return open("stdin", null, in, charset, maxBytes, extractors);
    }

    /** Content an application has at hand, such as a stored upload. {@code name} helps to tell the format. */
    public static Input stream(String name, InputStream content, Charset charset, long maxBytes, Extractors extractors) {
        return open("file", name, content, charset, maxBytes, extractors);
    }

    public static Input file(String path, Charset charset, long maxBytes) {
        return file(path, charset, maxBytes, Extractors.NONE);
    }

    public static Input file(String path, Charset charset, long maxBytes, Extractors extractors) {
        Path file;
        try {
            file = Path.of(path);
        } catch (InvalidPathException e) {
            throw new InputException("not-found", "not a valid path");
        }
        if (!Files.isRegularFile(file)) {
            throw new InputException("not-found", Files.isDirectory(file) ? "'" + path + "' is a directory"
                    : "no such file: " + path);
        }
        try {
            return open("file", file.getFileName().toString(), Files.newInputStream(file), charset, maxBytes, extractors);
        } catch (IOException e) {
            throw new InputException("unreadable", "cannot read " + path + ": " + e.getClass().getSimpleName());
        }
    }

    private static Input open(String source, String name, InputStream raw, Charset charset, long maxBytes, Extractors extractors) {
        try {
            BufferedInputStream content = new BufferedInputStream(raw, HEAD);
            content.mark(START);
            byte[] start = content.readNBytes(START);
            content.reset();
            TextExtractor extractor = extractors.find(start, name);
            return extractor == null ? new Input(source, name, content, charset, maxBytes, null)
                    : extract(extractor, source, name, content, maxBytes);
        } catch (IOException e) {
            throw new InputException("unreadable", "cannot read the input: " + e.getClass().getSimpleName());
        }
    }

    private static Input extract(TextExtractor extractor, String source, String name, InputStream content, long maxBytes) throws IOException {
        try (content) {
            Bounded bounded = new Bounded(content, maxBytes == Limits.NONE ? Limits.MAX_DOCUMENT_CHARS : maxBytes);
            TextExtractor.Extraction found;
            try {
                found = extractor.extract(bounded, Limits.MAX_DOCUMENT_CHARS);
            } catch (IOException e) {
                throw bounded.truncated ? tooLarge() : new InputException("malformed", "the " + extractor.id() + " file is damaged");
            }
            if (bounded.truncated) {
                throw tooLarge();
            }
            if (found.text().isBlank()) {
                throw new InputException("no-text", "the " + extractor.id() + " file has " + found.parts()
                        + " part(s) and no text; if they are scans, they need text recognition (OCR) first");
            }
            return new Input(source, name, new ByteArrayInputStream(found.text().getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8,
                    Limits.NONE, new Extracted(extractor.id(), found.parts(), found.withoutText(), bounded.count));
        }
    }

    private static InputException tooLarge() {
        return new InputException("too-large", "the file cannot be read in part and is over --max-bytes, which is 64 MiB here unless it is given");
    }

    /** How its text was got out, or null when the input is text itself. */
    public Extracted extracted() {
        return extracted;
    }

    /** {@code inline}, {@code stdin} or {@code file}. */
    public String source() {
        return source;
    }

    /** The file's name without its folder, or null. */
    public String fileName() {
        return fileName;
    }

    /** The first part of the input, for telling its format. */
    public String head() {
        return head;
    }

    public boolean truncated() {
        return bounded.truncated;
    }

    /** For a document that is held in memory: stops at a size that fits, unless the caller chose one. */
    void hold() {
        if (bounded.max == Limits.NONE) {
            bounded.max = Limits.MAX_DOCUMENT_CHARS;
            held = true;
        }
    }

    /** Why there was more than was read. */
    String cut() {
        return held ? "reading stopped at 64 MiB, because this document has to be held in memory (--max-bytes allows more)"
                : "reading stopped at --max-bytes";
    }

    public long bytesRead() {
        return extracted == null ? bounded.count : extracted.bytes();
    }

    /** The whole input as characters. Can be called once. */
    public BufferedReader reader() {
        if (opened) {
            throw new IllegalStateException("input already consumed");
        }
        opened = true;
        Reader decoded = new InputStreamReader(stream, charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT));
        return new BufferedReader(decoded, HEAD);
    }

    /** The whole input in memory, for formats that cannot be streamed. */
    public String readAll() {
        StringBuilder out = new StringBuilder();
        char[] buffer = new char[16 * 1024];
        Reader r = reader();
        try {
            for (int n = r.read(buffer); n >= 0; n = r.read(buffer)) {
                out.append(buffer, 0, n);
                if (out.length() > Limits.MAX_DOCUMENT_CHARS) {
                    throw new InputException("too-large", "this format is read whole and the input is over "
                            + Limits.MAX_DOCUMENT_CHARS + " characters");
                }
            }
        } catch (IOException e) {
            if (!truncated()) {
                throw wrap(e);
            }
        }
        if (truncated()) {
            throw new InputException("too-large", "the input is over --max-bytes and this format cannot be read in part");
        }
        return out.toString();
    }

    public InputException wrap(IOException e) {
        return e instanceof CharacterCodingException
                ? new InputException("encoding", "the input is not valid " + charset + "; name its encoding with --encoding")
                : new InputException("unreadable", "cannot read the input: " + e.getClass().getSimpleName());
    }

    @Override
    public void close() {
        if (source.equals("stdin")) {
            return;
        }
        try {
            stream.close();
        } catch (IOException e) {
            // only read from: a failed close loses nothing
        }
    }

    /** Ends the stream at the limit and remembers that there was more. */
    private static final class Bounded extends FilterInputStream {
        private long max;
        private long count;
        private boolean truncated;

        Bounded(InputStream in, long max) {
            super(in);
            this.max = max;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (truncated) {
                return -1;
            }
            if (count >= max) {
                truncated = in.read() >= 0;
                return -1;
            }
            int n = in.read(b, off, (int) Math.min(len, max - count));
            count += Math.max(n, 0);
            return n;
        }

        @Override
        public int available() throws IOException {
            return truncated ? 0 : in.available();
        }
    }
}
