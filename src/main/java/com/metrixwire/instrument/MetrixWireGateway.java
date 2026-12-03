package com.metrixwire.instrument;

import com.metrixwire.CoreBridge;

/**
 * The single entry point the instrumentation advice uses to talk to the
 * MetrixWire core. It delegates to {@link CoreBridge}, which exposes the
 * package-private recording API of {@code com.metrixwire.MetrixWire}. Kept as a
 * thin, fully exception-safe layer so no advice ever throws into the host app.
 */
public final class MetrixWireGateway {

    private MetrixWireGateway() {
    }

    public static Object startTrace(String route, String method) {
        try {
            return CoreBridge.startTrace(route, method);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void endTrace(int status) {
        try {
            CoreBridge.endTrace(status);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void putVisitor(java.util.Map<String, String> raw) {
        try {
            CoreBridge.putVisitor(raw);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void putTraceMeta(String key, Object value) {
        try {
            CoreBridge.putTraceMeta(key, value);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void recordDbQuery(String sql, long durationMs, int rowCount, String source) {
        try {
            CoreBridge.recordDbQuery(sql, durationMs, rowCount, source);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void recordDbQueryRows(String sql, long durationMs, Number rows, String source) {
        try {
            CoreBridge.recordDbQueryRows(sql, durationMs, rows, source);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void recordHttpCall(String description, long durationMs, int statusCode, String source) {
        try {
            CoreBridge.recordHttpCall(description, durationMs, statusCode, source);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void recordTransaction(long durationMs, String source) {
        try {
            CoreBridge.recordTransaction(durationMs, source);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void attachException(Throwable e) {
        try {
            CoreBridge.attachException(e);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void attachHandledException(Throwable e) {
        try {
            CoreBridge.attachHandledException(e);
        } catch (Throwable t) {
            // swallow
        }
    }

    // ── detached traces, used by the async-server helpers ───────────────────────

    public static Object startDetached(String route, String method) {
        try {
            return CoreBridge.startDetached(route, method);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object bind(Object trace) {
        try {
            return CoreBridge.bind(trace);
        } catch (Throwable t) {
            return null;
        }
    }

    public static void restore(Object prev) {
        try {
            CoreBridge.restore(prev);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static Object current() {
        try {
            return CoreBridge.current();
        } catch (Throwable t) {
            return null;
        }
    }

    public static void endDetached(Object trace, int status) {
        try {
            CoreBridge.endDetached(trace, status);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void refineRoute(Object trace, String route) {
        try {
            CoreBridge.refineRoute(trace, route);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void putMetaOn(Object trace, String key, Object value) {
        try {
            CoreBridge.putMetaOn(trace, key, value);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void attachExceptionTo(Object trace, Throwable e) {
        try {
            CoreBridge.attachExceptionTo(trace, e);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static void recordDbQueryOn(Object trace, String sql, long durationMs, int rowCount, String source) {
        try {
            CoreBridge.recordDbQueryOn(trace, sql, durationMs, rowCount, source);
        } catch (Throwable t) {
            // swallow
        }
    }

    public static boolean hasActiveTrace() {
        try {
            return CoreBridge.hasActiveTrace();
        } catch (Throwable t) {
            return false;
        }
    }
}
