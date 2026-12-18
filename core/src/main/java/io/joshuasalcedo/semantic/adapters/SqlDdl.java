package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads CREATE TABLE, CREATE TYPE ... AS ENUM, CREATE UNIQUE INDEX and ALTER TABLE ... ADD as text. Nothing is ever
 * executed. PostgreSQL is the reference; the common parts of MySQL, SQLite and SQL Server read too. Any other
 * statement is skipped and reported.
 */
final class SqlDdl {

    private enum TokenKind { WORD, QUOTED, STRING, NUMBER, SYMBOL }

    private record Token(TokenKind kind, String text, int line) {
        boolean is(String word) {
            return kind != TokenKind.QUOTED && kind != TokenKind.STRING && text.equalsIgnoreCase(word);
        }
    }

    private static final class Table {
        final String name;
        final int line;
        final Map<String, PropertyDefinition> columns = new LinkedHashMap<>();
        final List<ConstraintDefinition> constraints = new ArrayList<>();
        final List<RelationshipDefinition> references = new ArrayList<>();

        Table(String name, int line) {
            this.name = name;
            this.line = line;
        }
    }

    private static final Set<String> TABLE_ITEMS = Set.of("constraint", "primary", "unique", "foreign", "check", "key",
            "index", "exclude", "like", "fulltext", "spatial");
    private static final Set<String> COLUMN_WORDS = Set.of("constraint", "not", "null", "primary", "unique", "default",
            "check", "references", "generated", "auto_increment", "autoincrement", "identity", "collate", "comment", "on");

    private final Diagnostics diagnostics;
    private final Map<String, Table> tables = new LinkedHashMap<>();
    private final Map<String, List<String>> enums = new HashMap<>();
    private List<Token> statement = List.of();
    private int at;

    private SqlDdl(Diagnostics diagnostics) {
        this.diagnostics = diagnostics;
    }

    static SemanticModel read(String sql, String name, Diagnostics diagnostics) {
        SqlDdl reader = new SqlDdl(diagnostics);
        for (List<Token> statement : statements(sql, diagnostics)) {
            reader.statement = statement;
            reader.at = 0;
            try {
                reader.statement();
            } catch (InputException e) {
                diagnostics.add(Diagnostic.error("malformed-sql", e.getMessage(), reader.where()));
            }
        }
        return reader.model(name);
    }

    private SemanticModel model(String name) {
        List<EntityDefinition> entities = new ArrayList<>();
        List<ConstraintDefinition> constraints = new ArrayList<>();
        List<RelationshipDefinition> relationships = new ArrayList<>();
        for (Table t : tables.values()) {
            entities.add(new EntityDefinition(entityName(t.name), t.name, null, Basis.DECLARED, List.copyOf(t.columns.values())));
            constraints.addAll(t.constraints);
            for (RelationshipDefinition r : t.references) {
                Table target = tables.get(r.to().toLowerCase(Locale.ROOT));
                List<String> to = r.toProperties();
                if (to.isEmpty() && target != null) {
                    to = target.constraints.stream().filter(c -> c.kind() == Kind.PRIMARY_KEY).findFirst()
                            .map(ConstraintDefinition::properties).orElse(List.of());
                }
                boolean required = r.fromProperties().stream().allMatch(c -> t.columns.containsKey(c.toLowerCase(Locale.ROOT))
                        && Boolean.TRUE.equals(t.columns.get(c.toLowerCase(Locale.ROOT)).required()));
                relationships.add(RelationshipDefinition.declared(r.name(), entityName(t.name), r.fromProperties(),
                        entityName(r.to()), to, required ? "one" : "zero-or-one"));
            }
        }
        return new SemanticModel(name, entities, relationships, constraints, List.of(), List.of(), Map.of(), null);
    }

    /** Two tables that would become one entity keep their own names, and validation reports the clash. */
    private static String entityName(String table) {
        return Names.entity(table);
    }

    // ---------- tokens ----------

