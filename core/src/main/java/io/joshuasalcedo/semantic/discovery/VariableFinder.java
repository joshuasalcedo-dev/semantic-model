package io.joshuasalcedo.semantic.discovery;

import io.joshuasalcedo.semantic.detection.Match;
import io.joshuasalcedo.semantic.detection.Recognizer;
import io.joshuasalcedo.semantic.model.Confidence;
import io.joshuasalcedo.semantic.model.SemanticType;
import io.joshuasalcedo.semantic.model.VariableDefinition;
import io.joshuasalcedo.semantic.model.VariableDefinition.Span;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds what changes between repeated messages. Messages are split into words, with recognised values kept whole;
 * similar ones are grouped; the words every message of a group shares, in order, are its stable text, and what lies
 * between them are variables.
 */
public final class VariableFinder {

    /** A template's parts in order: literal text, or the index of a variable. */
    public sealed interface Part {
        record Text(String text) implements Part {}

        record Slot(int variable) implements Part {}
    }

    /** @param messages positions of the messages it covers, from 1 */
    public record Template(List<Integer> messages, List<Part> parts, List<VariableDefinition> variables, boolean rebuilds) {}

    private record Token(String text, int start, int end, SemanticType type) {}

    /** Messages that share an ordered set of tokens. */
    private static final class Group {
        private final List<Integer> members = new ArrayList<>();
        private List<String> stable;

        Group(int member, List<String> tokens) {
            members.add(member);
            stable = tokens;
        }
    }

    private static final Pattern TOKEN = Pattern.compile(
            "[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}\\p{IsThai}]|[\\p{L}\\p{M}\\p{N}_]+(?:['’-][\\p{L}\\p{M}\\p{N}_]+)*|\\s+|.",
            Pattern.DOTALL);
    private static final int MAX_TOKENS = 600;
    private static final int MAX_GROUPS = 200;
    private static final double SIMILAR = 0.5;
    private static final Set<String> GREETINGS = Set.of("hello", "hi", "dear", "hey", "hola", "bonjour", "kumusta", "hallo", "ciao");
    private static final Set<String> SKIP = Set.of("is", "are", "was", "the", "a", "an", "your", "our", "my", "of", "to", "on",
            "at", "by", "for", "in", "has", "have", "been", "be", "with", "and", "from", "number", "no", "will", "this", "that");

    private final List<String> messages;
    private final List<List<Token>> tokens = new ArrayList<>();

    private VariableFinder(List<String> messages) {
        this.messages = messages;
    }

    public static List<Template> find(List<String> messages) {
        return new VariableFinder(messages).run();
    }

