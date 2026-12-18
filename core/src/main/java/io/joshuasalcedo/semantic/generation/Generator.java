package io.joshuasalcedo.semantic.generation;

import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.Diagnostic;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Inference;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/** What every generator needs: the model, a place for problems, and names that stay distinct in the target. */
abstract class Generator {

    final SemanticModel model;
    final List<String> assumptions;
    final List<Diagnostic> problems = new ArrayList<>();

    Generator(SemanticModel model, List<String> assumptions) {
        this.model = model;
        this.assumptions = assumptions;
    }

    void warn(String code, String message, String at) {
        problems.add(Diagnostic.warning(code, message, at));
    }

    void fail(String code, String message, String at) {
        problems.add(Diagnostic.error(code, message, at));
    }

    /** Records a generated name in its scope; two sources for one name is an error, not a silent rename. */
    void claim(Map<String, String> scope, String generated, String source, String at) {
        String before = scope.putIfAbsent(generated.toLowerCase(Locale.ROOT), source);
        if (before != null) {
            fail("name-collision", "'" + oneLine(before) + "' and '" + oneLine(source) + "' both become '" + generated + "'", at);
        }
    }

    Map<String, String> scope() {
        return new HashMap<>();
    }

    Stream<RelationshipDefinition> contained(EntityDefinition e) {
        return model.relationships().stream().filter(r -> r.kind() == RelationshipDefinition.Kind.CONTAINS && r.from().equals(e.name()));
    }

    boolean exists(RelationshipDefinition r) {
        if (model.entity(r.to()).isPresent()) {
            return true;
        }
        fail("missing-target", "the relationship points to an entity the model does not have", r.from() + "." + r.name());
        return false;
    }

    /** Suggestions about one property, in words, for a comment next to it. */
    List<String> suggestions(EntityDefinition e, PropertyDefinition p) {
        List<String> out = new ArrayList<>();
        for (Inference i : model.inferences()) {
            if (i.entity().equals(e.name()) && i.properties().equals(List.of(p.name()))) {
                out.add(i.claim() + " (" + i.confidence().level() + ")");
            }
        }
        for (RelationshipDefinition r : model.relationships()) {
            if (r.kind() == RelationshipDefinition.Kind.REFERENCE && r.basis() == Basis.INFERRED && r.from().equals(e.name())
                    && r.fromProperties().equals(List.of(p.name()))) {
                out.add("may reference " + r.to() + "." + String.join(", ", r.toProperties())
                        + (r.confidence() == null ? "" : " (" + r.confidence().level() + ")"));
            }
        }
        return out;
    }

    /** Text from the input, made harmless for a comment in any target. */
    static String oneLine(String text) {
        return text.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").replace("*/", "* /").replace("\\u", "\\ u").strip();
    }
}
