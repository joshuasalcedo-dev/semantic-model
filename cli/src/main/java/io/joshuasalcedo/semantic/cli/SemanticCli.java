package io.joshuasalcedo.semantic.cli;

import io.joshuasalcedo.semantic.adapters.InputException;
import java.io.PrintWriter;
import picocli.CommandLine;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.ParseResult;

/** Runs one command line. The executable, the shell and the tests all come through here. */
public final class SemanticCli {

    private SemanticCli() {}

    public static CommandLine commandLine(Io io) {
        CommandLine command = new CommandLine(new SemanticCommand(io));
        command.setOut(new PrintWriter(io.out(), true));
        command.setErr(new PrintWriter(io.err(), true));
        command.setCaseInsensitiveEnumValuesAllowed(true);
        command.setAllowSubcommandsAsOptionParameters(true); // --input entity
        command.setUsageHelpWidth(110);
        command.setColorScheme(CommandLine.Help.defaultColorScheme(io.color() ? CommandLine.Help.Ansi.ON : CommandLine.Help.Ansi.OFF));
        command.setParameterExceptionHandler((e, args) -> usage(e));
        command.setExecutionExceptionHandler(SemanticCli::failure);
        return command;
    }

    public static int run(String[] args, Io io) {
        return commandLine(io).execute(args);
    }

    private static int usage(ParameterException e) {
        CommandLine command = e.getCommandLine();
        command.getErr().println("error [usage] " + e.getMessage());
        CommandLine.UnmatchedArgumentException.printSuggestions(e, command.getErr());
        command.getErr().println("Try: " + command.getCommandSpec().qualifiedName(" ") + " --help");
        return Exit.USAGE;
    }

    private static int failure(Exception e, CommandLine command, ParseResult result) {
        PrintWriter err = command.getErr();
        switch (e) {
            case ParameterException p -> {
                return usage(p);
            }
            case InputException i -> {
                err.println("error [" + i.code() + "] " + i.getMessage());
                return Exit.INPUT;
            }
            case Renderer.WriteException w -> {
                err.println("error [output] " + w.getMessage());
                return Exit.OUTPUT;
            }
            default -> {
                // the message could quote the input, so only where it happened is shown
                err.println("error [internal] " + e.getClass().getSimpleName()
                        + (e.getStackTrace().length == 0 ? "" : " at " + e.getStackTrace()[0])
                        + "; this is a defect in semantic " + SemanticCommand.version());
                return Exit.INTERNAL;
            }
        }
    }
}
