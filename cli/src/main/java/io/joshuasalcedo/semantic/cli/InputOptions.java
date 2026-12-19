package io.joshuasalcedo.semantic.cli;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.FixedWidth;
import io.joshuasalcedo.semantic.adapters.FormatDetector;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.Limits;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.discovery.Discovery;
import io.joshuasalcedo.semantic.discovery.Folder;
import io.joshuasalcedo.semantic.discovery.Observer;
import io.joshuasalcedo.semantic.ports.Extractors;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;

/** Where input comes from, how to read it and how much of it. */
final class InputOptions {

    /** Built in, such as the one for PDF files. */
    private static final Extractors EXTRACTORS = Extractors.installed();

    enum Source { auto, text, file, stdin }

    enum SampleMethod { head, reservoir }

    static final class Formats implements Iterable<String> {
        @Override
        public java.util.Iterator<String> iterator() {
            return InputFormat.ids().iterator();
        }
    }

    @Option(names = "--input", paramLabel = "INPUT",
            description = "The input, for a value that would otherwise be taken for a subcommand or an option.")
    String named;

    @Option(names = "--source", paramLabel = "SOURCE", defaultValue = "auto",
            description = "What INPUT is: auto, text, file or stdin (default ${DEFAULT-VALUE}).")
    Source source;

    @Option(names = "--input-format", paramLabel = "FORMAT", completionCandidates = Formats.class,
            description = "Read the input as ${COMPLETION-CANDIDATES} instead of detecting it.")
    String format;

    @Option(names = "--delimiter", paramLabel = "CHAR", description = "Cell separator for delimited text; \\t is a tab.")
    String delimiter;

    @Option(names = "--header", negatable = true, description = "Whether the first row of delimited text holds names.")
    Boolean header;

    @Option(names = "--columns", paramLabel = "LIST",
            description = "Where the columns of fixed-width text are, counted from 1, such as id=1-15,name=16-76,note=77-.")
    String columns;

    @Option(names = "--encoding", paramLabel = "NAME", description = "Encoding of a file or stdin (default UTF-8, or its byte order mark).")
    String encoding;

    @Option(names = "--collection", paramLabel = "PATH",
            description = "Use the items of this list as the records, such as data.items. semantic collections shows what there is.")
    String collection;

    @Option(names = "--recover", description = "Read JSON that breaks off too early up to its last complete item.")
    boolean recover;

    @Option(names = "--sample", paramLabel = "N", description = "Look at N records per collection instead of all.")
    Integer sample;

    @Option(names = "--sample-method", paramLabel = "METHOD", defaultValue = "head",
            description = "head: the first N. reservoir: N spread evenly, the same ones every run (default ${DEFAULT-VALUE}).")
    SampleMethod sampleMethod;

    @Option(names = "--max-bytes", paramLabel = "N", description = "Stop reading after N bytes (default: read all of it).")
    long maxBytes = Limits.NONE;

    @Option(names = "--max-records", paramLabel = "N", description = "Stop after N records (default: read all of them).")
    long maxRecords = Limits.NONE;

    @Option(names = "--max-depth", paramLabel = "N", defaultValue = "64", description = "Deepest nesting accepted, up to 200 (default ${DEFAULT-VALUE}).")
    int maxDepth;

    @Option(names = "--max-fields", paramLabel = "N", defaultValue = "2000", description = "Most fields in one record (default ${DEFAULT-VALUE}).")
    int maxFields;

    /** @param format what it was read as, and why */
    record Opened(Input input, FormatDetector.Detected format) {}

    Limits limits(CommandLine command) {
        if (maxBytes < 1 || maxRecords < 1 || maxDepth < 1 || maxDepth > 200 || maxFields < 1 || sample != null && sample < 1) {
            throw new ParameterException(command, "limits and --sample are 1 or more, and --max-depth at most 200");
        }
        return new Limits(maxBytes, maxRecords, maxDepth, maxFields);
    }

    /** Records as they are written. */
    Readers.Options readers(CommandLine command) {
        return new Readers.Options(limits(command), header, collection, false, false, recover, columns(command));
    }

    /** @param explode whether the lists in a single document are collections of their own */
    Readers.Options collections(CommandLine command, boolean explode) {
        return new Readers.Options(limits(command), header, collection, explode, true, recover, columns(command));
    }

    /** The most records a command may keep in memory itself. */
    long held() {
        return maxRecords == Limits.NONE ? Limits.DEFAULT.maxRecords() : maxRecords;
    }

    private List<FixedWidth.Column> columns(CommandLine command) {
        try {
            return columns == null ? null : FixedWidth.columns(columns);
        } catch (IllegalArgumentException e) {
            throw new ParameterException(command, "--columns: " + e.getMessage());
        }
    }

