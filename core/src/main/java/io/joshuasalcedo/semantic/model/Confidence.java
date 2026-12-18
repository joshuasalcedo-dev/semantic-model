package io.joshuasalcedo.semantic.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * How far the evidence goes. The score is {@code support * n / (n + 4)}: the share of usable values that agree, held
 * down while there are few of them. It is a heuristic for ranking, not a probability.
 */
public record Confidence(double score) {

    public static Confidence of(double support, long observations) {
        double raw = support * observations / (observations + 4.0);
        return new Confidence(BigDecimal.valueOf(raw).setScale(3, RoundingMode.HALF_UP).doubleValue());
    }

    public String level() {
        return score >= 0.85 ? "high" : score >= 0.6 ? "medium" : "low";
    }

    public static int rank(String level) {
        return switch (level) {
            case "high" -> 3;
            case "medium" -> 2;
            default -> 1;
        };
    }
}
