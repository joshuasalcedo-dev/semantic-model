package io.joshuasalcedo.semantic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.joshuasalcedo.semantic.shell.Shell;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.terminal.impl.ExternalTerminal;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/** Milestone 08, the interactive half, on a terminal in memory. packaging/shell_*.py use real ones. */
class ShellTest {

    private record Session(int exit, String screen) {}

    private static Session type(String keys) {
        return Assertions.assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            ByteArrayOutputStream screen = new ByteArrayOutputStream();
            PipedInputStream in = new PipedInputStream(1 << 16);
            try (PipedOutputStream keyboard = new PipedOutputStream(in);
                    Terminal terminal = new ExternalTerminal("test", "xterm", in, screen, StandardCharsets.UTF_8)) {
                terminal.setSize(new Size(200, 50));
                keyboard.write(keys.getBytes(StandardCharsets.UTF_8));
                keyboard.close();
                int exit = Shell.run(terminal);
                return new Session(exit, screen.toString(StandardCharsets.UTF_8));
            }
        });
    }

    /** What is on screen without colours and cursor moves. */
    private static String plain(String screen) {
        return screen.replaceAll("\u001b\\[[0-9;?]*[a-zA-Z]|\u001b[=>]", "");
    }

    @Test
    void runsTheSameCommandsAndLeaves() throws IOException {
        Session s = type("identify \"149.99 USD\"\nsemantic parse \"2.5 kg\"\nexit\n");
        assertEquals(0, s.exit());
        assertTrue(plain(s.screen()).contains(Cli.run("identify", "149.99 USD").out().strip()), plain(s.screen()));
        assertTrue(plain(s.screen()).contains("\"operation\":\"parse\""));
    }

    @Test
    void endOfInputLeavesCleanly() {
        assertEquals(0, type("").exit());
        assertEquals(0, type("\u0004").exit());
        assertEquals(0, type("identify x").exit());
    }

    @Test
    void anOpenQuoteContinuesOnTheNextLine() {
        String screen = plain(type("detect \"first INV-123\nsecond INV-456\"\nexit\n").screen());
        assertTrue(screen.contains("\"business-id\":2"), screen);
    }

    @Test
    void completesCommandsAndOptions() {
        assertTrue(plain(type("ident\t \"42\"\nexit\n").screen()).contains("\"operation\":\"identify\""));
        assertTrue(plain(type("schemaorg desc\t Invoice\nexit\n").screen()).contains("\"operation\":\"schemaorg describe\""));
    }

    @Test
    void errorsDoNotEndTheSession() {
        String screen = plain(type("nonsense\nprofile missing.csv\ncolumns\nshell\nidentify 42\nexit\n").screen());
        assertTrue(screen.contains("(exit 2)") && screen.contains("(exit 3)") && screen.contains("this is the shell"));
        assertTrue(screen.contains("\"operation\":\"identify\""));
    }

    @Test
    void highlightsCommands() {
        assertTrue(type("identify 42\nexit\n").screen().contains("\u001b[32m"));
    }

    @Test
    void historyKeepsCommandsButNothingSensitive() {
        String up = "\u0010"; // Ctrl+P, the same in every terminal mode
        assertTrue(plain(type("identify 42\n" + up + "\nexit\n").screen()).split("\"operation\":\"identify\"", -1).length == 3);
        String screen = plain(type("identify 42\nidentify jane@example.com\n" + up + "\nexit\n").screen());
        assertEquals(2, screen.split("\"type\":null", -1).length - 1, screen);
    }

    @Test
    void neverStartsWithoutATerminal() {
        Cli run = Cli.run("shell");
        assertEquals(2, run.exit());
        assertFalse(run.err().isBlank());
        assertEquals("", run.out());
    }
}
