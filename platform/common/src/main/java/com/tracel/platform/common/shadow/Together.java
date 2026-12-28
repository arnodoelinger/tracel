package com.tracel.platform.common.shadow;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * Does the same to many things at once and waits for all of them.
 */
@SuppressWarnings("ALL")
public enum Together {
    /**
     * For work that keeps a core busy. It leaves a few to the server.
     */
    WORKERS(new ForkJoinPool(Math.clamp(Runtime.getRuntime().availableProcessors() - 2, 1, 8))),

    /**
     * For work that mostly waits: for a chunk to load, for a tick with room.
     */
    WAITERS(Executors.newVirtualThreadPerTaskExecutor());

    private final ExecutorService executor;

    Together(ExecutorService executor) {
        this.executor = executor;
    }

    public ExecutorService getExecutor() {
        return executor;
    }

    public <T> T one(Callable<T> work) {
        Future<T> started = executor.submit(work);
        try {
            return await(started);
        } catch (Throwable failure) {
            started.cancel(true);
            throw failure;
        }
    }

    /**
     * What {@code work} made of each of {@code things}, in their order.
     * The first failure ends the rest.
     */
    public <T, R> List<R> all(Collection<T> things, Function<T, R> work) {
        List<Future<R>> started = new ArrayList<>(things.size());
        for (T thing : things) started.add(executor.submit(() -> work.apply(thing)));
        List<R> done = new ArrayList<>(things.size());
        try {
            for (Future<R> each : started) done.add(await(each));
        } catch (Throwable failure) {
            for (Future<R> each : started) each.cancel(true);
            throw failure;
        }
        return done;
    }

    /**
     * Waits for {@code answer}, and fails the way it failed.
     */
    public static <T> T await(Future<T> answer) {
        try {
            return answer.get();
        } catch (InterruptedException interrupted) {
            throw new CancellationException("Interrupted");
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof Error error) throw error;
            if (cause instanceof RuntimeException known) throw known;
            throw new IllegalStateException(cause);
        }
    }
}
