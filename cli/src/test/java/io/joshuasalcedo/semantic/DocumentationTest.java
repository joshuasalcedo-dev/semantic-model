package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.joshuasalcedo.semantic.adapters.InputFormat;
import io.joshuasalcedo.semantic.cli.Io;
import io.joshuasalcedo.semantic.cli.SemanticCli;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import picocli.CommandLine;

/** What the README and the manifest say is so. */
class DocumentationTest {

    @Test
    void everyReadmeExampleWorks() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("README.md")).stream().filter(l -> l.startsWith("semantic ")).toList();
        assertTrue(lines.size() >= 30);
        for (String line : lines) {
            Cli run = Cli.run(arguments(line));
            assertEquals(0, run.exit(), line + "\n" + run.err());
        }
    }

    private static String[] arguments(String line) {
        List<String> args = new ArrayList<>();
        var m = Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(line.substring("semantic ".length()));
        while (m.find()) {
            args.add(m.group(1) != null ? m.group(1) : m.group(2));
        }
        return args.toArray(String[]::new);
    }

    /** An AI tool types what it reads there, so an option that is gone would fail for every user of it. */
    @Test
    void theCommandsForAiToolsExist() throws IOException {
        List<Path> files = new ArrayList<>(List.of(Path.of("skills/semantic/SKILL.md")));
        try (Stream<Path> agents = Files.list(Path.of("agents"))) {
            files.addAll(agents.sorted().toList());
        }
        Pattern command = Pattern.compile("^\\s*(semantic \\S.*)$|`(semantic [^`]+)`", Pattern.MULTILINE);
        for (Path file : files) {
            var m = command.matcher(Files.readString(file));
            int found = 0;
            while (m.find()) {
                String line = m.group(1) != null ? m.group(1) : m.group(2);
                if (line.contains("COMMAND") || line.contains("--version")) {
                    continue;
                }
                found++;
                SemanticCli.commandLine(new Io(null, System.out, System.err, false, false)).parseArgs(arguments(line));
            }
            assertTrue(found > 0, "no commands in " + file);
        }
    }

    @Test
    void theManifestMatchesTheTool() throws IOException {
        Map<?, ?> manifest = (Map<?, ?>) new Load(LoadSettings.builder().build()).loadFromString(Files.readString(Path.of("tool.yaml")));
        assertEquals(Cli.run("--version").out().strip(), "semantic " + manifest.get("version"));
        assertTrue(Files.readString(Path.of(".claude-plugin/plugin.json")).contains("\"version\": \"" + manifest.get("version") + "\""));
        assertEquals(InputFormat.ids(), ((Map<?, ?>) manifest.get("input")).get("formats"));
        List<String> operations = new ArrayList<>();
        leaves(SemanticCli.commandLine(new Io(null, System.out, System.err, false, false)), "", operations);
        assertEquals(operations.stream().sorted().toList(), ((List<?>) manifest.get("operations")).stream().map(String::valueOf).sorted().toList());
    }

    /** {@code infer} works alone and has subcommands; the groups only have subcommands. */
    private static void leaves(CommandLine command, String path, List<String> out) {
        command.getSubcommands().values().stream().distinct().forEach(c -> {
            String name = (path + " " + c.getCommandName()).strip();
            if (!List.of("shell", "schemaorg", "generate", "validate").contains(name)) {
                out.add(name);
            }
            leaves(c, name, out);
        });
    }
}
