package io.joshuasalcedo.semantic.inference;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.discovery.Discovery;
import io.joshuasalcedo.semantic.model.Basis;
import io.joshuasalcedo.semantic.model.Confidence;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Evidence;
import io.joshuasalcedo.semantic.model.FieldProfile;
import io.joshuasalcedo.semantic.model.Inference;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.Observation;
import io.joshuasalcedo.semantic.model.PhysicalType;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.RelationshipDefinition;
import io.joshuasalcedo.semantic.model.SemanticModel;
import io.joshuasalcedo.semantic.model.SemanticType;
import io.joshuasalcedo.semantic.profiling.CollectionProfile;
import io.joshuasalcedo.semantic.profiling.PathNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Proposes a model from profiled records. Structure is what was seen; rules are only ever suggested. */
public final class Inferencer {

    private static final int MAX_ENUM = 25;
    /** Share of different records with a value of their own from which the others look like mistakes. */
    private static final double NEARLY = 0.95;
    /** Whole numbers that never repeat in this many records are numbers somebody gave out, whatever the field is called. */
    private static final int BEYOND_CHANCE = 1_000;
    private static final Set<String> KEY_NAMES = Set.of("id", "uuid", "guid", "key", "code", "number", "no", "sku",
            "ref", "reference");

    private final Diagnostics diagnostics;
    private final boolean complete;
    private final List<EntityDefinition> entities = new ArrayList<>();
    private final List<RelationshipDefinition> relationships = new ArrayList<>();
    private final List<Inference> inferences = new ArrayList<>();
    /** Scalar properties of every entity, for finding references between them. */
    private final List<References.Field> fields = new ArrayList<>();
    private final List<Links.NearKey> nearKeys = new ArrayList<>();
    /** The collection being read, and how many of its records are exact copies of another. */
    private String collection;
    private long copies;
    private boolean allCompared;

    private Inferencer(Diagnostics diagnostics, boolean complete) {
        this.diagnostics = diagnostics;
        this.complete = complete;
    }

    /** @param name the entity for a collection that has no name of its own, such as a file's */
    public static SemanticModel infer(Discovery.Result discovery, String name, Diagnostics diagnostics) {
        Inferencer run = new Inferencer(diagnostics, discovery.sampling().complete());
        Map<String, List<FieldProfile>> observations = new LinkedHashMap<>();
        run.read(discovery, name).forEach((entity, profile) -> observations.put(entity, profile.fields(false)));
        List<RelationshipDefinition> references = References.find(run.fields, diagnostics).stream()
                .map(References.Found::definition).filter(Objects::nonNull).toList();
        run.relationships.addAll(references);
        // the few keys a sample refers to are not a closed list of values
        run.inferences.removeIf(i -> i.kind().equals("enum") && references.stream()
                .anyMatch(r -> r.from().equals(i.entity()) && r.fromProperties().equals(i.properties())));
        return new SemanticModel(Names.entity(name), run.entities, run.relationships, List.of(), run.inferences,
                List.of(), observations, discovery.sampling());
    }

    /** Only how the collections refer to each other, and which fields just fail to be a key. */
    public static Links links(Discovery.Result discovery, String name) {
        Diagnostics ignored = new Diagnostics();
        Inferencer run = new Inferencer(ignored, discovery.sampling().complete());
        run.read(discovery, name);
        return new Links(References.find(run.fields, ignored).stream().map(Inferencer::reference).toList(), run.nearKeys);
    }

    private static Links.Reference reference(References.Found f) {
        PathNode from = f.source().node();
        PathNode to = f.target().node();
        long values = f.source().profile().distinct();
        return new Links.Reference(f.source().collection(), from.path(), f.target().collection(), to.path(),
                f.definition() != null, values, values - from.overlap(to), from.unmatched(to));
    }

    private Map<String, CollectionProfile> read(Discovery.Result discovery, String name) {
        Map<String, CollectionProfile> byEntity = new LinkedHashMap<>();
        discovery.collections().forEach((key, profile) -> {
            collection = key;
            copies = profile.duplicates().exactCopies();
            allCompared = profile.duplicates().complete();
            String entity = unused(Names.entity(key.isEmpty() ? name : key), "");
            entity(entity, key.isEmpty() ? null : key, profile.root(), true);
            byEntity.put(entity, profile);
        });
        return byEntity;
    }

    private String unused(String wanted, String parent) {
        String name = wanted;
        for (int i = 2; taken(name); i++) {
            name = parent.isEmpty() || i > 2 ? wanted + i : parent + wanted;
        }
        return name;
    }

