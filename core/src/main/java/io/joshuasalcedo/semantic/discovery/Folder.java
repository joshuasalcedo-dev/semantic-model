package io.joshuasalcedo.semantic.discovery;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.FormatDetector;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.adapters.Ordered;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.ports.Extractors;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Reads a folder as one input. Files whose records have the same fields are one collection, whatever the files are
 * called: a folder of daily exports is one list that somebody cut into days. Files are read on virtual threads and
 * profiled in the order of their paths.
 */
public final class Folder {

    private static final int MAX_FILES = 100_000;
    /** Files up to this size are read ahead, several at once. A larger one is read when it is its turn, record by record. */
    private static final long AHEAD = 64L * 1024 * 1024;
    /** Records that show which fields a file has. */
    private static final int SHOWN = 1_000;
    private static final double ALIKE = 0.8;

    /** @param formats files read, by format; @param skipped files left out, by reason */
    public record Result(Discovery.Result discovery, int files, Map<String, Integer> formats, Map<String, Integer> skipped, long bytes) {}

    private record Entry(String collection, Datum record, long line) {}

    private record Read(Path file, String format, List<Entry> entries, List<Diagnostic> diagnostics, String skipped, long bytes, boolean cut) {
        static Read later(Path file) {
            return new Read(file, null, null, null, null, 0, false);
        }
    }

    private static final class Group {
        private final Set<String> fields;
        private final String name;

        Group(Set<String> fields, String name) {
            this.fields = fields;
            this.name = name;
        }
    }

    private final Path folder;
    private final Diagnostics diagnostics;
    private final Collector collector;
    private final List<Group> groups = new ArrayList<>();
    private final Map<String, Integer> formats = new TreeMap<>();
    private final Map<String, Integer> skipped = new TreeMap<>();
    private long bytes;
    private boolean cut;
    private boolean more = true;

    private Folder(Path folder, Readers.Options options, Discovery.Sample sample, Diagnostics diagnostics,
                   Observer observer) {
        this.folder = folder;
        this.diagnostics = diagnostics;
        this.collector = new Collector(options.limits(), sample, true, observer);
    }

    public static Result run(Path folder, Charset charset, InputFormat format, Character delimiter, Readers.Options options,
                             Discovery.Sample sample, Diagnostics diagnostics) {
        return run(folder, charset, format, delimiter, options, sample, diagnostics, Extractors.NONE);
    }

    /** @param extractors used only when {@code format} is given: a folder is read for its records, and plain text has none */
    public static Result run(Path folder, Charset charset, InputFormat format, Character delimiter, Readers.Options options,
                             Discovery.Sample sample, Diagnostics diagnostics, Extractors extractors) {
        return run(folder, charset, format, delimiter, options, sample, diagnostics, extractors, Observer.NONE);
    }

    /** @param observer sees every record that is profiled, with the file it is from */
    public static Result run(Path folder, Charset charset, InputFormat format, Character delimiter, Readers.Options options,
                             Discovery.Sample sample, Diagnostics diagnostics, Extractors extractors, Observer observer) {
        Extractors used = format == null ? Extractors.NONE : extractors;
        Folder run = new Folder(folder, options, sample, diagnostics, observer);
        List<Path> files = files(folder);
        try (Ordered<Path, Read> readers = new Ordered<>(
                f -> size(f) > AHEAD ? Read.later(f) : read(f, charset, format, delimiter, options, used, null),
                r -> run.take(r.entries() != null ? r : read(r.file(), charset, format, delimiter, options, used, run)))) {
            for (Path file : files) {
                if (!run.more) {
                    break;
                }
                readers.add(file);
            }
            readers.finish();
        }
        Discovery.Result result = run.collector.finish(run.cut, diagnostics);
        run.skipped.forEach((reason, n) -> diagnostics.warning("skipped-files", n + " files were not read: " + reason, null));
        return new Result(result, files.size() - run.skipped.values().stream().mapToInt(i -> i).sum(), run.formats, run.skipped, run.bytes);
    }

    private static List<Path> files(Path folder) {
        try (Stream<Path> all = Files.walk(folder)) { // links are not followed
            List<Path> files = all.filter(Files::isRegularFile).filter(f -> !hidden(folder.relativize(f))).limit(MAX_FILES + 1L).sorted().toList();
            if (files.size() > MAX_FILES) {
                throw new InputException("too-many-files", "the folder has over " + MAX_FILES + " files");
            }
            return files;
        } catch (IOException | java.io.UncheckedIOException e) {
            throw new InputException("unreadable", "cannot list the folder");
        }
    }

