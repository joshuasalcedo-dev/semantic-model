package io.joshuasalcedo.semantic.cli;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;

@Command(name = "semantic", description = "Discover, describe, validate and generate structured models from existing information."
        + " Offline: it reads input, writes one result and exits.",
        versionProvider = SemanticCommand.Version.class,
        subcommands = {ValueCommands.Identify.class, ValueCommands.Detect.class, ValueCommands.Scan.class, ValueCommands.Parse.class,
                DiscoveryCommands.Discover.class, DiscoveryCommands.ListCollections.class, DiscoveryCommands.Profile.class, CheckCommand.class, DiscoveryCommands.Columns.class,
                DiscoveryCommands.Patterns.class, DiscoveryCommands.Variables.class, InferCommands.Infer.class,
                SchemaOrgCommands.class, GenerateCommands.class, ValidateCommands.class, CompareCommand.class, ShellCommand.class},
        footer = {"", "Exit codes: 0 done, 1 done and the answer is no, 2 wrong usage, 3 unusable input, 4 output not written, 70 defect.",
                "Results go to stdout, diagnostics to stderr. Try: semantic infer --help"})
public final class SemanticCommand implements Runnable {

    /** Reads the version the build wrote. */
    static final class Version implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() {
            return new String[]{"semantic " + version()};
        }
    }

    static String version() {
        try (InputStream in = SemanticCommand.class.getResourceAsStream("/io/joshuasalcedo/semantic/version.properties")) {
            Properties p = new Properties();
            p.load(in);
            return p.getProperty("version");
        } catch (IOException e) {
            throw new IllegalStateException("the build left out the version", e);
        }
    }

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help.")
    boolean help;

    @Option(names = {"-V", "--version"}, versionHelp = true, description = "Show the version.")
    boolean version;

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    private final Io io;

    SemanticCommand(Io io) {
        this.io = io;
    }

    Io io() {
        return io;
    }

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "name a command");
    }
}
