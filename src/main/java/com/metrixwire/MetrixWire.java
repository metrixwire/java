package com.metrixwire;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TimeZone;

/**
 * The SDK singleton and internal recording API. The public surface is
 * intentionally tiny: the primary entry point is the {@code -javaagent} which
 * auto-instruments with no code changes. {@link #init()} exists only as an
 * optional programmatic bootstrap, and {@link #captureException} is an escape
 * hatch for frameworks that swallow their own exceptions.
 *
 * <p>Everything else ({@code startTrace}, {@code recordDbQuery}, …) is
 * package-internal — called by the Byte Buddy advice classes, never by the host
 * application. All methods are defensive: instrumentation must never throw into
 * the host app.
 */
public final class MetrixWire {

    private static volatile MetrixWire INSTANCE;

    private final Config config;
    private final Transport transport;

    private MetrixWire(Config config) {
        this.config = config;
        this.transport = new Transport(config);
    }

    // ── bootstrap ────────────────────────────────────────────────────────────

    /**
     * Programmatic bootstrap (optional). The agent normally calls this for you
     * from {@code premain}. Idempotent — a second call is a no-op.
     */
    public static synchronized void init() {
        init(Config.fromEnvironment());
    }

    static synchronized void init(Config config) {
        if (INSTANCE != null) {
            return; // already initialised
        }
        MetrixWire i = new MetrixWire(config);
        INSTANCE = i;
        if (config.enabled) {
            i.transport.start();
        }
    }

    static MetrixWire get() {
        return INSTANCE;
    }

    static boolean isEnabled() {
        MetrixWire i = INSTANCE;
        return i != null && i.config.enabled;
    }

    // ── trace lifecycle (internal, called by advice) ──────────────────────────

