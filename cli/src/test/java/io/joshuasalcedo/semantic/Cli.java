package io.joshuasalcedo.semantic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.joshuasalcedo.semantic.cli.Io;
import io.joshuasalcedo.semantic.cli.SemanticCli;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Runs a command line the way the executable does, with its own streams. */
record Cli(int exit, String out, String err) {

    static Cli run(String... args) {
        return piped("", args);
    }

    static Cli piped(String stdin, String... args) {
        return piped(stdin.getBytes(StandardCharsets.UTF_8), args);
    }

    static Cli piped(byte[] stdin, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = SemanticCli.run(args, new Io(new ByteArrayInputStream(stdin),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8), false, false));
        return new Cli(exit, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    static String fixture(String name) {
        return Path.of("fixtures", name).toString();
    }

    JsonNode json() {
        try {
            return new ObjectMapper().readTree(out);
        } catch (IOException e) {
            throw new AssertionError("not JSON: " + out + err, e);
        }
    }

    JsonNode result() {
        return json().get("result");
    }

    /** The item of a list in the result whose field has this value. */
    JsonNode item(String list, String field, String value) {
        return result().get(list).valueStream().filter(i -> i.path(field).asText().equals(value)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + field + "=" + value + " in " + result().get(list)));
    }

    boolean diagnosed(String code) {
        return json().get("diagnostics").valueStream().anyMatch(d -> d.get("code").asText().equals(code));
    }
}
