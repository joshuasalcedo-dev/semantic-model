package io.joshuasalcedo.semantic.profiling;

import java.util.function.LongPredicate;

/**
 * 64-bit hashes of values, and a compact set of them for counting distinct values past the point of keeping them. Past a
 * million, the hashes go to a temporary file and are counted from there in parts. The file holds hashes only, never
 * values, and is deleted when it is closed.
 */
final class Hashes {

    private static final int MAX = 1_000_000;

    private long[] table = new long[1024];
    private int size;
    private boolean zero;
    private boolean full;
    private Spill spill;

    static long hash(CharSequence text) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < text.length(); i++) {
            h = (h ^ text.charAt(i)) * 0x100000001b3L;
        }
        return mix(h ^ text.length());
    }

    static long mix(long h) {
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return h ^ (h >>> 31);
    }

    void add(long h) {
        if (h == 0) {
            zero = true;
            return;
        }
        int at = slot(table, h);
        if (table[at] == h) {
            return;
        }
        if (size >= MAX) {
            if (!full) {
                full = true;
                spill = Spill.open();
            }
            if (spill != null) {
                spill.add(h);
            }
            return;
        }
        table[at] = h;
        if (++size * 2 > table.length) {
            long[] bigger = new long[table.length * 2];
            for (long v : table) {
                if (v != 0) {
                    bigger[slot(bigger, v)] = v;
                }
            }
            table = bigger;
        }
    }

    private static int slot(long[] table, long h) {
        int at = (int) h & table.length - 1;
        while (table[at] != 0 && table[at] != h) {
            at = at + 1 & table.length - 1;
        }
        return at;
    }

    boolean contains(long h) {
        return h == 0 ? zero : table[slot(table, h)] == h;
    }

    /** Distinct hashes: those in memory, and those in the file that are not. */
    long size() {
        return size + (zero ? 1 : 0) + (spill == null ? 0 : spill.distinct());
    }

    /** False when no temporary file could be used, so the size is a lower bound. */
    boolean exact() {
        return !full || spill != null && spill.usable();
    }

    long count(LongPredicate test) {
        long n = zero && test.test(0) ? 1 : 0;
        for (long v : table) {
            if (v != 0 && test.test(v)) {
                n++;
            }
        }
        return n;
    }
}