    /** Open a trace and bind it to the current thread. Returns null when disabled. */
    static Trace startTrace(String route, String method) {
        try {
            if (!isEnabled()) {
                return null;
            }
            long now = System.currentTimeMillis();
            Trace trace = new Trace(route, method, iso(now), System.nanoTime());
            TraceContext.set(trace);
            return trace;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Close the active trace, compute duration, set status, and enqueue it. */
    static void endTrace(int statusCode) {
        try {
            Trace trace = TraceContext.current();
            if (trace == null) {
                return;
            }
            TraceContext.clear();
            trace.applyMemory();
            trace.durationMs = Math.round((System.nanoTime() - trace.startNanos) / 1_000_000.0);
            if (statusCode > 0) {
                trace.putMeta("statusCode", statusCode);
            }
            // captureException may already have marked it as error — keep that.
            if (statusCode >= 500) {
                trace.markError();
            }
            MetrixWire i = INSTANCE;
            if (i != null) {
                i.transport.enqueue(trace);
            }
        } catch (Throwable t) {
            // swallow
        }
    }

    // ── detached traces (async servers: Ktor, WebFlux) ─────────────────────────

    /** Open a trace without binding it to the thread. Returns null when disabled. */
    static Trace startDetached(String route, String method) {
        try {
            if (!isEnabled()) {
                return null;
            }
            return new Trace(route, method, iso(System.currentTimeMillis()), System.nanoTime());
        } catch (Throwable t) {
            return null;
        }
    }

    /** Bind a trace to this thread; returns the previous binding for {@link #restore}. */
    static Object bind(Object trace) {
        Trace prev = TraceContext.current();
        if (trace instanceof Trace) {
            TraceContext.set((Trace) trace);
        }
        return prev;
    }

    static void restore(Object prev) {
        if (prev instanceof Trace) {
            TraceContext.set((Trace) prev);
        } else {
            TraceContext.clear();
        }
    }

    /** Finish a detached trace (once), from whichever thread completes the request. */
    static void endDetached(Object t, int statusCode) {
        try {
            if (!(t instanceof Trace)) {
                return;
            }
            Trace trace = (Trace) t;
            if (!trace.markFinished()) {
                return;
            }
            if (TraceContext.current() == trace) {
                TraceContext.clear(); // charge what this thread allocated so far
            }
            trace.applyMemory();
            trace.durationMs = Math.round((System.nanoTime() - trace.startNanos) / 1_000_000.0);
            if (statusCode > 0) {
                trace.putMeta("statusCode", statusCode);
            }
            if (statusCode >= 500) {
                trace.markError();
            }
            MetrixWire i = INSTANCE;
            if (i != null) {
                i.transport.enqueue(trace);
            }
        } catch (Throwable ignored) {
        }
    }

    static void refineRoute(Object t, String route) {
        if (t instanceof Trace) {
            ((Trace) t).refineRoute(route);
        }
    }

    static void putMetaOn(Object t, String key, Object value) {
        if (t instanceof Trace) {
            ((Trace) t).putMeta(key, value);
        }
    }

    /** Attach an exception to a specific trace (keeps the first one). */
    static void attachExceptionTo(Object t, Throwable e) {
        if (!(t instanceof Trace) || ((Trace) t).hasMeta("exception")) {
            return;
        }
        Object prev = bind(t);
        try {
            attachException(e);
        } finally {
            restore(prev);
        }
    }

    /** Record a db_query span on a specific trace (reactive drivers finish off-thread). */
    static void recordDbQueryOn(Object t, String sql, long durationMs, int rowCount, String source) {
        if (!(t instanceof Trace)) {
            return;
        }
        Object prev = bind(t);
        try {
            recordDbQuery(sql, durationMs, rowCount, source);
        } finally {
            restore(prev);
        }
    }

    /** Set a trace-level meta value on the active trace (memoryMb, responseBytes, …). */
    /** Attach who made the request (raw facts; the collector enriches them). */
    static void putVisitor(Map<String, String> raw) {
        try {
            MetrixWire i = INSTANCE;
            if (i == null || !i.config.captureVisitor) {
                return;
            }
            Map<String, Object> v = Visitor.fromRaw(raw);
            if (v != null) {
                putTraceMeta("visitor", v);
            }
        } catch (Throwable t) {
            // swallow
        }
    }

    static void putTraceMeta(String key, Object value) {
        try {
            Trace trace = TraceContext.current();
            if (trace != null) {
                trace.putMeta(key, value);
            }
        } catch (Throwable t) {
            // swallow
        }
    }

    // ── span recording (internal, called by advice) ───────────────────────────

    /** Record a db_query span with an optional rowCount. */
    static void recordDbQuery(String sql, long durationMs, int rowCount, String source) {
        try {
            Trace trace = TraceContext.current();
            if (trace == null || sql == null || sql.isEmpty()) {
                return;
            }
            Map<String, Object> meta = null;
            if (rowCount >= 0) {
                meta = new LinkedHashMap<String, Object>();
                meta.put("rowCount", rowCount);
            }
            trace.addSpan(span("db_query", sql, durationMs, source, meta));
        } catch (Throwable t) {
            // swallow
        }
    }

    /** Record a db_query span whose rowCount is a counter that keeps advancing as rows are read. */
    static void recordDbQueryRows(String sql, long durationMs, Number rows, String source) {
        try {
            Trace trace = TraceContext.current();
            if (trace == null || sql == null || sql.isEmpty() || rows == null) {
                return;
            }
            Map<String, Object> meta = new LinkedHashMap<String, Object>();
            meta.put("rowCount", rows);
            trace.addSpan(span("db_query", sql, durationMs, source, meta));
        } catch (Throwable t) {
            // swallow
        }
    }

    /** Record an http_call span with an optional HTTP status code. */
    static void recordHttpCall(String description, long durationMs, int statusCode, String source) {
        try {
            Trace trace = TraceContext.current();
            if (trace == null || description == null || description.isEmpty()) {
                return;
            }
            Map<String, Object> meta = null;
            if (statusCode > 0) {
                meta = new LinkedHashMap<String, Object>();
                meta.put("statusCode", statusCode);
            }
            trace.addSpan(span("http_call", description, durationMs, source, meta));
        } catch (Throwable t) {
            // swallow
        }
    }

    /** Record a DB transaction as a custom span for the long_transaction detector. */
    static void recordTransaction(long durationMs, String source) {
        try {
            Trace trace = TraceContext.current();
            if (trace == null) {
                return;
            }
            Map<String, Object> meta = new LinkedHashMap<String, Object>();
            meta.put("kind", "transaction");
            trace.addSpan(span("custom", "DB transaction", durationMs, source, meta));
        } catch (Throwable t) {
            // swallow
        }
    }

    /** Attach an exception to the active trace and flag it as an error. */
    static void attachException(Throwable e) {
        attachException(e, false);
    }

    /**
     * @param handled true when the framework caught it (Spring's exception
     *                resolvers, the container's error page) and answered 5xx
     *                itself, rather than it escaping the servlet
     */
    static void attachException(Throwable e, boolean handled) {
        try {
            Trace trace = TraceContext.current();
            if (trace == null || e == null) {
                return;
            }
            Map<String, Object> ex = new LinkedHashMap<String, Object>();
            ex.put("type", e.getClass().getSimpleName());
            ex.put("message", e.getMessage() == null ? e.getClass().getName() : e.getMessage());
            ex.put("stack", firstStackLines(e, 8));
            if (handled) {
                ex.put("handled", Boolean.TRUE);
            }
            trace.putMeta("exception", ex);
            trace.markError();
        } catch (Throwable t) {
            // swallow
        }
    }

    // ── public escape hatch ────────────────────────────────────────────────────

    /**
     * Escape hatch: attach an exception to the active trace. Useful in a
     * framework error handler that catches the throwable before the servlet
     * advice can see it. This is NOT a manual span API — requests, queries and
     * outbound calls are still captured automatically. Never throws.
     */
    public static void captureException(Throwable e) {
        attachException(e);
    }

    // ── helpers ────────────────────────────────────────────────────────────────

    private static Span span(String type, String description, long durationMs, String source, Map<String, Object> meta) {
        long start = System.currentTimeMillis() - Math.max(0, durationMs);
        return new Span(type, description, iso(start), durationMs, source, meta);
    }

    /** Format an epoch-ms instant as ISO8601 UTC with millis, e.g. 2026-07-14T10:00:00.000Z. */
    static String iso(long epochMs) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'");
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(epochMs));
    }

    private static String firstStackLines(Throwable e, int max) {
        StringBuilder sb = new StringBuilder();
        sb.append(e.getClass().getName());
        if (e.getMessage() != null) {
            sb.append(": ").append(e.getMessage());
        }
        StackTraceElement[] frames = e.getStackTrace();
        int limit = Math.min(max - 1, frames.length);
        for (int i = 0; i < limit; i++) {
            sb.append("\n\tat ").append(frames[i].toString());
        }
        return sb.toString();
    }
}
