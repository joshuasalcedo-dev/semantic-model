package io.joshuasalcedo.semantic.ports;

import java.util.List;
import java.util.ServiceLoader;

/** The extractors to use, in order; the first that accepts a file reads it. */
public record Extractors(List<TextExtractor> all) {

    public static final Extractors NONE = new Extractors(List.of());

    public Extractors {
        all = List.copyOf(all);
    }

    public static Extractors of(TextExtractor... extractors) {
        return new Extractors(List.of(extractors));
    }

    /** Those on the class path. */
    public static Extractors installed() {
        return new Extractors(ServiceLoader.load(TextExtractor.class, Extractors.class.getClassLoader()).stream()
                .map(ServiceLoader.Provider::get).toList());
    }

    /** @return the one for this file, or null */
    public TextExtractor find(byte[] start, String fileName) {
        return all.stream().filter(e -> e.accepts(start, fileName)).findFirst().orElse(null);
    }
}
