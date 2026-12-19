package io.joshuasalcedo.semantic.detection;

import io.joshuasalcedo.semantic.model.SemanticType;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognises values, alone or inside text. The value-object library does most of it; the rules here cover what it
 * leaves out: currency symbols, national phone numbers, street addresses, business identifiers, secrets, dates
 * relative to now, and timestamps with no zone.
 */
public final class Recognizer {

    /** Longer strings are prose or payloads, not one value. */
    private static final int MAX_VALUE = 400;

    /** Some patterns take quadratic time, so long lines are searched in pieces, cut at a space where there is one. */
    private static final int WINDOW = 2_000;

    private record Rule(SemanticType type, Pattern scan, Pattern whole, double confidence, String note,
                        BiFunction<Matcher, Map<String, String>, String> normalize) {}

    private static final List<Rule> RULES = new ArrayList<>();

    private static final String MONTH = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*";
    private static final String WEEKDAY = "(?:mon|tues|wednes|thurs|fri|satur|sun)day";
    private static final Pattern ISO_DATE = Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})");
    private static final Pattern NUMERIC_DATE = Pattern.compile("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4}|\\d{2})");
    private static final Map<String, String> SYMBOLS = Map.of("€", "EUR", "£", "GBP", "₱", "PHP", "₹", "INR",
            "₩", "KRW", "₫", "VND", "US$", "USD", "A$", "AUD", "C$", "CAD", "HK$", "HKD");
    private static final Set<String> NOT_IDENTIFIERS = Set.of("ISO", "UTF", "SHA", "RFC", "AES", "RSA", "HTTP",
            "COVID", "MD", "TLS", "IPV", "BASE", "WINDOWS", "JAVA", "AM", "PM");
    private static final Map<String, String> UNITS = units();

    static {
        rule(SemanticType.SECRET, "-----BEGIN [A-Z ]*PRIVATE KEY-----"
                + "|\\b(?:sk|pk|rk)[-_](?:live|test)?[-_]?[A-Za-z0-9]{12,}|\\bAKIA[0-9A-Z]{16}\\b"
                + "|\\bgh[pousr]_[A-Za-z0-9]{20,}|\\bxox[abprs]-[A-Za-z0-9-]{10,}|\\bAIza[0-9A-Za-z_-]{30,}"
                + "|\\b(?i:bearer)\\s+[A-Za-z0-9._~+/=-]{12,}"
                + "|\\b(?i:password|passwd|secret|token|api[_-]?key)\\s*[=:]\\s*\\S{4,}", 0.9, null, (m, p) -> null);
        rule(SemanticType.TIMESTAMP, edge("\\d{4}-\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?"
                + "(?![+Z\\d:.]|\\s?[+-]\\d)"), 0.9, "no time zone", (m, p) -> {
            p.put("zone", "unspecified");
            return LocalDateTime.parse(m.group().replace(' ', 'T')).toString();
        });
        rule(SemanticType.MONEY, "(?<![\\p{L}\\p{N}])((?:US|A|C|HK)\\$|[$€£¥₱₹₩₫])\\s?"
                + "(-?(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d+)?)(?![\\d,.]*\\d)", 0.9, null, (m, p) -> {
            String amount = m.group(2).replace(",", "");
            p.put("amount", amount);
            String code = SYMBOLS.get(m.group(1));
            p.put("currency", code == null ? "ambiguous" : code);
            p.put("symbol", m.group(1));
            return code == null ? null : amount + " " + code;
        });
        rule(SemanticType.PHONE, "(?<![\\p{L}\\p{N}+.-])(?:\\(\\d{3}\\)\\s?|\\d{3}[.-])\\d{3}[ .-]\\d{4}(?![\\d-])"
                + "|(?<![\\p{L}\\p{N}+.-])09\\d{2}[ -]?\\d{3}[ -]?\\d{4}(?![\\d-])", 0.75,
                "national format: the country is not known", (m, p) -> {
            p.put("nationalNumber", m.group().replaceAll("\\D", ""));
            return null;
        });
        rule(SemanticType.ADDRESS, edge("\\d{1,6}[A-Za-z]?\\s(?:\\p{Lu}[\\p{L}'.]{0,30}\\s|\\d{1,3}(?:st|nd|rd|th)\\s){1,4}"
                + "(?:Street|St|Avenue|Ave|Road|Rd|Boulevard|Blvd|Lane|Ln|Drive|Dr|Court|Ct|Way|Highway|Hwy|Place|Pl)\\b\\.?"
                + "(?:,\\s*(?:Apt|Suite|Unit|Floor)\\.?\\s?[\\w-]{1,8})?(?:,\\s*\\p{Lu}[\\p{L} .]{1,40}){0,3}"
                + "(?:\\s\\d{4,5}(?:-\\d{4})?)?"), 0.75, "recognised by its street line only",
                (m, p) -> m.group().replaceAll("\\s+", " "));
        rule(SemanticType.BUSINESS_ID, "(?<![\\p{L}\\p{N}_/-])(?:((?:[A-Z]{3,8}(?=[-/#])|[A-Z]{2}(?=[-/#](?:[A-Z0-9]{1,6}-)?\\d\\d)))[-/#](?:[A-Z0-9]{1,6}-)?\\d+(?:-\\d+)*|([A-Z]{2,5})\\d{4,12})"
                + "(?![\\p{L}\\p{N}_-])", 0.7, "shape only: a prefix and a number", (m, p) -> {
            p.put("prefix", m.group(1) != null ? m.group(1) : m.group(2));
            return m.group();
        });
        rule(SemanticType.RELATIVE_DATE, "(?i)" + edge("(?:today|tomorrow|yesterday|tonight|(?:next|last|this)\\s(?:week|month|year|"
                + WEEKDAY + ")|" + WEEKDAY + "|in\\s\\d{1,3}\\s(?:day|week|month)s?)"), 0.8,
                "depends on when it was written", (m, p) -> null);
        RULES.add(new Rule(SemanticType.DATE, null, Pattern.compile("(?i)" + MONTH + "\\.?\\s\\d{1,2}"), 0.6,
                "no year", (m, p) -> null));
    }

    /** {@code token=1234}: no pattern above for a secret matches less. */
    private static final int SHORTEST_SECRET = 10;

    private Recognizer() {}

    private static String edge(String regex) {
        return "(?<![\\p{L}\\p{N}_-])" + regex + "(?![\\p{L}\\p{N}_])";
    }

    private static void rule(SemanticType type, String regex, double confidence, String note,
                             BiFunction<Matcher, Map<String, String>, String> normalize) {
        Pattern p = Pattern.compile(regex);
        RULES.add(new Rule(type, p, p, confidence, note, normalize));
    }

    /** Every reading of the text as one whole value, the likeliest first. Empty when nothing fits. */
    public static List<Match> identify(String text) {
        String value = text.strip();
        if (value.isEmpty() || value.length() > MAX_VALUE) {
            return List.of();
        }
        List<Match> out = new ArrayList<>();
        String unit = UNITS.get(value);
        if (unit != null) {
            out.add(new Match(SemanticType.MEASUREMENT_UNIT, value, 0, value.length(), unit, Map.of(), 0.9, null));
        }
        for (Rule rule : RULES) {
            Matcher m = rule.whole().matcher(value);
            if (m.matches()) {
                match(rule, m, 0).ifPresent(out::add);
            }
        }
        for (Match m : ValueObjectAdapter.candidates(value)) {
            checkDate(m).ifPresent(out::add);
        }
        out.sort(Comparator.comparingDouble(Match::confidence).reversed());
        List<Match> distinct = new ArrayList<>();
        for (Match m : out) {
            if (distinct.stream().noneMatch(d -> d.type() == m.type())) {
                distinct.add(m);
            }
        }
        return distinct;
    }

    /** The text read as one given type, or empty when it is not one. */
    public static Optional<Match> parseAs(SemanticType type, String text) {
        return identify(text).stream().filter(m -> m.type() == type).findFirst();
    }

    /** Every value in the text, in order, none overlapping: the longer reading keeps the span, then the surer one. */
    public static List<Match> scan(String text) {
        if (text.length() <= WINDOW) {
            return window(text);
        }
        List<Match> out = new ArrayList<>();
        for (int from = 0; from < text.length(); ) {
            int to = Math.min(text.length(), from + WINDOW);
            if (to < text.length()) {
                int space = to;
                while (space > from + WINDOW / 2 && !Character.isWhitespace(text.charAt(space - 1))) {
                    space--;
                }
                to = space > from + WINDOW / 2 ? space : Character.isHighSurrogate(text.charAt(to - 1)) ? to - 1 : to;
            }
            int offset = from;
            window(text.substring(from, to)).forEach(m -> out.add(m.at(offset)));
            from = to;
        }
        return List.copyOf(out);
    }

    /** Whether there is a secret in the text. Much cheaper than {@link #scan} when nothing else matters. */
    public static boolean holdsSecret(String text) {
        if (text.length() < SHORTEST_SECRET) {
            return false;
        }
        for (Rule rule : RULES) {
            if (rule.type() == SemanticType.SECRET && rule.scan().matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static List<Match> window(String text) {
        if (text.isBlank()) {
            return List.of();
        }
        List<Match> all = new ArrayList<>();
        for (Rule rule : RULES) {
            if (rule.scan() == null || !possible(rule.type(), text)) {
                continue;
            }
            Matcher m = rule.scan().matcher(text);
            while (m.find()) {
                match(rule, m, 0).ifPresent(all::add);
            }
        }
        for (Match m : ValueObjectAdapter.scan(text)) {
            checkDate(m).ifPresent(all::add);
        }
        // a secret wins over anything inside it; then the longer reading, then the surer one
        all.sort(Comparator.comparing((Match m) -> m.type() != SemanticType.SECRET)
                .thenComparing(m -> m.start() - m.end()).thenComparing(m -> -m.confidence()));
        java.util.TreeMap<Integer, Match> kept = new java.util.TreeMap<>();
        for (Match m : all) {
            var before = kept.lowerEntry(m.end());
            if (before == null || before.getValue().end() <= m.start()) {
                kept.put(m.start(), m);
            }
        }
        return List.copyOf(kept.values());
    }

    /** Whether the text has a character the type cannot do without: cheaper than trying its pattern everywhere. */
    private static boolean possible(SemanticType type, String text) {
        return switch (type) {
            case MONEY -> text.chars().anyMatch(c -> "$€£¥₱₹₩₫".indexOf(c) >= 0);
            case TIMESTAMP -> text.indexOf(':') >= 0 && text.indexOf('-') >= 0;
            case ADDRESS -> text.chars().anyMatch(Character::isWhitespace) && text.chars().anyMatch(c -> c >= '0' && c <= '9');
            default -> true;
        };
    }

    private static Optional<Match> match(Rule rule, Matcher m, int offset) {
        Map<String, String> parts = new LinkedHashMap<>();
        String normalized;
        try {
            normalized = rule.normalize().apply(m, parts);
        } catch (DateTimeException e) {
            return Optional.empty(); // the shape of a date, but no such day
        }
        if (NOT_IDENTIFIERS.contains(parts.getOrDefault("prefix", ""))) {
            return Optional.empty();
        }
        String note = "ambiguous".equals(parts.get("currency")) ? "the symbol is used by several currencies" : rule.note();
        return Optional.of(new Match(rule.type(), m.group(), m.start(), m.end(), normalized, parts,
                rule.confidence(), note).at(offset));
    }

    /** 01/02/2026 is two different days and 2026-02-31 is none; the library picks one for both, this does not. */
    private static Optional<Match> checkDate(Match match) {
        if (match.type() != SemanticType.DATE) {
            return Optional.of(match);
        }
        Matcher iso = ISO_DATE.matcher(match.text());
        if (iso.matches()) {
            return day(iso.group(1), iso.group(2), iso.group(3)).map(d -> match);
        }
        Matcher m = NUMERIC_DATE.matcher(match.text());
        if (!m.matches()) {
            return Optional.of(match);
        }
        String year = m.group(3).length() == 2 ? "20" + m.group(3) : m.group(3);
        Optional<LocalDate> dayFirst = day(year, m.group(2), m.group(1));
        Optional<LocalDate> monthFirst = day(year, m.group(1), m.group(2));
        if (dayFirst.isEmpty() && monthFirst.isEmpty()) {
            return Optional.empty();
        }
        if (dayFirst.isEmpty() || monthFirst.isEmpty() || dayFirst.equals(monthFirst)) {
            return Optional.of(match);
        }
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("dayFirst", dayFirst.get().toString());
        parts.put("monthFirst", monthFirst.get().toString());
        return Optional.of(new Match(match.type(), match.text(), match.start(), match.end(), null, parts, 0.7,
                "day and month order is ambiguous"));
    }

    private static Optional<LocalDate> day(String year, String month, String day) {
        try {
            return Optional.of(LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day)));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private static Map<String, String> units() {
        Map<String, String> units = new LinkedHashMap<>();
        for (String unit : ("kg=kilogram g=gram mg=milligram lb=pound lbs=pound oz=ounce t=tonne km=kilometre m=metre "
                + "cm=centimetre mm=millimetre ft=foot mi=mile yd=yard L=litre l=litre mL=millilitre ml=millilitre "
                + "gal=gallon m2=square-metre m3=cubic-metre sqm=square-metre kWh=kilowatt-hour W=watt kW=kilowatt "
                + "V=volt A=ampere Hz=hertz °C=degree-celsius °F=degree-fahrenheit KB=kilobyte MB=megabyte GB=gigabyte "
                + "TB=terabyte pcs=piece hrs=hour hr=hour min=minute psi=pound-per-square-inch bar=bar rpm=revolutions-per-minute")
                .split(" ")) {
            units.put(unit.substring(0, unit.indexOf('=')), unit.substring(unit.indexOf('=') + 1));
        }
        return units;
    }

    /** Types {@code identify} and {@code scan} can recognise, for error messages and the manifest. */
    public static List<String> supported() {
        return java.util.Arrays.stream(SemanticType.values()).map(SemanticType::id)
                .sorted(Comparator.comparing(s -> s.toLowerCase(Locale.ROOT))).toList();
    }
}
