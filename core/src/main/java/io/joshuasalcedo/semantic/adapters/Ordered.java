package io.joshuasalcedo.semantic.adapters;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Does work on virtual threads and hands the results over in the order the work came in, so the output never depends on
 * timing. Only a few pieces are ever in flight, which bounds memory.
 */
public final class Ordered<T, R> implements AutoCloseable {

    private static final int WINDOW = 2 * Runtime.getRuntime().availableProcessors() + 2;

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Deque<Future<R>> running = new ArrayDeque<>();
    private final Function<T, R> work;
    private final Consumer<R> results;

    public Ordered(Function<T, R> work, Consumer<R> results) {
        this.work = work;
        this.results = results;
    }

    public void add(T piece) {
        if (running.size() >= WINDOW) {
            take();
        }
        running.add(threads.submit(() -> work.apply(piece)));
    }

    /** Waits for everything added so far. */
    public void finish() {
        while (!running.isEmpty()) {
            take();
        }
    }

    private void take() {
        try {
            results.accept(running.remove().get());
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) {
                throw r;
            }
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    @Override
    public void close() {
        running.forEach(f -> f.cancel(true));
        threads.close();
    }
}
