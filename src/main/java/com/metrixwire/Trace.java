package com.metrixwire;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One request/unit of work. Holds its spans and trace-level meta (memoryMb,
 * responseBytes, exception). Spans are appended from the request thread as it
 * runs, so the list is synchronized defensively.
 */
public final class Trace {

    String route;
    final String method;
    final String startedAt; // ISO8601
    final long startNanos;
    long durationMs;
    String status = "success";
    // Async servers (Ktor, WebFlux) finish a trace from whichever thread
    // completes the request; the route is refined once by the router.
    boolean routeRefined;
    private volatile boolean finished;
    final long startUsedMemory = usedMemory();
    private final java.util.concurrent.atomic.AtomicLong allocated = new java.util.concurrent.atomic.AtomicLong();

    private final List<Span> spans = Collections.synchronizedList(new ArrayList<Span>());
    private final Map<String, Object> meta = new LinkedHashMap<String, Object>();

    Trace(String route, String method, String startedAt, long startNanos) {
        this.route = route;
        this.method = method;
        this.startedAt = startedAt;
        this.startNanos = startNanos;
    }

    void addSpan(Span span) {
        // Work that outlives the request (a coroutine it launched) is not added
        // to a trace that was already sent.
        if (span != null && !finished) {
            spans.add(span);
        }
    }

    void putMeta(String key, Object value) {
        if (key != null && value != null) {
            synchronized (meta) {
                meta.put(key, value);
            }
        }
    }

    boolean hasMeta(String key) {
        synchronized (meta) {
            return meta.containsKey(key);
        }
    }

    void addAllocated(long bytes) {
        allocated.addAndGet(bytes);
    }

    /**
     * memoryMb: the bytes the request allocated where the JVM can tell,
     * otherwise the growth of the heap in use over the request.
     */
    void applyMemory() {
        if (hasMeta("memoryMb")) {
            return;
        }
        long bytes = Alloc.supported() ? allocated.get() : usedMemory() - startUsedMemory;
        long mb = Math.round(bytes / (1024.0 * 1024.0));
        if (mb > 0) {
            putMeta("memoryMb", mb);
        }
    }

    static long usedMemory() {
        try {
            Runtime rt = Runtime.getRuntime();
            return rt.totalMemory() - rt.freeMemory();
        } catch (Throwable t) {
            return 0L;
        }
    }

    synchronized boolean markFinished() {
        if (finished) {
            return false;
        }
        finished = true;
        return true;
    }

    synchronized void refineRoute(String r) {
        if (!routeRefined && r != null && !r.isEmpty()) {
            route = r;
            routeRefined = true;
        }
    }

    void markError() {
        this.status = "error";
    }

    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("route", route);
        if (method != null) {
            m.put("method", method);
        }
        m.put("startedAt", startedAt);
        m.put("durationMs", durationMs);
        m.put("status", status);
        List<Object> spanMaps = new ArrayList<Object>();
        synchronized (spans) {
            for (Span s : spans) {
                spanMaps.add(s.toMap());
            }
        }
        m.put("spans", spanMaps);
        synchronized (meta) {
            if (!meta.isEmpty()) {
                m.put("meta", new LinkedHashMap<String, Object>(meta));
            }
        }
        return m;
    }
}
