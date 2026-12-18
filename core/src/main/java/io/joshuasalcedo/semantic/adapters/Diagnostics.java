package io.joshuasalcedo.semantic.adapters;

import io.joshuasalcedo.semantic.model.Diagnostic;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Collects diagnostics; repeats of one code are listed a few times and then only counted. */
public final class Diagnostics {

    private static final int PER_CODE = 10;

    private final List<Diagnostic> items = new ArrayList<>();
    private final Map<String, Integer> counts = new LinkedHashMap<>();

    public void add(Diagnostic diagnostic) {
        if (counts.merge(diagnostic.code(), 1, Integer::sum) <= PER_CODE) {
            items.add(diagnostic);
        }
    }

    public void info(String code, String message) {
        add(Diagnostic.info(code, message));
    }

    public void warning(String code, String message, String location) {
        add(Diagnostic.warning(code, message, location));
    }

    public int count(String code) {
        return counts.getOrDefault(code, 0);
    }

    public List<Diagnostic> all() {
        List<Diagnostic> out = new ArrayList<>(items);
        counts.forEach((code, n) -> {
            if (n > PER_CODE) {
                out.add(Diagnostic.info(code, (n - PER_CODE) + " more of these"));
            }
        });
        return out;
    }
}
