package io.joshuasalcedo.semantic.detection;

import io.joshuasalcedo.semantic.model.SemanticType;
import io.joshuasalcedo.valueobject.Found;
import io.joshuasalcedo.valueobject.ValueObject;
import io.joshuasalcedo.valueobject.ValueObject.Type;
import io.joshuasalcedo.valueobject.contact.Email;
import io.joshuasalcedo.valueobject.contact.Link;
import io.joshuasalcedo.valueobject.contact.PhoneNumber;
import io.joshuasalcedo.valueobject.financial.Currency;
import io.joshuasalcedo.valueobject.financial.Money;
import io.joshuasalcedo.valueobject.geo.Coordinates;
import io.joshuasalcedo.valueobject.measurement.Quantity;
import io.joshuasalcedo.valueobject.temporal.CalendarDate;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The only class that knows the value-object library. It maps the library's types to ours and drops the readings
 * that are right for a single trusted value but wrong in prose or samples ("ALL 5" as Albanian lek).
 */
final class ValueObjectAdapter {

    private record Mapping(SemanticType type, double confidence) {}

    private static final Map<Type, Mapping> TYPES = new EnumMap<>(Type.class);

    static {
        map(Type.JWT_TOKEN, SemanticType.SECRET, 0.95);
        map(Type.EMAIL, SemanticType.EMAIL, 0.99);
        map(Type.IBAN, SemanticType.IBAN, 0.99);
        map(Type.MASKED_CARD, SemanticType.CARD_NUMBER, 0.8);
        map(Type.TELEGRAM_ACCOUNT, SemanticType.SOCIAL_HANDLE, 0.7);
        map(Type.LINK, SemanticType.URL, 0.97);
        map(Type.UNIQUE_ID, SemanticType.UUID, 0.99);
        map(Type.MAC_ADDRESS, SemanticType.MAC_ADDRESS, 0.95);
        map(Type.CARD_NUMBER, SemanticType.CARD_NUMBER, 0.95);
        map(Type.IPV4_ADDRESS, SemanticType.IP_ADDRESS, 0.97);
        map(Type.IPV6_ADDRESS, SemanticType.IP_ADDRESS, 0.95);
        map(Type.TIMESTAMP, SemanticType.TIMESTAMP, 0.99);
        map(Type.DATE_TIME_WITH_ZONE, SemanticType.TIMESTAMP, 0.99);
        map(Type.CALENDAR_DATE, SemanticType.DATE, 0.95);
        map(Type.DURATION_NANO, SemanticType.DURATION, 0.9);
        map(Type.SEMANTIC_VERSION, SemanticType.VERSION, 0.8);
        map(Type.COORDINATES, SemanticType.COORDINATES, 0.9);
        map(Type.TIME, SemanticType.TIME, 0.85);
        map(Type.PERCENTAGE, SemanticType.PERCENTAGE, 0.95);
        map(Type.MONEY, SemanticType.MONEY, 0.95);
        map(Type.QUANTITY, SemanticType.QUANTITY, 0.9);
        map(Type.COLOR, SemanticType.COLOR, 0.8);
        map(Type.PHONE_NUMBER, SemanticType.PHONE, 0.9);
        map(Type.PAYMENT_TERMS, SemanticType.PAYMENT_TERMS, 0.8);
        map(Type.FILE_TYPE, SemanticType.FILE_TYPE, 0.6);
        map(Type.DOMAIN_NAME, SemanticType.DOMAIN, 0.7);
        map(Type.TAX_ID, SemanticType.TAX_ID, 0.6);
        map(Type.GTIN, SemanticType.GTIN, 0.6);
        map(Type.TIME_ZONE, SemanticType.TIME_ZONE, 0.8);
        map(Type.FIAT_CURRENCY, SemanticType.CURRENCY, 0.9);
        map(Type.COUNTRY, SemanticType.COUNTRY, 0.85);
        map(Type.LANGUAGE, SemanticType.LANGUAGE, 0.75);
        map(Type.GENDER, SemanticType.GENDER, 0.7);
        map(Type.BIC, SemanticType.BIC, 0.5);
        // CRYPTO_COIN is left out: LINK, SAND and NEAR are words far more often than coins
    }