    /** The folder INPUT names, or null when it is anything else. */
    Path folder(String positional) {
        String value = positional != null ? positional : named;
        if (value == null || value.equals("-") || source != Source.auto && source != Source.file) {
            return null;
        }
        try {
            return value.length() < 4096 && Files.isDirectory(Path.of(value)) ? Path.of(value) : null;
        } catch (InvalidPathException e) {
            return null;
        }
    }

    Folder.Result read(Path folder, boolean explode, CommandLine command, Diagnostics diagnostics, Observer observer) {
        return Folder.run(folder, charset(command), requested(command), delimiter(command), collections(command, explode), sample(), diagnostics,
                EXTRACTORS, observer);
    }

    private InputFormat requested(CommandLine command) {
        if (columns != null) {
            if (format != null && InputFormat.of(format).orElse(null) != InputFormat.FIXED_WIDTH || delimiter != null) {
                throw new ParameterException(command, "--columns is for fixed-width text; leave out --delimiter and any other --input-format");
            }
            columns(command);
            return InputFormat.FIXED_WIDTH;
        }
        return format == null ? null : InputFormat.of(format).orElseThrow(() ->
                new ParameterException(command, "unknown input format '" + format + "'; one of " + String.join(", ", InputFormat.ids())));
    }

    Discovery.Sample sample() {
        return new Discovery.Sample(sample, sampleMethod.name());
    }

    /**
     * @param positional INPUT as given, or null
     * @param textFirst  whether the command is about a value, so that INPUT is text unless the caller says otherwise
     */
    Opened open(String positional, boolean textFirst, Io io, CommandSpec spec, Diagnostics diagnostics) {
        CommandLine command = spec.commandLine();
        limits(command);
        if (positional != null && named != null) {
            throw new ParameterException(command, "give INPUT or --input, not both");
        }
        Input input = resolve(positional != null ? positional : named, textFirst, io, command, diagnostics);
        FormatDetector.Detected detected = FormatDetector.detect(input, requested(command), delimiter(command));
        Input.Extracted extracted = input.extracted();
        if (extracted != null && extracted.withoutText() > 0) {
            diagnostics.warning("parts-without-text", extracted.withoutText() + " of " + extracted.parts()
                    + " pages have no text; scans need text recognition (OCR) first", null);
        }
        if (!detected.alternatives().isEmpty() && !textFirst) {
            diagnostics.info("format-guess", "read as " + detected.format().id() + "; it could also be "
                    + String.join(" or ", detected.alternatives().stream().map(InputFormat::id).toList())
                    + " (--input-format decides)");
        }
        return new Opened(input, detected);
    }

    private Input resolve(String value, boolean textFirst, Io io, CommandLine command, Diagnostics diagnostics) {
        if (source == Source.stdin || source == Source.auto && (value == null || value.equals("-"))) {
            if (source == Source.stdin && value != null && !value.equals("-")) {
                throw new ParameterException(command, "--source stdin takes no INPUT");
            }
            if (value == null && io.terminal()) {
                throw new ParameterException(command, "no input: give a value or a file, or pipe something in");
            }
            return Input.stdin(io.in(), charset(command), maxBytes, EXTRACTORS);
        }
        if (value == null) {
            throw new ParameterException(command, "--source " + source + " needs an INPUT");
        }
        boolean exists = isFile(value);
        if (source == Source.file || source == Source.auto && !textFirst && (exists || looksLikePath(value))) {
            return Input.file(value, charset(command), maxBytes, EXTRACTORS);
        }
        if (source == Source.auto && textFirst && exists) {
            diagnostics.info("text-not-file", "INPUT was taken as text, and a file has that name; pass --source file to read it");
        }
        return Input.text(value, maxBytes);
    }

    private static boolean isFile(String value) {
        try {
            return value.length() < 4096 && Files.exists(Path.of(value));
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /** A mistyped file name should fail as one, and not be analysed as a word. */
    private static boolean looksLikePath(String value) {
        return value.length() < 1024 && !value.contains("\n")
                && (value.matches("(?i).*\\.(?:csv|tsv|tab|json|jsonl|ndjson|ya?ml|xml|sql|ddl|txt|md|log|pdf)")
                || value.matches("(?:[A-Za-z]:[\\\\/]|\\.{1,2}[\\\\/]|/)[^<>|\"]*"));
    }

    private Character delimiter(CommandLine command) {
        if (delimiter == null) {
            return null;
        }
        String text = delimiter.equals("\\t") ? "\t" : delimiter;
        if (text.length() != 1 || text.equals("\"") || text.equals("\n") || text.equals("\r")) {
            throw new ParameterException(command, "--delimiter is one character, not a quote or a line break");
        }
        return text.charAt(0);
    }

    private Charset charset(CommandLine command) {
        try {
            return encoding == null ? null : Charset.forName(encoding);
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            throw new ParameterException(command, "unknown encoding '" + encoding + "'");
        }
    }

}
