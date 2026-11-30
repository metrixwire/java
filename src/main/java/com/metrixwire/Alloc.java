package com.metrixwire;

import java.lang.reflect.Method;

/**
 * Bytes allocated by the current thread (HotSpot / OpenJ9 ThreadMXBean). A
 * request is charged what its threads allocate while its trace is bound to
 * them, which a garbage collection mid-request cannot hide — unlike the heap
 * in use, the fallback where the JVM does not support it.
 */
final class Alloc {

    private static volatile boolean resolved;
    private static Object bean;
    private static Method allocated;

    private Alloc() {
    }

    /** Bytes allocated so far by this thread, or -1 if unsupported. */
    static long thread() {
        if (!resolved) {
            resolve();
        }
        if (allocated == null) {
            return -1;
        }
        try {
            return (Long) allocated.invoke(bean, Thread.currentThread().getId());
        } catch (Throwable t) {
            return -1;
        }
    }

    static boolean supported() {
        return thread() >= 0;
    }

    // Resolved lazily, at the first trace: touching JMX from premain would
    // initialize java.util.logging before the application can configure it.
    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        try {
            Object b = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null);
            Class<?> sun = Class.forName("com.sun.management.ThreadMXBean");
            if (sun.isInstance(b)) {
                Boolean ok = (Boolean) sun.getMethod("isThreadAllocatedMemorySupported").invoke(b);
                if (Boolean.TRUE.equals(ok)) {
                    sun.getMethod("setThreadAllocatedMemoryEnabled", boolean.class).invoke(b, true);
                    bean = b;
                    allocated = sun.getMethod("getThreadAllocatedBytes", long.class);
                }
            }
        } catch (Throwable ignored) {
            // unsupported JVM: fall back to the heap in use
        }
        resolved = true;
    }
}
