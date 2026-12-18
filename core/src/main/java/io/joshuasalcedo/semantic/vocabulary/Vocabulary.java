package io.joshuasalcedo.semantic.vocabulary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.joshuasalcedo.semantic.model.EntityDefinition;
import io.joshuasalcedo.semantic.model.Names;
import io.joshuasalcedo.semantic.model.PropertyDefinition;
import io.joshuasalcedo.semantic.model.SemanticType;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** The bundled Schema.org release, held in memory and never fetched. */
public final class Vocabulary {

    public record Type(String name, String description, List<String> parents, String supersededBy, boolean dataType) {}

    public record Property(String name, String description, List<String> domains, List<String> ranges, String supersededBy,
                           String inverse) {}

    public record Hit(String kind, String name, String description, double score, List<String> reasons) {}

    /** @param from the type that declares it: the one asked about, or an ancestor */
    public record Owned(Property property, String from) {}

    public record PropertyMatch(String property, String schemaProperty, double score, List<String> reasons) {}

    public record TypeMatch(String type, String description, double score, List<String> reasons, List<PropertyMatch> properties) {}

    /** Everyday field names for properties Schema.org calls something else. */
    private static final Map<String, List<String>> SYNONYMS = synonyms("""
            phone=telephone; phone_number=telephone; mobile=telephone; fax=faxNumber; dob=birthDate; date_of_birth=birthDate;
            first_name=givenName; last_name=familyName; surname=familyName; full_name=name; title=name,headline; zip=postalCode;
            zip_code=postalCode; postcode=postalCode; city=addressLocality; state=addressRegion; province=addressRegion;
            country=addressCountry; street=streetAddress; website=url; photo=image; picture=image; due_date=paymentDueDate;
            total=totalPaymentDue,totalPrice; amount=totalPaymentDue,price,amount; currency=priceCurrency,currency;
            company=worksFor; employer=worksFor; created_at=dateCreated; updated_at=dateModified; published_at=datePublished;
            id=identifier; quantity=orderQuantity,inventoryLevel; stock=inventoryLevel; order_id=orderNumber; lat=latitude;
            lng=longitude; status=orderStatus,paymentStatus,eventStatus""");
    private static final Map<String, List<String>> ENTITY_SYNONYMS = synonyms("""
            customer=Person; employee=Person; user=Person; contact=Person; company=Organization; item=Product; facility=Place;
            location=Place; site=Place; ticket=Message""");

    private static Vocabulary loaded;

    private final String version;
    private final String sha256;
    private final Map<String, Type> types = new TreeMap<>();
    private final Map<String, Property> properties = new TreeMap<>();
    private final Map<String, List<String>> members = new TreeMap<>();
    private final Map<String, List<String>> subtypes = new HashMap<>();
    private final Map<String, List<Property>> byDomain = new HashMap<>();

    private Vocabulary(JsonNode root) {
        version = root.get("version").asText();
        sha256 = root.get("sha256").asText();
        root.get("types").properties().forEach(e -> {
            JsonNode n = e.getValue();
            types.put(e.getKey(), new Type(e.getKey(), n.path("d").asText(), strings(n.path("p")), text(n, "s"), n.has("t")));
        });
        types.values().forEach(t -> t.parents().forEach(p -> subtypes.computeIfAbsent(p, k -> new ArrayList<>()).add(t.name())));
        root.get("properties").properties().forEach(e -> {
            JsonNode n = e.getValue();
            Property p = new Property(e.getKey(), n.path("d").asText(), strings(n.path("o")), strings(n.path("r")),
                    text(n, "s"), text(n, "i"));
            properties.put(e.getKey(), p);
            p.domains().forEach(d -> byDomain.computeIfAbsent(d, k -> new ArrayList<>()).add(p));
        });
        root.get("members").properties().forEach(e -> strings(e.getValue().path("e"))
                .forEach(t -> members.computeIfAbsent(t, k -> new ArrayList<>()).add(e.getKey())));
    }

    private static Map<String, List<String>> synonyms(String text) {
        Map<String, List<String>> out = new HashMap<>();
        for (String entry : text.split(";")) {
            String[] pair = entry.strip().split("=");
            out.put(pair[0], List.of(pair[1].split(",")));
        }
        return out;
    }

    private static List<String> strings(JsonNode list) {
        List<String> out = new ArrayList<>();
        list.forEach(i -> out.add(i.asText()));
        return List.copyOf(out);
    }

    private static String text(JsonNode node, String name) {
        return node.has(name) ? node.get(name).asText() : null;
    }