    private static boolean hidden(Path relative) {
        for (Path part : relative) {
            if (part.toString().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 0; // reading it says what is wrong
        }
    }

    /** @param run takes the records as they are read, or null to have them in the result */
    private static Read read(Path file, Charset charset, InputFormat format, Character delimiter, Readers.Options options,
                             Extractors extractors, Folder run) {
        Diagnostics own = new Diagnostics();
        List<Entry> entries = new ArrayList<>();
        boolean[] given = new boolean[1];
        try (Input input = Input.file(file.toString(), charset, options.limits().maxBytes(), extractors)) {
            var detected = FormatDetector.detect(input, format, delimiter);
            if (detected.format().isSchema() || detected.format() == InputFormat.TEXT && format == null) {
                return new Read(file, null, entries, List.of(), detected.format().isSchema() ? "they describe a structure and hold no records"
                        : "plain text, with no records", 0, false);
            }
            Readers.read(input, detected, options, own, (collection, record, line) -> {
                entries.add(new Entry(collection, record, line));
                if (run == null) {
                    return entries.size() < options.limits().maxRecords();
                }
                if (entries.size() >= SHOWN) {
                    run.records(file, entries);
                    given[0] = true;
                    entries.clear();
                }
                return run.more;
            });
            return new Read(file, detected.format().id(), entries, own.all(), null, input.bytesRead(), input.truncated() || own.count("recovered") > 0);
        } catch (InputException e) {
            if (run != null && given[0]) { // what came before is profiled already
                own.warning("unfinished", "reading stopped here: " + e.getMessage(), null);
                return new Read(file, "unfinished", List.of(), own.all(), null, 0, true);
            }
            return new Read(file, null, entries, List.of(), switch (e.code()) {
                case "unsupported" -> "not text (PDF, images, archives and the like)";
                case "no-collection" -> "no list at --collection";
                default -> e.code();
            }, 0, false);
        }
    }

    private void take(Read file) {
        if (file.skipped() != null) {
            skipped.merge(file.skipped(), 1, Integer::sum);
            return;
        }
        formats.merge(file.format(), 1, Integer::sum);
        bytes += file.bytes();
        cut |= file.cut();
        String path = path(file.file());
        for (Diagnostic d : file.diagnostics()) {
            if (d.severity() != Diagnostic.Severity.INFO) {
                diagnostics.add(new Diagnostic(d.severity(), d.code(), d.message(), d.location() == null ? path : path + ", " + d.location()));
            }
        }
        records(file.file(), file.entries());
    }

    private String path(Path file) {
        return folder.relativize(file).toString().replace('\\', '/');
    }

    private void records(Path file, List<Entry> entries) {
        collector.file(path(file));
        Map<String, Set<String>> fields = new LinkedHashMap<>();
        entries.stream().limit(SHOWN).forEach(e -> fields.computeIfAbsent(String.valueOf(e.collection()), k -> new LinkedHashSet<>())
                .addAll(((Datum.Obj) e.record()).fields().keySet()));
        Map<String, String> names = new LinkedHashMap<>();
        for (Entry e : entries) {
            if (!more) {
                return;
            }
            String name = names.computeIfAbsent(String.valueOf(e.collection()), k -> group(fields.getOrDefault(k, Set.of()), e.collection(), file));
            more = collector.accept(name, e.record(), e.line());
        }
    }

    private String group(Set<String> fields, String collection, Path file) {
        for (Group g : groups) {
            Set<String> shared = new HashSet<>(g.fields);
            shared.retainAll(fields);
            if (shared.size() >= ALIKE * Math.max(g.fields.size(), fields.size())) {
                return g.name;
            }
        }
        String wanted = collection != null ? collection : stem(file);
        String name = wanted;
        for (int i = 2; taken(name); i++) {
            name = wanted + "_" + i;
        }
        groups.add(new Group(fields, name));
        return name;
    }

    private boolean taken(String name) {
        return groups.stream().anyMatch(g -> g.name.equals(name));
    }

    /** {@code orders-2026-01.csv} is about orders; {@code 2026-01-31.csv} is about whatever its folder is. */
    private static String stem(Path file) {
        String name = file.getFileName().toString();
        name = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
        name = name.replaceAll("[\\d_ ()-]+$|^[\\d_ ()-]+", "");
        Path parent = file.toAbsolutePath().normalize().getParent();
        return !name.isEmpty() ? name : parent.getFileName() == null ? "records" : parent.getFileName().toString();
    }
}
