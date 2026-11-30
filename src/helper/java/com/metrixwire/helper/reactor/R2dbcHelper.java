package com.metrixwire.helper.reactor;

import com.metrixwire.instrument.MetrixWireGateway;
import com.metrixwire.instrument.R2dbcResults;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * R2DBC: a statement's span runs from subscription until its results and every
 * row read from them are done; rowCount is the number of rows mapped. Results
 * are never replaced — drivers cast them to their own types — only tagged
 * (see {@code R2dbcResults}), and the driver's {@code Result.map} is
 * instrumented to count through the mapping function.
 */
public final class R2dbcHelper {

    private R2dbcHelper() {
    }

    @SuppressWarnings("unchecked")
    public static Object wrap(Object trace, String sql, String source, Object results) {
        if (isDriverInternal(sql)) {
            return results;
        }
        final Timing timing = new Timing(trace, sql.trim(), source);
        final AtomicBoolean ended = new AtomicBoolean();
        Runnable end = () -> {
            if (ended.compareAndSet(false, true)) {
                timing.done();
            }
        };
        // doOnTerminate/doOnCancel run before the signal travels downstream; with
        // doFinally the request could complete first and the span would be lost.
        return Flux.from((Publisher<Object>) results)
                .doOnSubscribe(s -> timing.start())
                .doOnNext(r -> R2dbcResults.put(r, timing))
                .doOnTerminate(end)
                .doOnCancel(end);
    }

    /** Statements the Postgres driver runs itself when it opens a connection. */
    private static boolean isDriverInternal(String sql) {
        return sql.startsWith("SHOW TRANSACTION ISOLATION LEVEL") || sql.contains("FROM pg_catalog.pg_type WHERE typname IN");
    }

    /** The mapping function, counting the rows it is applied to. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object counting(Object timing, Object fn) {
        final Timing t = (Timing) timing;
        if (fn instanceof Counting) {
            return fn;
        }
        if (fn instanceof BiFunction) {
            return new CountingBi(t, (BiFunction) fn);
        }
        if (fn instanceof Function) {
            return new CountingFn(t, (Function) fn);
        }
        return fn;
    }

    /** The rows publisher of a counted map: the span waits for it. */
    @SuppressWarnings("unchecked")
    public static Object watch(Object timing, Object rows) {
        final Timing t = (Timing) timing;
        t.open();
        final AtomicBoolean ended = new AtomicBoolean();
        Runnable end = () -> {
            if (ended.compareAndSet(false, true)) {
                t.done();
            }
        };
        return Flux.from((Publisher<Object>) rows).doOnTerminate(end).doOnCancel(end);
    }

    interface Counting {
    }

    static final class CountingBi<A, B, R> implements BiFunction<A, B, R>, Counting {
        private final Timing timing;
        private final BiFunction<A, B, R> fn;

        CountingBi(Timing timing, BiFunction<A, B, R> fn) {
            this.timing = timing;
            this.fn = fn;
        }

        @Override
        public R apply(A row, B metadata) {
            timing.rows.incrementAndGet();
            return fn.apply(row, metadata);
        }
    }

    static final class CountingFn<A, R> implements Function<A, R>, Counting {
        private final Timing timing;
        private final Function<A, R> fn;

        CountingFn(Timing timing, Function<A, R> fn) {
            this.timing = timing;
            this.fn = fn;
        }

        @Override
        public R apply(A readable) {
            // Out-parameters of a stored procedure are Readables too; count rows only.
            if (readable != null && isRow(readable)) {
                timing.rows.incrementAndGet();
            }
            return fn.apply(readable);
        }

        private static boolean isRow(Object o) {
            for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
                for (Class<?> i : c.getInterfaces()) {
                    if ("io.r2dbc.spi.Row".equals(i.getName())) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /**
     * Record the transaction span once its commit or rollback completes. A Mono
     * is returned: drivers declare commitTransaction() as returning Mono.
     */
    @SuppressWarnings("unchecked")
    public static Object transaction(Object trace, long startedNanos, Object done) {
        final AtomicBoolean ended = new AtomicBoolean();
        Runnable end = () -> {
            if (!ended.compareAndSet(false, true)) {
                return;
            }
            long ms = Math.round((System.nanoTime() - startedNanos) / 1_000_000.0);
            Object prev = MetrixWireGateway.bind(trace);
            try {
                MetrixWireGateway.recordTransaction(ms, null);
            } finally {
                MetrixWireGateway.restore(prev);
            }
        };
        return Mono.from((Publisher<Object>) done).doOnTerminate(end).doOnCancel(end);
    }

    /** Ends once the results publisher and every row publisher opened on it are done. */
    static final class Timing {
        final Object trace;
        final String sql;
        final String source;
        final AtomicInteger pending = new AtomicInteger(1);
        final AtomicLong rows = new AtomicLong();
        final AtomicBoolean mapped = new AtomicBoolean();
        final AtomicBoolean recorded = new AtomicBoolean();
        volatile long startNanos = System.nanoTime();

        Timing(Object trace, String sql, String source) {
            this.trace = trace;
            this.sql = sql;
            this.source = source;
        }

        void start() {
            startNanos = System.nanoTime();
        }

        void open() {
            mapped.set(true);
            pending.incrementAndGet();
        }

        void done() {
            if (pending.decrementAndGet() == 0 && recorded.compareAndSet(false, true)) {
                long ms = Math.round((System.nanoTime() - startNanos) / 1_000_000.0);
                int count = mapped.get() ? (int) Math.min(rows.get(), Integer.MAX_VALUE) : -1;
                MetrixWireGateway.recordDbQueryOn(trace, sql, ms, count, source);
            }
        }
    }
}
