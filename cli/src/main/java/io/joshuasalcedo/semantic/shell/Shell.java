package io.joshuasalcedo.semantic.shell;

import io.joshuasalcedo.semantic.cli.Io;
import io.joshuasalcedo.semantic.cli.SemanticCli;
import io.joshuasalcedo.semantic.detection.Recognizer;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.jline.reader.Candidate;
import org.jline.reader.Completer;
import org.jline.reader.EndOfFileException;
import org.jline.reader.Highlighter;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.ParsedLine;
import org.jline.reader.UserInterruptException;
import org.jline.reader.impl.DefaultParser;
import org.jline.reader.impl.history.DefaultHistory;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.AttributedString;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.AttributedStyle;
import picocli.CommandLine;

/** Reads command lines and hands them to the same entry point the executable uses. The only class that knows JLine. */
public final class Shell {

    private static final Set<String> LEAVE = Set.of("exit", "quit");

    private Shell() {}

    public static int start() {
        try (Terminal terminal = TerminalBuilder.builder().system(true).dumb(false).encoding(StandardCharsets.UTF_8).build()) {
            return run(terminal);
        } catch (IOException | IllegalStateException e) {
            System.err.println("error [terminal] this terminal cannot run the shell: " + e.getMessage());
            return 70;
        }
    }

    /** Until exit, the end of input, or Ctrl+C on an empty line. */
    public static int run(Terminal terminal) {
        PrintStream out = new PrintStream(terminal.output(), true, StandardCharsets.UTF_8);
        // a command in the shell has no pipe to read, and must not eat the next line typed
        Io io = new Io(InputStream.nullInputStream(), out, out, true, true);
        CommandLine commands = SemanticCli.commandLine(io);
        DefaultParser parser = new DefaultParser();
        parser.setEofOnUnclosedQuote(true); // an open quote continues on the next line
        parser.setEscapeChars(null); // Windows paths have backslashes
        LineReader reader = LineReaderBuilder.builder().terminal(terminal).appName("semantic").parser(parser)
                .completer(completer(commands)).highlighter(new Colours(commands)).history(new PrivateHistory())
                .variable(LineReader.SECONDARY_PROMPT_PATTERN, "... ")
                .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true).build();
        out.println("semantic shell. help lists the commands, exit leaves. Nothing is saved.");
        while (true) {
            String line;
            try {
                line = reader.readLine("semantic> ");
            } catch (UserInterruptException e) {
                if (e.getPartialLine().isBlank()) {
                    return 0;
                }
                continue;
            } catch (EndOfFileException e) {
                return 0;
            }
            List<String> words = reader.getParsedLine().words().stream().filter(w -> !w.isEmpty()).toList();
            if (line.isBlank() || words.isEmpty()) {
                continue;
            }
            if (LEAVE.contains(words.getFirst())) {
                return 0;
            }
            execute(words, io);
        }
    }

    private static void execute(List<String> words, Io io) {
        List<String> args = new ArrayList<>(words.getFirst().equals("semantic") ? words.subList(1, words.size()) : words);
        if (!args.isEmpty() && args.getFirst().equals("help")) {
            args.removeFirst();
            args.add("--help");
        }
        if (!args.isEmpty() && args.getFirst().equals("shell")) {
            io.err().println("this is the shell");
            return;
        }
        int exit = SemanticCli.run(args.toArray(String[]::new), io);
        if (exit > 1) {
            io.err().println("(exit " + exit + ")");
        }
    }

    static Completer completer(CommandLine commands) {
        return (LineReader reader, ParsedLine line, List<Candidate> candidates) -> {
            List<String> before = line.words().subList(0, line.wordIndex());
            CommandLine at = commands;
            for (String word : before) {
                at = at.getSubcommands().getOrDefault(word, at);
            }
            var spec = at.getCommandSpec();
            var open = before.isEmpty() ? null : spec.findOption(before.getLast());
            if (open != null && open.arity().max() > 0) {
                if (open.completionCandidates() != null) {
                    open.completionCandidates().forEach(c -> candidates.add(new Candidate(c)));
                }
                return;
            }
            if (line.word().startsWith("-")) {
                spec.options().forEach(o -> candidates.add(new Candidate(o.longestName())));
                return;
            }
            spec.subcommands().keySet().forEach(c -> candidates.add(new Candidate(c)));
            if (before.isEmpty()) {
                List.of("help", "exit").forEach(c -> candidates.add(new Candidate(c)));
            }
            if (!spec.positionalParameters().isEmpty()) {
                files(line.word().substring(0, line.wordCursor()), candidates);
            }
        };
    }

    /** Files in the folder typed so far. */
    private static void files(String typed, List<Candidate> candidates) {
        int cut = Math.max(typed.lastIndexOf('/'), typed.lastIndexOf('\\')) + 1;
        String folder = typed.substring(0, cut);
        try (var entries = Files.list(Path.of(folder.isEmpty() ? "." : folder))) {
            entries.limit(500).forEach(e -> {
                boolean directory = Files.isDirectory(e);
                String name = e.getFileName().toString();
                candidates.add(new Candidate(folder + name + (directory ? "/" : ""), name, null, null, null, null, !directory));
            });
        } catch (IOException | InvalidPathException e) {
            // nothing to offer
        }
    }

    /** Commands green, options cyan, a first word that is no command red. */
    private record Colours(CommandLine commands) implements Highlighter {
        private static final Pattern WORD = Pattern.compile("\\S+|\\s+");

        @Override
        public AttributedString highlight(LineReader reader, String buffer) {
            AttributedStringBuilder out = new AttributedStringBuilder();
            CommandLine at = commands;
            boolean first = true;
            var m = WORD.matcher(buffer);
            while (m.find()) {
                String word = m.group();
                CommandLine next = at.getSubcommands().get(word);
                AttributedStyle style = AttributedStyle.DEFAULT;
                if (next != null) {
                    style = style.foreground(AttributedStyle.GREEN);
                    at = next;
                } else if (word.startsWith("-")) {
                    style = style.foreground(AttributedStyle.CYAN);
                } else if (first && !word.isBlank() && !LEAVE.contains(word) && !Set.of("help", "semantic").contains(word)) {
                    style = style.foreground(AttributedStyle.RED);
                }
                out.styled(style, word);
                first &= word.isBlank() || word.equals("semantic");
            }
            return out.toAttributedString();
        }
    }

    /** In memory only, and a line holding something sensitive is not kept even there. */
    static final class PrivateHistory extends DefaultHistory {
        @Override
        public void add(java.time.Instant time, String line) {
            if (Recognizer.scan(line).stream().noneMatch(m -> m.type().sensitive())) {
                super.add(time, line);
            }
        }
    }
}