    public static synchronized Vocabulary get() {
        if (loaded == null) {
            try (InputStream in = Vocabulary.class.getResourceAsStream("/io/joshuasalcedo/semantic/schemaorg.json")) {
                loaded = new Vocabulary(new ObjectMapper().readTree(in));
            } catch (IOException e) {
                throw new UncheckedIOException("the bundled vocabulary cannot be read", e);
            }
        }
        return loaded;
    }

    public String version() {
        return version;
    }

    /** Of the release file the resource was made from. */
    public String sha256() {
        return sha256;
    }

    public Optional<Type> type(String name) {
        return find(types, name);
    }

    public Optional<Property> property(String name) {
        return find(properties, name);
    }

    private static <T> Optional<T> find(Map<String, T> map, String name) {
        T exact = map.get(name);
        return exact != null ? Optional.of(exact) : map.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst();
    }

    public List<String> subtypes(String type) {
        return subtypes.getOrDefault(type, List.of()).stream().sorted().toList();
    }

    public List<String> members(String enumeration) {
        return members.getOrDefault(enumeration, List.of());
    }

    /** The type, then its ancestors, nearest first. */
    public List<String> lineage(String type) {
        Set<String> out = new LinkedHashSet<>(List.of(type));
        List<String> level = List.of(type);
        while (!level.isEmpty()) {
            level = level.stream().map(types::get).filter(java.util.Objects::nonNull).flatMap(t -> t.parents().stream())
                    .filter(out::add).toList();
        }
        return List.copyOf(out);
    }

    /** Its own properties first, then inherited ones; superseded properties are left out. */
    public List<Owned> properties(String type) {
        Map<String, Owned> out = new LinkedHashMap<>();
        for (String owner : lineage(type)) {
            byDomain.getOrDefault(owner, List.of()).stream().filter(p -> p.supersededBy() == null)
                    .forEach(p -> out.putIfAbsent(p.name(), new Owned(p, owner)));
        }
        return List.copyOf(out.values());
    }