    private boolean taken(String name) {
        return entities.stream().anyMatch(e -> e.name().equalsIgnoreCase(name));
    }

    private void entity(String name, String source, PathNode node, boolean top) {
        List<PropertyDefinition> properties = new ArrayList<>();
        entities.add(new EntityDefinition(name, source, null, Basis.INFERRED, properties));
        for (var child : node.children().entrySet()) {
            String field = child.getKey();
            PathNode value = child.getValue();
            PathNode items = value.items();
            boolean object = value.objects() > 0 && value.scalars() == 0 && value.arrays() == 0 && !value.children().isEmpty();
            boolean objects = value.arrays() > 0 && value.scalars() == 0 && value.objects() == 0 && items != null
                    && items.objects() > 0 && items.scalars() == 0 && items.arrays() == 0;
            if (object || objects) {
                String nested = unused(Names.entity(objects ? field : Names.pascal(field)), name);
                boolean always = value.present() == value.observations() && value.objects() == value.present();
                relationships.add(new RelationshipDefinition(propertyName(field, properties), RelationshipDefinition.Kind.CONTAINS,
                        name, List.of(), nested, List.of(), objects ? "many" : always ? "one" : "zero-or-one",
                        Basis.INFERRED, Confidence.of(1, value.present()), objects
                        ? List.of(Evidence.of("items per array", value.minItems() + " to " + value.maxItems()))
                        : List.of(Evidence.of("present", value.objects() + " of " + value.observations())),
                        List.of()));
                // a list in a document that occurs once is a collection in its own right
                entity(nested, field, objects ? items : value, top && node.objects() == 1);
                continue;
            }
            property(name, field, value, properties, top);
        }
    }

    private String propertyName(String source, List<PropertyDefinition> existing) {
        String name = Names.isIdentifier(source) ? source : Names.camel(source);
        if (name.isEmpty()) {
            name = "field";
        }
        if (Character.isDigit(name.charAt(0))) {
            name = "_" + name;
        }
        String wanted = name;
        for (int i = 2; has(existing, name); i++) {
            name = wanted + i;
        }
        if (!name.equals(wanted)) {
            diagnostics.warning("name-collision", "two fields become the same property name; one was numbered", wanted);
        }
        return name;
    }

    private static boolean has(List<PropertyDefinition> existing, String name) {
        return existing.stream().anyMatch(p -> p.name().equals(name));
    }

    private void property(String entity, String field, PathNode value, List<PropertyDefinition> properties, boolean top) {
        boolean array = value.arrays() > 0 && value.scalars() == 0 && value.objects() == 0;
        FieldProfile own = value.profile(false);
        FieldProfile content = array && value.items() != null ? value.items().profile(false) : own;
        PhysicalType type = array && value.items() == null ? PhysicalType.UNKNOWN : content.type();
        String name = propertyName(field, properties);
        properties.add(PropertyDefinition.inferred(name, name.equals(field) ? null : field, type,
                content.semanticType(), array));
        if (type == PhysicalType.UNKNOWN) {
            diagnostics.add(io.joshuasalcedo.semantic.model.Diagnostic.info("unknown-type",
                    "there is no usable value to tell the type of " + entity + "." + name));
        }
        presence(entity, name, own, array ? value.arrays() : own.observation().usable());
        if (!array && own.observation().usable() > 0 && type != PhysicalType.JSON) {
            enumeration(entity, name, own, value);
            // the copies are of whole records, so they say nothing about a list inside one
            boolean direct = value.path().equals(field);
            long same = direct ? copies : 0;
            uniqueness(entity, name, own, top, same);
            if (direct) {
                nearKey(entity, name, own);
            }
            fields.add(new References.Field(collection, entity, name, value, own, top, same));
        }
    }

    private String sampled(String limitation) {
        return complete ? limitation : limitation + "; the input was only partly read";
    }

    private void presence(String entity, String name, FieldProfile p, long usable) {
        Observation o = p.observation();
        if (o.observations() == 0) {
            return;
        }
        List<Evidence> evidence = List.of(Evidence.of("usable", usable + " of " + o.observations()),
                Evidence.of("missing", o.missing()), Evidence.of("null", o.nulls()), Evidence.of("blank", o.blanks()));
        if (usable == o.observations()) {
            inferences.add(new Inference("required", entity, List.of(name), List.of(), "may be NOT NULL",
                    Confidence.of(1, usable), evidence,
                    List.of(sampled("present in this sample; a later record may lack it"))));
            return;
        }
        List<String> limits = new ArrayList<>();
        if (o.blanks() > 0) {
            limits.add("blank values are treated as not given and would be stored as NULL; "
                    + "keep them as '' if an empty string means something here");
        }
        inferences.add(new Inference("nullable", entity, List.of(name), List.of(), "should allow NULL",
                new Confidence(usable == 0 ? 0.3 : 1), evidence, limits));
    }

