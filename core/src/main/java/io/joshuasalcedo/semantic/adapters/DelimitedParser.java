package io.joshuasalcedo.semantic.adapters;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/** RFC 4180 rows with any one-character delimiter. Quoted cells may hold delimiters, quotes and line breaks. */
public final class DelimitedParser {

    /** @param quoted an empty quoted cell was written as an empty string on purpose */
    public record Cell(String text, boolean quoted) {}

    /** @param problem what is wrong with the row, or null */
    public record Row(List<Cell> cells, long line, String problem) {}

    private static final int MAX_CELL = 1_000_000;

    private final Reader in;
    private final char delimiter;
    private int ahead = -2;
    private long line = 1;

    public DelimitedParser(Reader in, char delimiter) {
        this.in = in instanceof BufferedReader ? in : new BufferedReader(in);
        this.delimiter = delimiter;
    }

    /** The next row that is not empty, or null at the end. */
    public Row next() throws IOException {
        while (true) {
            Row row = row();
            if (row == null || row.cells().size() > 1 || !row.cells().getFirst().text().isBlank()
                    || row.cells().getFirst().quoted()) {
                return row;
            }
        }
    }

    private int peek() throws IOException {
        if (ahead == -2) {
            ahead = in.read();
        }
        return ahead;
    }

    private int take() throws IOException {
        int c = peek();
        ahead = c < 0 ? c : -2;
        return c;
    }

    private Row row() throws IOException {
        if (peek() < 0) {
            return null;
        }
        long start = line;
        String problem = null;
        List<Cell> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        boolean inside = false;
        while (true) {
            int c = take();
            if (inside && c >= 0) {
                if (c == '"' && peek() != '"') {
                    inside = false;
                    continue;
                }
                if (c == '"') {
                    take();
                } else if (c == '\n') {
                    line++;
                }
                if (cell.length() < MAX_CELL) {
                    cell.append((char) c);
                } else {
                    problem = "a cell is over " + MAX_CELL + " characters";
                }
                continue;
            }
            if (inside) {
                problem = "a quoted cell is never closed";
            }
            if (c == '"' && !quoted && cell.toString().isBlank()) {
                cell.setLength(0);
                quoted = true;
                inside = true;
            } else if (c == delimiter || c == '\n' || c == '\r' || c < 0) {
                cells.add(new Cell(cell.toString(), quoted));
                cell.setLength(0);
                quoted = false;
                if (c != delimiter) {
                    if (c == '\r' && peek() == '\n') {
                        take();
                    }
                    line++;
                    return new Row(cells, start, problem);
                }
            } else if (quoted) {
                if (!Character.isWhitespace(c)) {
                    problem = "text after a closing quote";
                }
            } else if (cell.length() < MAX_CELL) {
                cell.append((char) c);
            } else {
                problem = "a cell is over " + MAX_CELL + " characters";
            }
        }
    }
}
