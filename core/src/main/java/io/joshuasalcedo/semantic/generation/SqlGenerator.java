package io.joshuasalcedo.semantic.generation;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A PostgreSQL schema proposal. It is not a migration: it knows nothing of an existing database. Declared rules become
 * constraints; suggestions stay comments.
 */
public final class SqlGenerator extends Generator {

    private static final Set<String> RESERVED = Set.of(("all analyse analyze and any array as asc asymmetric authorization "
            + "binary both case cast check collate collation column concurrently constraint create cross current_catalog "
            + "current_date current_role current_schema current_time current_timestamp current_user default deferrable desc "
            + "distinct do else end except false fetch for foreign freeze from full grant group having ilike in initially "
            + "inner intersect into is isnull join lateral leading left like limit localtime localtimestamp natural not "
            + "notnull null offset on only or order outer overlaps placing primary references returning right select "
            + "session_user similar some symmetric table tablesample then to trailing true union unique user using variadic "
            + "verbose when where window with").split(" "));
    private static final Pattern SAFE_DEFAULT = Pattern.compile("(?i)'(?:[^']|'')*'(?:::[a-z_ ]+(?:\\(\\d+\\))?)?|-?\\d+(?:\\.\\d+)?"
            + "|true|false|null|current_(?:date|time|timestamp)|localtimestamp|(?:now|gen_random_uuid|uuid_generate_v4)\\(\\)"
            + "|nextval\\('[\\w.\"]+'(?:::regclass)?\\)");

    private final boolean surrogateKeys;
    private final Map<String, String> tables = new LinkedHashMap<>();
    /** Entity to its key columns as quoted names with their types. */
    private final Map<String, Map<String, String>> keys = new LinkedHashMap<>();
    private final List<String> foreignKeys = new ArrayList<>();

    private SqlGenerator(SemanticModel model, boolean surrogateKeys, List<String> assumptions) {
        super(model, assumptions);
        this.surrogateKeys = surrogateKeys;
    }

    public static Artifact generate(SemanticModel model, boolean surrogateKeys, List<String> assumptions) {
        return new SqlGenerator(model, surrogateKeys, assumptions).run();
    }

    private Artifact run() {
        Map<String, String> scope = scope();
        for (EntityDefinition e : model.entities()) {
            String table = e.basis() == Basis.DECLARED && e.source() != null ? e.source() : plural(Names.snake(e.name()));
            claim(scope, table, e.name(), e.name());
            tables.put(e.name(), quote(table, e.name()));
        }
        for (EntityDefinition e : model.entities()) {
            Map<String, String> key = new LinkedHashMap<>();
            for (String name : model.primaryKey(e.name())) {
                e.property(name).ifPresent(p -> key.put(column(p), type(p)));
            }
            if (key.isEmpty() && surrogateKeys) {
                key.put("id", "BIGINT");
            }
            keys.put(e.name(), key);
        }
        StringBuilder sql = new StringBuilder("-- Schema proposal for PostgreSQL, for review. Not a migration.\n");
        for (EntityDefinition e : model.entities()) {
            table(e, sql);
        }
        for (RelationshipDefinition r : model.relationships()) {
            if (r.kind() == RelationshipDefinition.Kind.REFERENCE && r.basis() == Basis.DECLARED && exists(r)) {
                reference(r);
            }
        }
        foreignKeys.forEach(sql::append);
        if (model.entities().stream().flatMap(e -> e.properties().stream()).anyMatch(p -> p.type() == PhysicalType.TIMESTAMP)) {
            assumptions.add("timestamps are stored with a time zone; one written without a zone is read in the session's");
        }
        return new Artifact("sql", "postgresql", sql.toString(), assumptions, problems);
    }

    private static String plural(String snake) {
        int cut = snake.lastIndexOf('_') + 1;
        return snake.substring(0, cut) + Names.plural(snake.substring(cut));
    }

    private static String column(PropertyDefinition p) {
        String name = p.basis() == Basis.DECLARED && Names.isIdentifier(p.name()) && p.name().equals(p.name().toLowerCase(java.util.Locale.ROOT))
                ? p.name() : Names.snake(p.name());
        return quoted(name.isEmpty() ? p.name() : name);
    }