    private void enumeration(String entity, String name, FieldProfile p, PathNode value) {
        long usable = p.observation().usable();
        boolean short_ = p.maxLength() != null && p.maxLength() <= 60;
        if (p.type() != PhysicalType.STRING || !short_ || usable < 3 || p.distinct() > MAX_ENUM || p.distinct() < 2
                && usable < 10 || p.distinct() > usable * 0.7 || p.sensitivity() != null
                && p.semanticType() != SemanticType.GENDER || p.leadingZeros() > 0) {
            return;
        }
        long once = value.frequent(MAX_ENUM).values().stream().filter(n -> n == 1).count();
        inferences.add(new Inference("enum", entity, List.of(name),
                p.sensitivity() != null ? List.of() : value.frequent(MAX_ENUM).keySet().stream().sorted().toList(),
                "possible enumeration", Confidence.of(1 - (double) once / usable, usable),
                List.of(Evidence.of("distinct", p.distinct() + " in " + usable), Evidence.of("seen only once", once)),
                List.of(sampled("other values may exist outside this sample"))));
    }

    /** Says when a field is named like its own collection's key and a few different records share a value. */
    private void nearKey(String entity, String name, FieldProfile p) {
        Observation o = p.observation();
        long records = o.observations() - copies;
        String property = Names.snake(name);
        String prefix = Names.snake(entity) + "_";
        boolean own = KEY_NAMES.contains(property)
                || property.startsWith(prefix) && KEY_NAMES.contains(property.substring(prefix.length()));
        if (own && allCompared && p.distinctExact() && o.usable() == o.observations() && p.distinct() < records
                && p.distinct() >= NEARLY * records) {
            long repeats = records - p.distinct();
            nearKeys.add(new Links.NearKey(collection, p.path(), repeats));
            diagnostics.add(io.joshuasalcedo.semantic.model.Diagnostic.info("nearly-key", entity + "." + name
                    + " would identify a record, but " + repeats + " repeat the value of a different one"));
        }
    }

    /** @param same records that are exact copies of another: the same thing twice is no reason against a key */
    private void uniqueness(String entity, String name, FieldProfile p, boolean top, long same) {
        Observation o = p.observation();
        boolean copied = same > 0 && p.distinct() == o.observations() - same;
        if (!top || o.usable() < 2 || p.distinct() != o.usable() && !copied || !p.distinctExact()
                || p.type() == PhysicalType.DECIMAL || p.type() == PhysicalType.BOOLEAN
                || p.type() == PhysicalType.DATE || p.type() == PhysicalType.TIME || p.type() == PhysicalType.TIMESTAMP) {
            return;
        }
        boolean all = o.usable() == o.observations();
        boolean named = Names.snake(name).matches("(?:.*_)?(?:id|uuid|guid|key|code|number|no|sku|ref|reference)");
        boolean shaped = p.type() == PhysicalType.UUID || p.semanticType() == SemanticType.BUSINESS_ID
                || p.leadingZeros() == o.usable();
        boolean counted = complete && p.type() == PhysicalType.INTEGER && o.usable() >= BEYOND_CHANCE;
        List<Evidence> evidence = new ArrayList<>(List.of(Evidence.of("distinct", p.distinct() + " in " + o.usable()),
                Evidence.of("usable", o.usable() + " of " + o.observations()),
                Evidence.of("named like a key", named), Evidence.of("shaped like a key", shaped)));
        List<String> limits = new ArrayList<>();
        if (copied) {
            evidence.add(Evidence.of("exact copies", same));
            limits.add("the records that are exact copies have to be removed first");
        }
        if (all && (named || shaped || counted)) {
            limits.addFirst(sampled("unique in this sample; only its owner can say it is a key"));
            inferences.add(new Inference("candidateKey", entity, List.of(name), List.of(), "could identify a record",
                    Confidence.of(named && shaped ? 1 : named || shaped ? 0.85 : 0.7, o.usable()), evidence,
                    limits));
        } else {
            limits.addFirst(sampled("uniqueness here may be chance and does not make it a business key"));
            inferences.add(new Inference("unique", entity, List.of(name), List.of(), "unique in this sample",
                    Confidence.of(0.4, o.usable()), evidence,
                    limits));
        }
    }
}
