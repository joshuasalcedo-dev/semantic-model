package io.joshuasalcedo.semantic.cli;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;

/**
 * Windows hands the Java launcher its arguments in the ANSI code page, so ₱ arrives as a question mark and
 * ń as a plain n, with nothing to tell that it happened. This always reads the command line again as Unicode. Anything unexpected leaves the arguments as they came.
 */
final class WindowsArguments {

    private WindowsArguments() {}

    static String[] restore(String[] args) {
        if (!System.getProperty("os.name").startsWith("Windows") || args.length == 0) {
            return args;
        }
        try {
            String[] all = commandLine();
            return merge(args, all);
        } catch (Throwable e) {
            return args; // no native access here: what Java was given is the best there is
        }
    }

    /** The program's own arguments are the last ones; options of the Java launcher come before them. */
    static String[] merge(String[] args, String[] all) {
        int skip = all.length - args.length;
        if (skip < 1) {
            return args;
        }
        String[] out = new String[args.length];
        for (int i = 0; i < args.length; i++) {
            String unicode = all[skip + i];
            boolean ascii = unicode.chars().allMatch(c -> c < 0x80);
            boolean same = ascii ? unicode.equals(args[i]) : unicode.length() == args[i].length();
            if (!same) {
                return args; // the launcher expanded a wildcard or an argument file
            }
            out[i] = unicode;
        }
        return out;
    }

    private static String[] commandLine() throws Throwable {
        Linker linker = Linker.nativeLinker();
        try (Arena arena = Arena.ofConfined()) {
            SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32", arena);
            SymbolLookup shell = SymbolLookup.libraryLookup("shell32", arena);
            MethodHandle getCommandLine = linker.downcallHandle(kernel.findOrThrow("GetCommandLineW"),
                    FunctionDescriptor.of(ValueLayout.ADDRESS));
            MethodHandle split = linker.downcallHandle(shell.findOrThrow("CommandLineToArgvW"),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MemorySegment count = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment line = (MemorySegment) getCommandLine.invokeExact();
            MemorySegment list = (MemorySegment) split.invokeExact(line, count);
            String[] out = new String[count.get(ValueLayout.JAVA_INT, 0)];
            MemorySegment pointers = list.reinterpret(out.length * ValueLayout.ADDRESS.byteSize());
            for (int i = 0; i < out.length; i++) {
                out[i] = pointers.getAtIndex(ValueLayout.ADDRESS, i).reinterpret(Long.MAX_VALUE)
                        .getString(0, StandardCharsets.UTF_16LE);
            }
            return out; // the list is freed with the process, which is about to end
        }
    }
}