    private String quote(String name, String at) {
        if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 63) {
            fail("invalid-identifier", "'" + oneLine(name) + "' is over PostgreSQL's 63 bytes", at);
        }
        return quoted(name);
    }

    private static String quoted(String name) {
        return name.matches("[a-z_][a-z0-9_]*") && !RESERVED.contains(name) ? name : '"' + name.replace("\"", "\"\"") + '"';
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private String type(PropertyDefinition p) {
        String type = switch (p.type()) {
            case STRING -> p.length() != null && p.length() > 0 ? "VARCHAR(" + p.length() + ")" : "TEXT";
            case INTEGER -> "BIGINT";
            case DECIMAL -> p.precision() == null ? "NUMERIC" : "NUMERIC(" + p.precision() + (p.scale() == null ? "" : ", " + p.scale()) + ")";
            case BOOLEAN -> "BOOLEAN";
            case DATE -> "DATE";
            case TIME -> "TIME";
            case TIMESTAMP -> "TIMESTAMPTZ";
            case UUID -> "UUID";
            case BINARY -> "BYTEA";
            case JSON -> "JSONB";
            case UNKNOWN -> "TEXT";
        };
        return p.repeated() ? type + "[]" : type;
    }

    private void table(EntityDefinition e, StringBuilder sql) {
        Map<String, String> scope = scope();
        List<String> lines = new ArrayList<>();
        List<String> comments = new ArrayList<>();
        List<String> key = model.primaryKey(e.name());
        if (key.isEmpty() && surrogateKeys) {
            claim(scope, "id", "generated key", e.name());
            lines.add("id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY");
            comments.add("generated: the data has no declared key");
        }
        for (PropertyDefinition p : e.properties()) {
            String at = e.name() + "." + p.name();
            String name = column(p);
            quote(name.replace("\"", ""), at);
            claim(scope, name.replace("\"", ""), p.name(), at);
            StringBuilder line = new StringBuilder(name).append(' ').append(type(p));
            if (p.type() == PhysicalType.UNKNOWN) {
                warn("unknown-type", "the type is not known, so the column is TEXT", at);
            }
            if (Boolean.TRUE.equals(p.required()) || key.contains(p.name())) {
                line.append(" NOT NULL");
            }
            if (p.defaultValue() != null) {
                if (SAFE_DEFAULT.matcher(p.defaultValue().strip()).matches()) {
                    line.append(" DEFAULT ").append(p.defaultValue().strip());
                } else {
                    warn("default-left-out", "the default is not a plain value or a known function", at);
                }
            }
            lines.add(line.toString());
            List<String> notes = new ArrayList<>();
            if (p.semanticType() != null && !p.semanticType().id().equals(p.type().id())) {
                notes.add(p.semanticType().id());
            }
            notes.addAll(suggestions(e, p));
            comments.add(notes.isEmpty() ? null : String.join("; ", notes));
        }
        parents(e, scope, lines, comments);
        model.constraints().stream().filter(c -> c.entity().equals(e.name())).forEach(c -> {
            String line = constraint(e, c);
            if (line != null && !lines.contains(line)) {
                lines.add(line);
                comments.add(null);
            }
        });
        if (lines.isEmpty()) {
            warn("empty-entity", "there is nothing to make a column from", e.name());
        }
        sql.append("\nCREATE TABLE ").append(tables.get(e.name())).append(" (\n");
        for (int i = 0; i < lines.size(); i++) {
            sql.append("    ").append(lines.get(i)).append(i < lines.size() - 1 ? "," : "");
            if (comments.get(i) != null) {
                sql.append(" -- ").append(oneLine(comments.get(i)));
            }
            sql.append('\n');
        }
        sql.append(");\n");
    }

    /** A nested entity's table points back at its parent, when the parent has a key to point at. */
    private void parents(EntityDefinition e, Map<String, String> scope, List<String> lines, List<String> comments) {
        for (RelationshipDefinition r : model.relationships()) {
            if (r.kind() != RelationshipDefinition.Kind.CONTAINS || !r.to().equals(e.name()) || model.entity(r.from()).isEmpty()) {
                continue;
            }
            Map<String, String> parent = keys.get(r.from());
            if (parent.isEmpty()) {
                warn("unlinked-entity", r.from() + " has no declared key, so " + e.name() + " cannot point to it; declare one,"
                        + " accept a suggested one, or pass --surrogate-keys", e.name());
                continue;
            }
            List<String> own = new ArrayList<>();
            parent.forEach((column, type) -> {
                String name = quote(Names.snake(r.from()) + "_" + column.replace("\"", ""), e.name());
                claim(scope, name.replace("\"", ""), "link to " + r.from(), e.name());
                own.add(name);
                lines.add(name + " " + type + " NOT NULL");
                comments.add("nested in " + r.from());
            });
            if (!r.cardinality().equals("many")) {
                lines.add("UNIQUE (" + String.join(", ", own) + ")");
                comments.add("at most one per " + r.from());
            }
            foreignKeys.add(foreignKey(tables.get(e.name()), own, tables.get(r.from()), List.copyOf(parent.keySet())));
        }
    }

    private static String foreignKey(String table, List<String> columns, String target, List<String> to) {
        return "\nALTER TABLE " + table + "\n    ADD FOREIGN KEY (" + String.join(", ", columns) + ") REFERENCES " + target
                + " (" + String.join(", ", to) + ");\n";
    }

    private List<String> columns(EntityDefinition e, List<String> names) {
        List<String> out = new ArrayList<>();
        for (String name : names) {
            var property = e.property(name).or(() -> e.properties().stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst());
            if (property.isEmpty()) {
                fail("unknown-property", "a rule names the property '" + oneLine(name) + "', which does not exist", e.name());
                return List.of();
            }
            out.add(column(property.get()));
        }
        return out;
    }

    private String constraint(EntityDefinition e, ConstraintDefinition c) {
        List<String> columns = columns(e, c.properties());
        if (columns.isEmpty() && c.kind() != Kind.CHECK) {
            return null;
        }
        String list = String.join(", ", columns);
        return switch (c.kind()) {
            case PRIMARY_KEY -> "PRIMARY KEY (" + list + ")";
            case UNIQUE -> "UNIQUE (" + list + ")";
            case ENUM -> "CHECK (" + list + " IN (" + String.join(", ", c.values().stream().map(SqlGenerator::literal).toList()) + "))";
            case MINIMUM, MAXIMUM -> {
                if (c.value() == null || !c.value().matches("-?\\d+(?:\\.\\d+)?")) {
                    fail("invalid-constraint", "the limit is not a number", e.name() + "." + list);
                    yield null;
                }
                yield "CHECK (" + list + (c.kind() == Kind.MINIMUM ? " >= " : " <= ") + c.value() + ")";
            }
            case PATTERN -> c.value() == null ? null : "CHECK (" + list + " ~ " + literal(c.value()) + ")";
            case CHECK -> {
                if (c.expression() == null || !isContained(c.expression())) {
                    warn("check-left-out", "the check is not one balanced expression", e.name());
                    yield null;
                }
                yield "CHECK (" + c.expression() + ")";
            }
        };
    }

    /** One expression that cannot end the statement it is put into: balanced, with no separator or comment. */
    private static boolean isContained(String expression) {
        String bare = expression.replaceAll("'(?:[^']|'')*'", "x").replaceAll("\"[^\"]*\"", "x");
        int depth = 0;
        for (char c : bare.toCharArray()) {
            depth += c == '(' ? 1 : c == ')' ? -1 : 0;
            if (depth < 0) {
                return false;
            }
        }
        return depth == 0 && !bare.matches("(?s).*(?:;|--|/\\*|'|\"|\\$\\$|[\\r\\n]).*");
    }

    private void reference(RelationshipDefinition r) {
        EntityDefinition from = model.entity(r.from()).orElse(null);
        EntityDefinition to = model.entity(r.to()).orElseThrow();
        if (from == null) {
            fail("missing-source", "the relationship starts at an entity the model does not have", r.name());
            return;
        }
        List<String> target = r.toProperties().isEmpty() ? model.primaryKey(to.name()) : r.toProperties();
        List<String> columns = columns(from, r.fromProperties());
        List<String> references = columns(to, target);
        boolean unique = model.constraints().stream().anyMatch(c -> (c.kind() == Kind.PRIMARY_KEY || c.kind() == Kind.UNIQUE)
                && c.entity().equals(to.name()) && Set.copyOf(c.properties()).equals(Set.copyOf(target)));
        if (columns.isEmpty() || references.size() != columns.size()) {
            fail("invalid-reference", "the two sides do not have the same number of columns", r.from() + "." + r.name());
        } else if (!unique) {
            warn("reference-left-out", "a foreign key needs a unique target, and " + to.name() + "'s is not declared unique",
                    r.from() + "." + r.name());
        } else {
            foreignKeys.add(foreignKey(tables.get(from.name()), columns, tables.get(to.name()), references));
        }
    }
}
