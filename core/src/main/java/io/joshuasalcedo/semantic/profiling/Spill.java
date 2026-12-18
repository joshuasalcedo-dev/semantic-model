package io.joshuasalcedo.semantic.profiling;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Hashes that did not fit in memory, in a temporary file that only this process can see and that closes with it. */
final class Spill {

    /** Hashes counted at once: each part takes the hashes that start the same way. */
    private static final int PART = 2_000_000;

    private final FileChannel file;
    private final ByteBuffer buffer = ByteBuffer.allocate(1 << 16);
    private long written;
    private long distinct = -1;
    private boolean failed;

    private Spill(FileChannel file) {
        this.file = file;
    }

    /** Null when there is nowhere to write. */
    static Spill open() {
        try {
            Path path = Files.createTempFile("semantic-", ".hashes");
            return new Spill(FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE));
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    void add(long hash) {
        if (failed) {
            return;
        }
        buffer.putLong(hash);
        written++;
        if (!buffer.hasRemaining()) {
            flush();
        }
    }

    private void flush() {
        buffer.flip();
        try {
            while (buffer.hasRemaining()) {
                file.write(buffer);
            }
        } catch (IOException e) {
            failed = true; // a full disk: the count becomes a lower bound and says so
        }
        buffer.clear();
    }

    boolean usable() {
        distinct();
        return !failed;
    }

    /** Counted once, when nothing more is added; the file is gone afterwards. */
    long distinct() {
        if (distinct >= 0) {
            return distinct;
        }
        flush();
        int parts = (int) (written / PART + 1);
        long count = 0;
        try (file) {
            for (int part = 0; part < parts && !failed; part++) {
                count += count(part, parts);
            }
        } catch (IOException e) {
            failed = true;
        }
        distinct = failed ? 0 : count;
        return distinct;
    }

    private long count(int part, int parts) throws IOException {
        long[] table = new long[Integer.highestOneBit((int) Math.min(written / parts, PART) * 4 + 16) * 2];
        int used = 0;
        file.position(0);
        buffer.clear();
        while (file.read(buffer) >= 0 || buffer.position() > 0) {
            buffer.flip();
            while (buffer.remaining() >= Long.BYTES) {
                long h = buffer.getLong();
                if (Long.remainderUnsigned(h >>> 32, parts) != part) {
                    continue;
                }
                int at = (int) h & table.length - 1;
                while (table[at] != 0 && table[at] != h) {
                    at = at + 1 & table.length - 1;
                }
                if (table[at] == 0) {
                    table[at] = h;
                    used++;
                }
            }
            buffer.compact();
        }
        return used;
    }
}
