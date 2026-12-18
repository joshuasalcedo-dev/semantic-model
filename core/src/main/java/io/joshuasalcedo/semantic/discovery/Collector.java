package io.joshuasalcedo.semantic.discovery;

import io.joshuasalcedo.semantic.adapters.Diagnostics;
import io.joshuasalcedo.semantic.adapters.InputException;
import io.joshuasalcedo.semantic.adapters.Limits;
import io.joshuasalcedo.semantic.adapters.RecordSink;
import io.joshuasalcedo.semantic.model.Datum;
import io.joshuasalcedo.semantic.model.Sampling;
import io.joshuasalcedo.semantic.profiling.CollectionProfile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Profiles records as they arrive, all of them or a sample. */
final class Collector implements RecordSink {

    private static final class Reservoir {
        private final List<Datum> kept = new ArrayList<>();
        private final Random random = new Random(20260101L); // the same sample every run
        private long seen;

        void offer(Datum record, int size) {
            seen++;
            if (kept.size() < size) {
                kept.add(record);
                return;
            }
            long at = random.nextLong(seen);
            if (at < size) {
                kept.set((int) at, record);
            }
        }
    }

    private final Limits limits;
    private final Discovery.Sample sample;
    private final boolean reservoir;
    /** Whether records after a full head sample may belong to another collection, so reading has to go on. */
    private final boolean several;
    private final Observer observer;
    private final Map<String, CollectionProfile> collections = new LinkedHashMap<>();
    private final Map<String, Reservoir> reservoirs = new LinkedHashMap<>();
    /** The file being read, when the input is a folder. */
    private String file;
    private long read;
    private boolean full;
    private boolean enough;

    Collector(Limits limits, Discovery.Sample sample, boolean several, Observer observer) {
        this.limits = limits;
        this.sample = sample;
        this.several = several;
        this.observer = observer;
        this.reservoir = sample.size() != null && sample.method().equals("reservoir");
    }

    void file(String path) {
        file = path;
    }

    @Override
    public boolean accept(String collection, Datum record, long line) {
        String key = collection == null ? "" : collection;
        if (read >= limits.maxRecords()) {
            full = true;
            return false;
        }
        CollectionProfile profile = collections.computeIfAbsent(key, k -> new CollectionProfile());
        boolean sampled = !reservoir && sample.size() != null && profile.records() >= sample.size();
        if (sampled && collection == null && !several) {
            enough = true;
            return false;
        }
        read++;
        if (!sampled) {
            observer.record(key, record, file, line);
        }
        if (reservoir) {
            reservoirs.computeIfAbsent(key, k -> new Reservoir()).offer(record, sample.size());
        } else if (!sampled) {
            profile.add(record);
        }
        return true;
    }

    Discovery.Result finish(boolean cut, Diagnostics diagnostics) {
        reservoirs.forEach((key, r) -> r.kept.forEach(collections.get(key)::add));
        if (full) {
            diagnostics.warning("truncated", "reading stopped at --max-records; counts cover only what was read", null);
        }
        collections.forEach((name, profile) -> {
            if (profile.overflowed()) {
                diagnostics.warning("too-many-paths", "there are more distinct paths than are tracked, so later ones are missing",
                        name.isEmpty() ? null : name);
            }
        });
        long rejected = diagnostics.count("malformed-record");
        long analyzed = collections.values().stream().mapToLong(CollectionProfile::records).sum();
        if (analyzed == 0 && rejected > 0) {
            throw new InputException("malformed", "none of the " + rejected + " records could be read");
        }
        boolean truncated = full || cut;
        String method = truncated ? "truncated" : reservoir ? "reservoir" : sample.size() != null ? "head" : "all";
        return new Discovery.Result(collections, new Sampling(method, analyzed, read, truncated || enough ? null : read), rejected);
    }
}