    private List<Template> run() {
        List<Group> groups = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            List<Token> split = split(messages.get(i));
            tokens.add(split);
            List<String> words = split.stream().map(Token::text).toList();
            Group best = null;
            List<String> common = null;
            double bestScore = SIMILAR;
            Set<String> bag = new HashSet<>(words);
            for (Group g : groups) {
                long mostShared = g.stable.stream().filter(w -> Character.isLetterOrDigit(w.codePointAt(0)) && bag.contains(w)).count();
                if (mostShared < bestScore * Math.max(weight(g.stable), weight(words))) {
                    continue; // cannot be similar enough, whatever the order
                }
                List<String> shared = common(g.stable, words);
                double score = weight(shared) / (double) Math.max(1, Math.max(weight(g.stable), weight(words)));
                if (score >= bestScore && score > 0) {
                    best = g;
                    bestScore = score;
                    common = shared;
                }
            }
            if (best != null) {
                best.members.add(i);
                best.stable = common;
            } else if (groups.size() < MAX_GROUPS) {
                groups.add(new Group(i, words));
            }
        }
        return groups.stream().sorted((a, b) -> b.members.size() - a.members.size()).map(this::template).toList();
    }

    /** Words, spaces and punctuation; a recognised value (a date, INV-123) is one token. */
    private static List<Token> split(String message) {
        List<Token> out = new ArrayList<>();
        int at = 0;
        for (Match m : Recognizer.scan(message)) {
            words(message, at, m.start(), out);
            out.add(new Token(m.text(), m.start(), m.end(), m.type()));
            at = m.end();
        }
        words(message, at, message.length(), out);
        return out.size() > MAX_TOKENS ? out.subList(0, MAX_TOKENS) : out;
    }

    private static void words(String message, int from, int to, List<Token> out) {
        Matcher m = TOKEN.matcher(message).region(from, to);
        while (m.find()) {
            out.add(new Token(m.group(), m.start(), m.end(), null));
        }
    }

    private static long weight(List<String> words) {
        return words.stream().filter(w -> Character.isLetterOrDigit(w.codePointAt(0))).count();
    }

    /** The longest common subsequence. */
    private static List<String> common(List<String> a, List<String> b) {
        int[][] best = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                best[i][j] = a.get(i).equals(b.get(j)) ? best[i + 1][j + 1] + 1 : Math.max(best[i + 1][j], best[i][j + 1]);
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = 0, j = 0; i < a.size() && j < b.size(); ) {
            if (a.get(i).equals(b.get(j))) {
                out.add(a.get(i++));
                j++;
            } else if (best[i + 1][j] >= best[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
        return out;
    }

    private Template template(Group group) {
        List<Integer> numbers = group.members.stream().map(i -> i + 1).toList();
        if (group.members.size() == 1) {
            return single(group.members.getFirst(), numbers);
        }
        List<String> stable = anchors(group);
        // cuts[m][g]: where gap g starts and ends in message m
        int[][][] cuts = new int[group.members.size()][][];
        for (int m = 0; m < cuts.length; m++) {
            cuts[m] = gaps(tokens.get(group.members.get(m)), stable, messages.get(group.members.get(m)).length());
        }
        List<Part> parts = new ArrayList<>();
        List<VariableDefinition> variables = new ArrayList<>();
        Map<List<String>, Integer> sameValues = new HashMap<>();
        StringBuilder literal = new StringBuilder();
        for (int gap = 0; gap <= stable.size(); gap++) {
            List<Span> spans = new ArrayList<>();
            for (int m = 0; m < cuts.length; m++) {
                int message = group.members.get(m);
                spans.add(span(message, messages.get(message), cuts[m][gap][0], cuts[m][gap][1]));
            }
            if (spans.stream().anyMatch(s -> !s.text().isEmpty())) {
                flush(literal, parts);
                List<String> values = spans.stream().map(Span::text).toList();
                Integer same = sameValues.get(values);
                int index = same != null ? same : variables.size();
                if (same == null) {
                    sameValues.put(values, index);
                    variables.add(variable(spans, parts, variables, group.members.size()));
                } else {
                    VariableDefinition v = variables.get(same);
                    List<Span> all = new ArrayList<>(v.spans());
                    all.addAll(spans);
                    variables.set(same, new VariableDefinition(v.name(), v.type(), v.resolved(), v.optional(),
                            v.distinct(), v.confidence(), all));
                }
                parts.add(new Part.Slot(index));
            }
            if (gap < stable.size()) {
                literal.append(stable.get(gap));
            }
        }
        flush(literal, parts);
        return new Template(numbers, parts, variables, rebuilds(numbers, parts, variables));
    }

    /**
     * Stable tokens worth anchoring on. A space or comma that happens to line up between two changing words would cut
     * one value ("Maria Santos") in two, so punctuation only counts next to a stable word or at the end.
     */
    private List<String> anchors(Group group) {
        List<String> stable = group.stable;
        while (true) {
            boolean[] open = new boolean[stable.size() + 1];
            for (int member : group.members) {
                int[][] gaps = gaps(tokens.get(member), stable, messages.get(member).length());
                for (int g = 0; g < open.length; g++) {
                    open[g] |= gaps[g][1] > gaps[g][0];
                }
            }
            int weak = -1;
            for (int i = 0; i < stable.size() && weak < 0; i++) {
                boolean word = Character.isLetterOrDigit(stable.get(i).codePointAt(0));
                if (!word && open[i] && open[i + 1] && i + 1 < stable.size() && stable.get(i).isBlank()) {
                    weak = i;
                }
            }
            if (weak < 0) {
                return stable;
            }
            stable = new ArrayList<>(stable);
            stable.remove(weak);
        }
    }

    private static void flush(StringBuilder literal, List<Part> parts) {
        if (!literal.isEmpty()) {
            parts.add(new Part.Text(literal.toString()));
            literal.setLength(0);
        }
    }

    private static int[][] gaps(List<Token> message, List<String> stable, int length) {
        int[][] gaps = new int[stable.size() + 1][2];
        int at = 0;
        int from = 0;
        for (int s = 0; s < stable.size(); s++) {
            while (!message.get(at).text().equals(stable.get(s))) {
                at++;
            }
            gaps[s] = new int[]{from, message.get(at).start()};
            from = message.get(at++).end();
        }
        gaps[stable.size()] = new int[]{from, length};
        return gaps;
    }

    private static Span span(int message, String text, int start, int end) {
        return new Span(message + 1, text.codePointCount(0, start), text.codePointCount(0, end), text.substring(start, end));
    }

    /** One message shows no change, so its recognised values are the only candidates. */
    private Template single(int message, List<Integer> numbers) {
        String text = messages.get(message);
        List<Part> parts = new ArrayList<>();
        List<VariableDefinition> variables = new ArrayList<>();
        int at = 0;
        for (Match m : Recognizer.scan(text)) {
            if (m.start() > at) {
                parts.add(new Part.Text(text.substring(at, m.start())));
            }
            variables.add(variable(List.of(span(message, text, m.start(), m.end())), parts, variables, 1));
            parts.add(new Part.Slot(variables.size() - 1));
            at = m.end();
        }
        if (at < text.length()) {
            parts.add(new Part.Text(text.substring(at)));
        }
        return new Template(numbers, parts, variables, rebuilds(numbers, parts, variables));
    }

    private static VariableDefinition variable(List<Span> spans, List<Part> before, List<VariableDefinition> existing, int messages) {
        List<String> filled = spans.stream().map(Span::text).filter(s -> !s.isBlank()).toList();
        Map<SemanticType, Integer> types = new java.util.EnumMap<>(SemanticType.class);
        for (String value : filled) {
            Recognizer.identify(value).stream().filter(m -> m.confidence() >= 0.6).findFirst()
                    .ifPresent(m -> types.merge(m.type(), 1, Integer::sum));
        }
        SemanticType type = null;
        int agree = 0;
        Set<SemanticType> dates = Set.of(SemanticType.DATE, SemanticType.RELATIVE_DATE);
        if (!filled.isEmpty() && types.size() == 1 && types.values().iterator().next() == filled.size()) {
            type = types.keySet().iterator().next();
            agree = filled.size();
        } else if (types.size() == 2 && types.keySet().equals(dates)
                && types.values().stream().mapToInt(i -> i).sum() == filled.size()) {
            type = SemanticType.DATE; // "tomorrow" in one message, 2026-01-31 in another
            agree = filled.size();
        }
        Boolean resolved = type != null && dates.contains(type) ? !types.containsKey(SemanticType.RELATIVE_DATE) : null;
        long distinct = new HashSet<>(filled).size();
        double support = messages == 1 ? 0.5 : (double) distinct / Math.max(1, filled.size());
        String name = name(type, before);
        Set<String> used = new LinkedHashSet<>(existing.stream().map(VariableDefinition::name).toList());
        String unique = name;
        for (int i = 2; used.contains(unique); i++) {
            unique = name + i;
        }
        Confidence confidence = Confidence.of(Math.min(1, support * 0.7 + (agree > 0 ? 0.3 : 0)), messages);
        return new VariableDefinition(unique, type, resolved, filled.size() < spans.size(), distinct, confidence, spans);
    }

    /** From the words before it: after a greeting a customer's name, after "invoice" its number, after "due" its date. */
    private static String name(SemanticType type, List<Part> before) {
        List<String> words = new ArrayList<>();
        if (!before.isEmpty() && before.getLast() instanceof Part.Text t) {
            Matcher m = Pattern.compile("[\\p{L}\\p{M}]+").matcher(t.text());
            while (m.find()) {
                words.add(m.group().toLowerCase(Locale.ROOT));
            }
        }
        if (!words.isEmpty() && GREETINGS.contains(words.getLast())) {
            return "customerName";
        }
        String noun = null;
        for (int i = words.size() - 1; i >= 0 && noun == null; i--) {
            noun = SKIP.contains(words.get(i)) || words.get(i).length() < 2 ? null : words.get(i);
        }
        String suffix = type == null ? "" : switch (type) {
            case DATE, RELATIVE_DATE -> "Date";
            case BUSINESS_ID -> "Number";
            case MONEY -> "Amount";
            case TIMESTAMP, TIME -> "Time";
            default -> io.joshuasalcedo.semantic.model.Names.pascal(type.id());
        };
        if (noun == null) {
            return suffix.isEmpty() ? "value" : Character.toLowerCase(suffix.charAt(0)) + suffix.substring(1);
        }
        return noun.endsWith(suffix.toLowerCase(Locale.ROOT)) ? noun : noun + (suffix.isEmpty() ? "Value" : suffix);
    }

    /** Puts each message back together from the template and its values. */
    private boolean rebuilds(List<Integer> numbers, List<Part> parts, List<VariableDefinition> variables) {
        for (int m = 0; m < numbers.size(); m++) {
            int message = numbers.get(m);
            StringBuilder out = new StringBuilder();
            int members = numbers.size();
            for (Part part : parts) {
                switch (part) {
                    case Part.Text t -> out.append(t.text());
                    case Part.Slot s -> out.append(variables.get(s.variable()).spans().get(m % members).text());
                }
            }
            if (!out.toString().contentEquals(messages.get(message - 1))) {
                return false;
            }
        }
        return true;
    }
}