    private static List<List<Token>> statements(String sql, Diagnostics diagnostics) {
        List<List<Token>> out = new ArrayList<>();
        List<Token> current = new ArrayList<>();
        int line = 1;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            int start = i;
            int startLine = line;
            if (c == '\n') {
                line++;
                i++;
            } else if (Character.isWhitespace(c)) {
                i++;
            } else if (sql.startsWith("--", i) || c == '#') {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (sql.startsWith("/*", i)) {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
                line += lines(sql, start, i);
            } else if (c == '\'' || c == '"' || c == '`' || c == '[' && bracketName(sql, i)) {
                char close = c == '[' ? ']' : c;
                StringBuilder text = new StringBuilder();
                boolean closed = false;
                for (i++; i < n && !closed; i++) {
                    if (sql.charAt(i) != close) {
                        text.append(sql.charAt(i));
                    } else if (i + 1 < n && sql.charAt(i + 1) == close) {
                        text.append(close);
                        i++;
                    } else {
                        closed = true;
                    }
                }
                line += lines(sql, start, i);
                if (!closed) {
                    diagnostics.add(Diagnostic.error("malformed-sql", "a quote is never closed", "line " + startLine));
                }
                current.add(new Token(c == '\'' ? TokenKind.STRING : TokenKind.QUOTED, text.toString(), startLine));
            } else if (c == '$' && sql.substring(i, Math.min(n, i + 64)).matches("(?s)\\$\\w*\\$.*")) {
                String tag = sql.substring(i, sql.indexOf('$', i + 1) + 1);
                int end = sql.indexOf(tag, i + tag.length());
                i = end < 0 ? n : end + tag.length();
                line += lines(sql, start, i);
                current.add(new Token(TokenKind.STRING, "", startLine)); // a function body: not read
            } else if (c == ';') {
                i++;
                if (!current.isEmpty()) {
                    out.add(current);
                    current = new ArrayList<>();
                }
            } else if (Character.isLetter(c) || c == '_') {
                while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_' || sql.charAt(i) == '$')) {
                    i++;
                }
                current.add(new Token(TokenKind.WORD, sql.substring(start, i), startLine));
            } else if (Character.isDigit(c)) {
                while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '.')) {
                    i++;
                }
                current.add(new Token(TokenKind.NUMBER, sql.substring(start, i), startLine));
            } else {
                String two = sql.substring(i, Math.min(n, i + 2));
                int length = Set.of("<=", ">=", "<>", "!=", "::", "||", "~*", "[]").contains(two) ? 2 : 1;
                i += length;
                current.add(new Token(TokenKind.SYMBOL, sql.substring(start, i), startLine));
            }
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    private static boolean bracketName(String sql, int i) {
        return i + 1 < sql.length() && (Character.isLetter(sql.charAt(i + 1)) || sql.charAt(i + 1) == '_');
    }

    private static int lines(String sql, int from, int to) {
        return (int) sql.substring(from, to).chars().filter(c -> c == '\n').count();
    }

    private Token peek() {
        return at < statement.size() ? statement.get(at) : new Token(TokenKind.SYMBOL, "", statement.getLast().line());
    }

    private Token next() {
        Token t = peek();
        at++;
        return t;
    }

    private boolean accept(String... words) {
        for (int i = 0; i < words.length; i++) {
            if (at + i >= statement.size() || !statement.get(at + i).is(words[i])) {
                return false;
            }
        }
        at += words.length;
        return true;
    }

    private void expect(String word) {
        if (!accept(word)) {
            throw new InputException("malformed-sql", "expected " + word);
        }
    }

    private String where() {
        return "line " + (at < statement.size() ? statement.get(at) : statement.getLast()).line();
    }

    private String identifier() {
        Token t = next();
        if (t.kind() != TokenKind.WORD && t.kind() != TokenKind.QUOTED || t.text().isEmpty()) {
            at--;
            throw new InputException("malformed-sql", "expected a name");
        }
        return t.text();
    }

    /** The last part of a name that may have a schema in front. */
    private String tableName() {
        String name = identifier();
        while (accept(".")) {
            name = identifier();
        }
        return name;
    }

    private List<String> names() {
        expect("(");
        List<String> names = new ArrayList<>();
        do {
            names.add(identifier());
            if (peek().is("(")) {
                skipParentheses(); // an index prefix length
            }
            while (accept("asc") || accept("desc")) { }
        } while (accept(","));
        expect(")");
        return names;
    }

    private String skipParentheses() {
        int start = at;
        expect("(");
        for (int depth = 1; depth > 0; ) {
            if (at >= statement.size()) {
                throw new InputException("malformed-sql", "a parenthesis is never closed");
            }
            Token t = next();
            depth += t.is("(") ? 1 : t.is(")") ? -1 : 0;
        }
        StringBuilder out = new StringBuilder();
        for (Token t : statement.subList(start + 1, at - 1)) {
            String text = t.kind() == TokenKind.STRING ? "'" + t.text().replace("'", "''") + "'"
                    : t.kind() == TokenKind.QUOTED ? '"' + t.text() + '"' : t.text();
            boolean tight = out.isEmpty() || t.is(",") || t.is(")") || t.is("(") || t.is("::") || t.is(".")
                    || out.charAt(out.length() - 1) == '(' || out.toString().endsWith("::") || out.charAt(out.length() - 1) == '.';
            out.append(tight ? "" : " ").append(text);
        }
        return out.toString();
    }

    // ---------- statements ----------

    private void statement() {
        if (accept("create")) {
            while (accept("or") || accept("replace") || accept("global") || accept("local") || accept("temp")
                    || accept("temporary") || accept("unlogged")) { }
            if (accept("table")) {
                createTable();
                return;
            }
            if (accept("type")) {
                String name = tableName();
                if (accept("as", "enum")) {
                    enums.put(name.toLowerCase(Locale.ROOT), strings());
                    return;
                }
            } else if (accept("unique", "index")) {
                uniqueIndex();
                return;
            }
        } else if (accept("alter", "table")) {
            accept("if", "exists");
            accept("only");
            alterTable(tableName());
            return;
        }
        diagnostics.info("skipped-statement", "a statement that defines no table was not read (line "
                + statement.getFirst().line() + ")");
    }

    private List<String> strings() {
        expect("(");
        List<String> values = new ArrayList<>();
        do {
            Token t = next();
            if (t.kind() != TokenKind.STRING) {
                throw new InputException("malformed-sql", "expected a quoted value");
            }
            values.add(t.text());
        } while (accept(","));
        expect(")");
        return values;
    }

    private void uniqueIndex() {
        accept("concurrently");
        accept("if", "not", "exists");
        if (!peek().is("on")) {
            identifier();
        }
        expect("on");
        accept("only");
        Table table = tables.get(tableName().toLowerCase(Locale.ROOT));
        if (accept("using")) {
            identifier();
        }
        int start = at;
        try {
            List<String> columns = names();
            if (table != null && !peek().is("where")) {
                table.constraints.add(ConstraintDefinition.key(Kind.UNIQUE, entityName(table.name), columns));
                return;
            }
        } catch (InputException e) {
            at = start;
        }
        diagnostics.info("skipped-statement", "a unique index on an expression, part of a table or an unknown table was not read (line "
                + statement.getFirst().line() + ")");
    }

    private void createTable() {
        int line = peek().line();
        accept("if", "not", "exists");
        String name = tableName();
        Table table = new Table(name, line);
        if (tables.putIfAbsent(name.toLowerCase(Locale.ROOT), table) != null) {
            throw new InputException("malformed-sql", "table " + name + " is created twice");
        }
        if (!peek().is("(")) {
            diagnostics.warning("skipped-statement", "a table made from a query has no columns to read", "line " + line);
            return;
        }
        expect("(");
        while (!accept(")")) {
            if (at >= statement.size()) {
                throw new InputException("malformed-sql", "the column list of " + name + " is never closed");
            }
            try {
                item(table);
            } catch (InputException e) {
                diagnostics.add(Diagnostic.error("malformed-sql", e.getMessage() + " in table " + name, where()));
            }
            skipToItemEnd();
            accept(",");
        }
    }

    private void skipToItemEnd() {
        while (at < statement.size() && !peek().is(",") && !peek().is(")")) {
            if (peek().is("(")) {
                skipParentheses();
            } else {
                at++;
            }
        }
    }

    private void item(Table table) {
        Token t = peek();
        boolean constraint = t.kind() == TokenKind.WORD && TABLE_ITEMS.contains(t.text().toLowerCase(Locale.ROOT))
                && !(at + 1 < statement.size() && isTypeName(statement.get(at + 1)));
        if (constraint) {
            tableConstraint(table);
        } else {
            column(table);
        }
    }

    /** {@code key text} is a column called key; {@code key (a)} is an index. */
    private static boolean isTypeName(Token t) {
        return t.kind() == TokenKind.WORD && t.text().toLowerCase(Locale.ROOT).matches(
                "(?:var|n|nvar)?char|character|text|(?:small|big|tiny|medium)?int\\d?|integer|numeric|decimal|bool(?:ean)?|date|timestamp\\w*|uuid|jsonb?|real|float\\d?|double");
    }

    private void tableConstraint(Table table) {
        String entity = entityName(table.name);
        if (accept("constraint")) {
            identifier();
        }
        if (accept("primary", "key")) {
            List<String> columns = names();
            columns.forEach(c -> require(table, c));
            table.constraints.add(ConstraintDefinition.key(Kind.PRIMARY_KEY, entity, columns));
        } else if (accept("unique")) {
            if (!accept("key")) {
                accept("index");
            }
            if (!peek().is("(")) {
                identifier();
            }
            table.constraints.add(ConstraintDefinition.key(Kind.UNIQUE, entity, names()));
        } else if (accept("foreign", "key")) {
            List<String> columns = names();
            expect("references");
            reference(table, columns);
        } else if (accept("check")) {
            check(table, skipParentheses(), null);
        } else {
            String kind = next().text().toLowerCase(Locale.ROOT);
            if (!kind.equals("key") && !kind.equals("index")) {
                diagnostics.info("skipped-constraint", "a table item that is not a key, foreign key or check was not read (line "
                        + statement.get(at - 1).line() + ")");
            }
        }
    }

    private void require(Table table, String column) {
        table.columns.computeIfPresent(column.toLowerCase(Locale.ROOT), (k, p) -> p.withRequired(true));
    }

    private void reference(Table table, List<String> columns) {
        String target = tableName();
        List<String> to = peek().is("(") ? names() : List.of();
        String first = columns.getFirst();
        String name = columns.size() == 1 && first.toLowerCase(Locale.ROOT).endsWith("_id")
                ? first.substring(0, first.length() - 3) : Names.snake(Names.singular(target));
        table.references.add(RelationshipDefinition.declared(Names.camel(name), table.name, columns, target, to, "one"));
    }

    private void alterTable(String name) {
        Table table = tables.get(name.toLowerCase(Locale.ROOT));
        if (table == null) {
            diagnostics.warning("skipped-statement", "an ALTER TABLE names a table the script does not create", where());
            return;
        }
        do {
            if (!accept("add")) {
                diagnostics.info("skipped-statement", "an ALTER TABLE action other than ADD was not read (line "
                        + statement.getFirst().line() + ")");
            } else if (TABLE_ITEMS.contains(peek().text().toLowerCase(Locale.ROOT))) {
                tableConstraint(table);
            } else {
                accept("column");
                accept("if", "not", "exists");
                column(table);
            }
            while (at < statement.size() && !peek().is(",")) {
                if (peek().is("(")) {
                    skipParentheses();
                } else {
                    at++;
                }
            }
        } while (accept(","));
    }

    private void check(Table table, String expression, String column) {
        String entity = entityName(table.name);
        var in = java.util.regex.Pattern.compile("(?is)\"?(\\w+)\"?\\s+IN\\s*\\((\\s*'(?:[^']|'')*'(?:\\s*,\\s*'(?:[^']|'')*')*)\\s*\\)")
                .matcher(expression.strip());
        if (in.matches()) {
            List<String> values = new ArrayList<>();
            var quoted = java.util.regex.Pattern.compile("'((?:[^']|'')*)'").matcher(in.group(2));
            while (quoted.find()) {
                values.add(quoted.group(1).replace("''", "'"));
            }
            table.constraints.add(new ConstraintDefinition(Kind.ENUM, entity, List.of(in.group(1)), values, null));
            return;
        }
        var bound = java.util.regex.Pattern.compile("\"?(\\w+)\"?\\s*(>=|<=)\\s*(-?\\s?\\d+(?:\\.\\d+)?)").matcher(expression.strip());
        if (bound.matches()) {
            table.constraints.add(new ConstraintDefinition(bound.group(2).equals(">=") ? Kind.MINIMUM : Kind.MAXIMUM, entity,
                    List.of(bound.group(1)), List.of(bound.group(3).replace(" ", "")), null));
            return;
        }
        table.constraints.add(new ConstraintDefinition(Kind.CHECK, entity, column == null ? List.of() : List.of(column),
                List.of(), expression));
    }

    private void column(Table table) {
        String entity = entityName(table.name);
        int line = peek().line();
        String name = identifier();
        StringBuilder type = new StringBuilder();
        List<String> arguments = new ArrayList<>();
        boolean array = false;
        while (at < statement.size() && !peek().is(",") && !peek().is(")")) {
            Token t = peek();
            if (t.kind() == TokenKind.WORD && COLUMN_WORDS.contains(t.text().toLowerCase(Locale.ROOT)) && !type.isEmpty()) {
                break;
            }
            if (t.is("(")) {
                at++;
                while (!accept(")")) {
                    if (at >= statement.size()) {
                        throw new InputException("malformed-sql", "a parenthesis is never closed");
                    }
                    Token a = next();
                    if (!a.is(",")) {
                        arguments.add(a.text());
                    }
                }
            } else if (accept("[]") || accept("[", "]")) {
                array = true;
            } else if (accept(".")) {
                type.setLength(0); // a schema in front of a type
            } else {
                type.append(type.isEmpty() ? "" : " ").append(next().text().toLowerCase(Locale.ROOT));
            }
        }
        if (type.isEmpty()) {
            throw new InputException("malformed-sql", "column " + name + " has no type");
        }
        String base = type.toString();
        List<String> choices = enums.containsKey(base) ? enums.get(base) : base.equals("enum") ? arguments : List.of();
        if (!choices.isEmpty()) {
            table.constraints.add(new ConstraintDefinition(Kind.ENUM, entity, List.of(name), List.copyOf(choices), null));
        }
        PhysicalType physical = choices.isEmpty() ? physical(base) : PhysicalType.STRING;
        if (physical == null) {
            diagnostics.warning("unknown-sql-type", "the type '" + base + "' is read as a string",
                    table.name + "." + name);
            physical = PhysicalType.STRING;
        }
        Integer first = !arguments.isEmpty() && arguments.getFirst().matches("\\d{1,9}") ? Integer.valueOf(arguments.getFirst()) : null;
        Integer second = arguments.size() > 1 && arguments.get(1).matches("\\d{1,9}") ? Integer.valueOf(arguments.get(1)) : null;
        boolean sized = physical == PhysicalType.STRING && choices.isEmpty();
        boolean number = physical == PhysicalType.DECIMAL;
        boolean required = false;
        String defaultValue = null;
        if (base.contains("serial")) {
            required = true;
        }
        while (at < statement.size() && !peek().is(",") && !peek().is(")")) {
            if (accept("not", "null")) {
                required = true;
            } else if (accept("primary", "key")) {
                required = true;
                table.constraints.add(ConstraintDefinition.key(Kind.PRIMARY_KEY, entity, List.of(name)));
            } else if (accept("unique")) {
                table.constraints.add(ConstraintDefinition.key(Kind.UNIQUE, entity, List.of(name)));
            } else if (accept("references")) {
                reference(table, List.of(name));
            } else if (accept("check")) {
                check(table, skipParentheses(), name);
            } else if (accept("default")) {
                defaultValue = defaultValue();
            } else if (accept("constraint")) {
                identifier();
            } else if (peek().is("(")) {
                skipParentheses();
            } else {
                at++;
            }
        }
        PropertyDefinition property = new PropertyDefinition(name, null, physical, null, array, required ? true : null,
                sized ? first : null, number ? first : null, number ? second : null, defaultValue, null, Basis.DECLARED);
        if (table.columns.putIfAbsent(name.toLowerCase(Locale.ROOT), property) != null) {
            diagnostics.add(Diagnostic.error("duplicate-property", "table " + table.name + " has two columns called " + name,
                    "line " + line));
        }
    }

    private String defaultValue() {
        StringBuilder out = new StringBuilder();
        while (at < statement.size() && !peek().is(",") && !peek().is(")")) {
            Token t = peek();
            if (!out.isEmpty() && t.kind() == TokenKind.WORD && COLUMN_WORDS.contains(t.text().toLowerCase(Locale.ROOT))) {
                break;
            }
            if (t.is("(")) {
                out.append('(').append(skipParentheses()).append(')');
                continue;
            }
            at++;
            out.append(t.kind() == TokenKind.STRING ? "'" + t.text().replace("'", "''") + "'" : t.text());
        }
        return out.toString();
    }

    /** Null when the type is not known. */
    private static PhysicalType physical(String type) {
        if (type.matches("(?:var|n|nvar)?char\\d?|character(?: varying)?|(?:n|ci|tiny|medium|long)?text|clob|string|name|inet|cidr|macaddr|xml|interval|citext|enum|set")) {
            return PhysicalType.STRING;
        }
        if (type.matches("(?:small|big|tiny|medium)?int\\d?(?: unsigned)?|integer(?: unsigned)?|(?:small|big)?serial\\d?|year")) {
            return PhysicalType.INTEGER;
        }
        if (type.matches("numeric|decimal|number|real|float\\d?|double(?: precision)?|money|smallmoney")) {
            return PhysicalType.DECIMAL;
        }
        if (type.matches("bool(?:ean)?|bit")) {
            return PhysicalType.BOOLEAN;
        }
        if (type.equals("date")) {
            return PhysicalType.DATE;
        }
        if (type.matches("timestamp.*|datetime.*|smalldatetime")) {
            return PhysicalType.TIMESTAMP;
        }
        if (type.matches("time(?: with(?:out)? time zone)?|timetz")) {
            return PhysicalType.TIME;
        }
        return type.matches("uuid|uniqueidentifier") ? PhysicalType.UUID
                : type.matches("jsonb?") ? PhysicalType.JSON
                : type.matches("bytea|(?:tiny|medium|long)?blob|(?:var)?binary|image") ? PhysicalType.BINARY : null;
    }
}
