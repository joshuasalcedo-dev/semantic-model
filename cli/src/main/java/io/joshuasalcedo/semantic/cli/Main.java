package io.joshuasalcedo.semantic.cli;

import java.io.BufferedOutputStream;
import java.io.Console;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

public final class Main {

    private Main() {}

    public static void main(String[] args) {
        // UTF-8 everywhere, whatever the console's code page: the output is a contract
        PrintStream out = new PrintStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out), 1 << 16), false,
                StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        Console console = System.console();
        boolean terminal = console != null && console.isTerminal();
        int exit;
        try {
            exit = SemanticCli.run(WindowsArguments.restore(args), new Io(System.in, out, err, terminal, terminal));
        } catch (OutOfMemoryError | StackOverflowError e) {
            err.println("error [resources] ran out of " + (e instanceof OutOfMemoryError ? "memory" : "stack")
                    + "; lower --max-records or --max-bytes, or use --sample");
            exit = Exit.INPUT;
        }
        out.flush();
        System.exit(exit);
    }
}
