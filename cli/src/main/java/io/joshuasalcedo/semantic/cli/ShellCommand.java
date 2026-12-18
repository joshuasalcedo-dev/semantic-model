package io.joshuasalcedo.semantic.cli;

import io.joshuasalcedo.semantic.shell.Shell;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;

@Command(name = "shell", description = "Start an interactive shell with the same commands, completion and history in memory.",
        footer = {"", "Leave it with exit, or Ctrl+D."})
final class ShellCommand implements java.util.concurrent.Callable<Integer> {

    @CommandLine.Spec
    CommandLine.Model.CommandSpec spec;

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help.")
    boolean help;

    @Override
    public Integer call() {
        if (!((SemanticCommand) spec.root().userObject()).io().terminal()) {
            throw new ParameterException(spec.commandLine(),
                    "the shell needs a terminal on both stdin and stdout; run the command directly instead");
        }
        return Shell.start();
    }
}
