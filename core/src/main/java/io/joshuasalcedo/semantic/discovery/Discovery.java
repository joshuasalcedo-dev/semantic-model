package io.joshuasalcedo.semantic.discovery;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.FormatDetector;
import io.joshuasalcedo.semantic.adapters.Input;
import io.joshuasalcedo.semantic.adapters.Readers;
import io.joshuasalcedo.semantic.model.Sampling;
import io.joshuasalcedo.semantic.profiling.CollectionProfile;
import java.util.Map;

/** Reads an input's records once and profiles every collection in it. */
public final class Discovery {

    /**
     * @param size   records to look at per collection, or null for all
     * @param method {@code head} stops after the first ones; {@code reservoir} reads everything and keeps an even
     *               sample, the same one every run
     */
    public record Sample(Integer size, String method) {
        public static final Sample ALL = new Sample(null, "head");
    }

    /** @param collections by name; the only collection of an input without names is under {@code ""} */
    public record Result(Map<String, CollectionProfile> collections, Sampling sampling, long rejected) {}

    private Discovery() {}

    public static Result run(Input input, FormatDetector.Detected detected, Readers.Options options, Sample sample,
                             Diagnostics diagnostics) {
        return run(input, detected, options, sample, diagnostics, Observer.NONE);
    }

    public static Result run(Input input, FormatDetector.Detected detected, Readers.Options options, Sample sample,
                             Diagnostics diagnostics, Observer observer) {
        Collector collector = new Collector(options.limits(), sample, false, observer);
        Readers.read(input, detected, options, diagnostics, collector);
        return collector.finish(input.truncated() || diagnostics.count("recovered") > 0, diagnostics);
    }
}
