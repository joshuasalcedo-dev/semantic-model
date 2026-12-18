package io.joshuasalcedo.semantic.generation;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.ConstraintDefinition.Kind;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.List;
import java.util.Map;

/** A Mermaid entity relationship diagram. Solid lines are declared or nested, dotted ones are suggestions. */
public final class MermaidGenerator extends Generator {

    private MermaidGenerator(SemanticModel model, List<String> assumptions) {
        super(model, assumptions);
    }

    public static Artifact generate(SemanticModel model, List<String> assumptions) {
        return new MermaidGenerator(model, assumptions).run();
    }

    private Artifact run() {
        StringBuilder out = new StringBuilder("erDiagram\n");
        Map<String, String> scope = scope();
        for (EntityDefinition e : model.entities()) {
            claim(scope, word(e.name()), e.name(), e.name());
            out.append("    ").append(word(e.name())).append(" {\n");
            List<String> key = model.primaryKey(e.name());
            for (PropertyDefinition p : e.properties()) {
                boolean foreign = model.relationships().stream().anyMatch(r -> r.kind() == RelationshipDefinition.Kind.REFERENCE
                        && r.basis() == Basis.DECLARED && r.from().equals(e.name()) && r.fromProperties().contains(p.name()));
                boolean unique = model.constraint(e.name(), p.name(), Kind.UNIQUE).isPresent();
                List<String> marks = new java.util.ArrayList<>();
                if (key.contains(p.name())) {
                    marks.add("PK");
                }
                if (foreign) {
                    marks.add("FK");
                }
                if (unique) {
                    marks.add("UK");
                }
                out.append("        ").append(p.type().id()).append(p.repeated() ? "[] " : " ").append(word(p.name()));
                if (!marks.isEmpty()) {
                    out.append(' ').append(String.join(", ", marks));
                }
                if (p.semanticType() != null && !p.semanticType().id().equals(p.type().id())) {
                    out.append(" \"").append(p.semanticType().id()).append('"');
                }
                out.append('\n');
            }
            out.append("    }\n");
        }
        for (RelationshipDefinition r : model.relationships()) {
            if (!exists(r) || model.entity(r.from()).isEmpty()) {
                continue;
            }
            String line = r.kind() == RelationshipDefinition.Kind.REFERENCE && r.basis() == Basis.INFERRED ? ".." : "--";
            String edge = r.kind() == RelationshipDefinition.Kind.CONTAINS
                    ? word(r.from()) + " ||" + line + (r.cardinality().equals("many") ? "o{ " : r.cardinality().equals("one") ? "|| " : "o| ") + word(r.to())
                    : word(r.to()) + (r.cardinality().equals("one") ? " ||" : " |o") + line + "o{ " + word(r.from());
            out.append("    ").append(edge).append(" : \"").append(oneLine(r.name()).replace('"', '\'')).append("\"\n");
        }
        return new Artifact("mermaid", "erDiagram", out.toString(), assumptions, problems);
    }

    private static String word(String name) {
        String word = name.matches("[A-Za-z_][A-Za-z0-9_]*") ? name : name.replaceAll("[^A-Za-z0-9_]+", "_");
        return word.isEmpty() || Character.isDigit(word.charAt(0)) ? "_" + word : word;
    }
}