    private static final Pattern UPPER_CODE = Pattern.compile("(?:^|[^\\p{L}])\\p{Lu}{3,5}(?:$|[^\\p{L}])");
    private static final Pattern IN_AS_A_WORD = Pattern.compile("\\sin\\s+\\p{L}");

    private static final Pattern EYJ = Pattern.compile("(?i)eyj");
    private static final Pattern DIGIT_RUN = Pattern.compile("[\\d,]{60,}");

    private static void map(Type from, SemanticType to, double confidence) {
        TYPES.put(from, new Mapping(to, confidence));
    }

    /** Every reading of the whole text. */
    static List<Match> candidates(String text) {
        List<Match> out = new ArrayList<>();
        for (Type type : ValueObject.candidates(text)) {
            Mapping mapping = TYPES.get(type);
            if (mapping == null) {
                continue;
            }
            double confidence = mapping.confidence();
            switch (type) {
                case FIAT_CURRENCY, BIC -> {
                    if (!text.equals(text.toUpperCase(Locale.ROOT))) {
                        continue;
                    }
                }
                case MONEY -> {
                    if (!UPPER_CODE.matcher(text).find() && text.indexOf('.') < 0) {
                        confidence = 0.4;
                    }
                }
                case COUNTRY, LANGUAGE -> {
                    if (text.length() == 2) {
                        confidence = 0.4;
                    }
                }
                default -> { }
            }
            type.tryParse(text).ifPresent(add(out, mapping.type(), text, 0, confidence));
        }
        return out;
    }

    /** A shape the library looks for in text, and a character or word no match can do without. */
    private record Shape(Type type, Pattern pattern, Predicate<String> possible) {}

    private static final List<Shape> SHAPES = new ArrayList<>();

    /**
     * The library's own scan tries every shape on every text. This does the same in the same order, but first asks
     * whether the text has what the shape needs. A test holds the two to the same answers.
     */
    static {
        Predicate<String> digit = Pattern.compile("[0-9]").asPredicate();
        shape(Type.JWT_TOKEN, t -> EYJ.matcher(t).find());
        shape(Type.EMAIL, t -> t.indexOf('@') >= 0);
        shape(Type.IBAN, Pattern.compile("(?i)[a-z]{2}\\d{2} ?[a-z0-9]{4}").asPredicate());
        shape(Type.MASKED_CARD, Pattern.compile("(?i)[*\\u2022]{4}|x{4}|visa|card|amex|american|discover|jcb|union|diners|maestro").asPredicate().and(digit));
        shape(Type.TELEGRAM_ACCOUNT, t -> t.indexOf('@') >= 0 || t.contains("/"));
        shape(Type.LINK, t -> t.contains("://"));
        shape(Type.UNIQUE_ID, t -> t.length() >= 36 && t.indexOf('-') >= 0);
        shape(Type.MAC_ADDRESS, t -> t.indexOf(':') >= 0 || t.indexOf('-') >= 0);
        shape(Type.CARD_NUMBER, Pattern.compile("\\d{4}[ -]?\\d{4}").asPredicate());
        shape(Type.IPV4_ADDRESS, Pattern.compile("\\d\\.\\d+\\.\\d").asPredicate());
        shape(Type.TIMESTAMP, t -> t.indexOf(':') >= 0 && t.indexOf('-') >= 0);
        shape(Type.DATE_TIME_WITH_ZONE, t -> t.indexOf(':') >= 0 && t.indexOf('-') >= 0);
        shape(Type.IPV6_ADDRESS, t -> t.indexOf(':') != t.lastIndexOf(':'));
        shape(Type.CALENDAR_DATE, digit);
        shape(Type.DURATION_NANO, Pattern.compile("(?i)p\\d|pt").asPredicate());
        shape(Type.SEMANTIC_VERSION, Pattern.compile("\\d\\.\\d+\\.\\d").asPredicate());
        shape(Type.COORDINATES, t -> t.indexOf(',') >= 0 && t.indexOf('.') >= 0 && digit.test(t));
        shape(Type.TIME, t -> t.indexOf(':') >= 0);
        shape(Type.PERCENTAGE, t -> t.indexOf('%') >= 0);
        shape(Type.MONEY, digit);
        shape(Type.QUANTITY, digit);
        shape(Type.COLOR, t -> t.indexOf('#') >= 0 || t.indexOf('(') >= 0);
        shape(Type.PHONE_NUMBER, t -> t.indexOf('+') >= 0);
    }

