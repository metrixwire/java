package com.metrixwire;

/**
 * The trace bound to this thread. Servlet containers dispatch a request on a
 * single worker thread; async servers (Ktor, WebFlux) bind the trace to each
 * thread for as long as the request runs there. While bound, the thread's
 * allocations are charged to the trace (see {@link Alloc}).
 */
final class TraceContext {

    private static final class Binding {
        final Trace trace;
        final long allocStart;

        Binding(Trace trace, long allocStart) {
            this.trace = trace;
            this.allocStart = allocStart;
        }
    }

    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<Binding>();

    private TraceContext() {
    }

    static Trace current() {
        Binding b = CURRENT.get();
        return b == null ? null : b.trace;
    }

    static void set(Trace trace) {
        charge();
        CURRENT.set(new Binding(trace, Alloc.thread()));
    }

    static void clear() {
        charge();
        CURRENT.remove();
    }

    /** Charge the bound trace with what this thread allocated since binding. */
    private static void charge() {
        Binding b = CURRENT.get();
        if (b != null && b.allocStart >= 0) {
            long now = Alloc.thread();
            if (now > b.allocStart) {
                b.trace.addAllocated(now - b.allocStart);
            }
        }
    }
}