    private static Set<String> words(String name) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : Names.snake(name).split("_")) {
            if (!w.isEmpty()) {
                out.add(Names.singular(w));
            }
        }
        return out;
    }

    /** Names closest to a mistyped one: by its words, or else by spelling. */
    public List<String> similar(String name, int limit) {
        List<String> byWords = search(name).stream().limit(limit).map(Hit::name).toList();
        if (!byWords.isEmpty()) {
            return byWords;
        }
        String wanted = name.toLowerCase(Locale.ROOT);
        Map<String, Integer> distances = new TreeMap<>();
        java.util.stream.Stream.concat(types.keySet().stream(), properties.keySet().stream()).forEach(n -> {
            int distance = Names.distance(wanted, n.toLowerCase(Locale.ROOT));
            if (distance <= Math.max(1, wanted.length() / 4)) {
                distances.put(n, distance);
            }
        });
        return distances.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(limit).map(Map.Entry::getKey).toList();
    }

    /** Types and properties whose name or description has the query's words, the best first and ties by name. */
    public List<Hit> search(String query) {
        Set<String> wanted = words(query);
        List<Hit> hits = new ArrayList<>();
        if (wanted.isEmpty()) {
            return hits;
        }
        String joined = Names.snake(query);
        types.values().stream().filter(t -> t.supersededBy() == null)
                .forEach(t -> hit("type", t.name(), t.description(), wanted, joined, hits));
        properties.values().stream().filter(p -> p.supersededBy() == null)
                .forEach(p -> hit("property", p.name(), p.description(), wanted, joined, hits));
        hits.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::kind, Comparator.reverseOrder())
                .thenComparing(h -> h.name().length()).thenComparing(Hit::name));
        return hits;
    }

    private static void hit(String kind, String name, String description, Set<String> wanted, String joined, List<Hit> hits) {
        Set<String> have = words(name);
        List<String> reasons = new ArrayList<>();
        double score = 0;
        if (Names.snake(name).equals(joined)) {
            score = 1;
            reasons.add("same name");
        } else {
            long shared = wanted.stream().filter(have::contains).count();
            if (shared > 0) {
                score = 0.4 + 0.5 * shared / Math.max(wanted.size(), have.size());
                reasons.add("name has " + shared + " of " + wanted.size() + " words");
            }
            Set<String> text = new LinkedHashSet<>(Arrays.stream(description.toLowerCase(Locale.ROOT)
                    .split("[^\\p{L}\\p{N}]+")).map(Names::singular).toList());
            long described = wanted.stream().filter(text::contains).count();
            if (described > 0) {
                score += 0.1 * described / wanted.size() + (score == 0 && described == wanted.size() ? 0.15 : 0);
                reasons.add("description has " + described + " of " + wanted.size() + " words");
            }
        }
        if (score >= 0.2) {
            hits.add(new Hit(kind, name, description, round(score), reasons));
        }
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    /** Properties a field may correspond to, the likeliest first. */
    public List<PropertyMatch> match(PropertyDefinition field) {
        String name = Names.snake(field.name());
        Set<String> wanted = words(field.name());
        String typical = field.semanticType() == null ? null : typical(field.semanticType());
        List<PropertyMatch> out = new ArrayList<>();
        for (Property p : properties.values()) {
            if (p.supersededBy() != null) {
                continue;
            }
            List<String> reasons = new ArrayList<>();
            double score = 0;
            if (Names.snake(p.name()).equals(name)) {
                score = 0.9;
                reasons.add("same name");
            } else if (SYNONYMS.getOrDefault(name, List.of()).contains(p.name())) {
                score = 0.8;
                reasons.add("usual name for it");
            } else {
                Set<String> have = words(p.name());
                long shared = wanted.stream().filter(have::contains).count();
                int longest = Math.max(wanted.size(), have.size());
                if (shared > 0 && shared * 2 >= longest) {
                    score = 0.6 * shared / longest;
                    reasons.add("name shares " + shared + " of " + longest + " words");
                }
            }
            if (p.name().equals(typical)) {
                score = Math.max(score, 0.65) + 0.05;
                reasons.add("values are " + field.semanticType().id());
            }
            if (score > 0 && fits(field.semanticType(), p)) {
                score += 0.05;
                reasons.add("expects " + String.join(" or ", p.ranges()));
            }
            if (score >= 0.4) {
                out.add(new PropertyMatch(field.name(), p.name(), round(Math.min(1, score)), reasons));
            }
        }
        out.sort(Comparator.comparingDouble(PropertyMatch::score).reversed().thenComparing(PropertyMatch::schemaProperty));
        return out;
    }

    private static String typical(SemanticType type) {
        return switch (type) {
            case EMAIL -> "email";
            case PHONE -> "telephone";
            case URL -> "url";
            case ADDRESS -> "address";
            case GTIN -> "gtin";
            case TAX_ID -> "taxID";
            case GENDER -> "gender";
            default -> null;
        };
    }

    private static boolean fits(SemanticType type, Property p) {
        List<String> expected = type == null ? List.of() : switch (type) {
            case DATE -> List.of("Date", "DateTime");
            case TIMESTAMP -> List.of("DateTime");
            case URL -> List.of("URL");
            case MONEY -> List.of("MonetaryAmount", "PriceSpecification");
            case QUANTITY -> List.of("QuantitativeValue");
            case ADDRESS -> List.of("PostalAddress");
            default -> List.of();
        };
        return expected.stream().anyMatch(p.ranges()::contains);
    }

    /** Types an entity may correspond to: by its name, and by how many of its properties the type offers. */
    public List<TypeMatch> match(EntityDefinition entity) {
        String name = Names.snake(entity.name());
        Set<String> wanted = words(entity.name());
        List<List<PropertyMatch>> candidates = entity.properties().stream().map(this::match).toList();
        List<TypeMatch> out = new ArrayList<>();
        for (Type t : types.values()) {
            if (t.supersededBy() != null || t.dataType()) {
                continue;
            }
            List<String> reasons = new ArrayList<>();
            double score = 0;
            if (Names.snake(t.name()).equals(name)) {
                score = 0.5;
                reasons.add("same name");
            } else if (ENTITY_SYNONYMS.getOrDefault(name, List.of()).contains(t.name())) {
                score = 0.35;
                reasons.add("usual type for a " + name.replace('_', ' '));
            } else if (words(t.name()).stream().anyMatch(wanted::contains)) {
                score = 0.1;
                reasons.add("name shares a word");
            }
            Set<String> free = new LinkedHashSet<>();
            properties(t.name()).forEach(o -> free.add(o.property().name()));
            List<PropertyMatch> matched = new ArrayList<>();
            for (List<PropertyMatch> field : candidates) {
                field.stream().filter(m -> free.contains(m.schemaProperty())).findFirst().ifPresent(m -> {
                    matched.add(m);
                    free.remove(m.schemaProperty());
                });
            }
            if (!matched.isEmpty()) {
                score += 0.5 * matched.stream().mapToDouble(PropertyMatch::score).sum() / entity.properties().size();
                reasons.add(matched.size() + " of " + entity.properties().size() + " properties have a counterpart");
            }
            if (score >= 0.15) {
                out.add(new TypeMatch(t.name(), t.description(), round(score), reasons, matched));
            }
        }
        // of equal matches the more general type claims less
        Map<String, Integer> depth = new HashMap<>();
        out.forEach(m -> depth.put(m.type(), lineage(m.type()).size()));
        out.sort(Comparator.comparingDouble(TypeMatch::score).reversed().thenComparing(m -> depth.get(m.type()))
                .thenComparing(TypeMatch::type));
        return out;
    }
}