    private static void shape(Type type, Predicate<String> possible) {
        SHAPES.add(new Shape(type, Pattern.compile("(?<![\\p{L}\\p{N}_@#/:.+\\-])(?:" + type.shape()
                + ")(?![\\p{L}\\p{N}_@#/:\\-]|\\.[\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE), possible));
    }

    /** What {@code ValueObject.scan} finds, as the library's own types. */
    static List<Found> library(String text) {
        List<Found> found = new ArrayList<>();
        BitSet claimed = new BitSet(text.length());
        for (Shape shape : SHAPES) {
            if (!shape.possible().test(text)) {
                continue;
            }
            Matcher m = shape.pattern().matcher(text);
            while (m.find()) {
                int next = claimed.nextSetBit(m.start());
                if (next >= 0 && next < m.end()) {
                    continue;
                }
                shape.type().tryParse(m.group()).ifPresent(value -> {
                    claimed.set(m.start(), m.end());
                    found.add(new Found(shape.type(), value, m.group(), m.start(), m.end(), shape.type().shape()));
                });
            }
        }
        found.sort(Comparator.comparingInt(Found::start));
        return found;
    }

    /** Every value inside the text. */
    static List<Match> scan(String text) {
        List<Match> out = new ArrayList<>();
        // no number is this long, and the library's number patterns take quadratic time on such runs
        String safe = DIGIT_RUN.matcher(text).replaceAll(m -> "_".repeat(m.group().length()));
        for (Found found : library(safe)) {
            Mapping mapping = TYPES.get(found.type());
            if (mapping == null) {
                continue;
            }
            if (found.type() == Type.MONEY && !UPPER_CODE.matcher(found.text()).find()) {
                continue; // "try 20", "all 5": words that are also currency codes
            }
            if (found.type() == Type.QUANTITY && found.text().endsWith(" in")
                    && IN_AS_A_WORD.matcher(text).region(found.end() - 3, text.length()).lookingAt()) {
                continue; // "10 in stock"
            }
            add(out, mapping.type(), found.text(), found.start(), mapping.confidence()).accept(found.value());
        }
        return out;
    }

    private static java.util.function.Consumer<ValueObject> add(List<Match> out, SemanticType type, String text,
                                                                int start, double confidence) {
        return value -> {
            Map<String, String> parts = new LinkedHashMap<>();
            String normalized = normalize(type, value, text, parts);
            out.add(new Match(type, text, start, start + text.length(), normalized, parts, confidence, null));
        };
    }

    private static String normalize(SemanticType type, ValueObject value, String text, Map<String, String> parts) {
        switch (value) {
            case Money m -> {
                parts.put("amount", m.amount().toPlainString());
                parts.put("currency", m.currency().code());
                return m.amount().toPlainString() + " " + m.currency().code();
            }
            case Quantity q -> {
                parts.put("amount", q.amount().toPlainString());
                parts.put("unit", q.unit().toString());
                return q.toString();
            }
            case Coordinates c -> {
                parts.put("latitude", String.valueOf(c.latitude()));
                parts.put("longitude", String.valueOf(c.longitude()));
                return c.latitude() + "," + c.longitude();
            }
            case PhoneNumber p -> {
                parts.put("countryCode", p.countryCode());
                parts.put("nationalNumber", p.nationalNumber());
                return p.toE164();
            }
            case Email e -> {
                int at = text.lastIndexOf('@');
                parts.put("local", text.substring(0, at));
                parts.put("domain", text.substring(at + 1).toLowerCase(Locale.ROOT));
                return text.substring(0, at + 1) + text.substring(at + 1).toLowerCase(Locale.ROOT);
            }
            case Link l -> {
                parts.put("scheme", l.scheme());
                if (l.host() != null) {
                    parts.put("host", l.host());
                }
                return l.value();
            }
            case CalendarDate d -> {
                return d.value().toString();
            }
            case Currency c -> {
                parts.put("name", c.displayName());
                return c.code();
            }
            default -> {
                // the library prints these masked; a masked value is not a normalization
                return type == SemanticType.CARD_NUMBER ? text.replaceAll("[ -]", "")
                        : type == SemanticType.SECRET ? text : value.toString();
            }
        }
    }
}
