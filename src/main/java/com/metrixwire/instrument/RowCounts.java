package com.metrixwire.instrument;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Row counts of forward-only result sets, which cannot be rewound to count
 * them up front: the span's rowCount is a counter that {@code ResultSet#next}
 * advances as the application reads. The result set being read on a thread is
 * almost always the one it just executed, so that is checked first.
 */
public final class RowCounts {

    private static final Map<Object, AtomicInteger> COUNTERS =
            Collections.synchronizedMap(new WeakHashMap<Object, AtomicInteger>());
    private static volatile int tracked;

    private static final ThreadLocal<Object[]> LAST = new ThreadLocal<Object[]>() {
        @Override
        protected Object[] initialValue() {
            return new Object[2];
        }
    };

    private RowCounts() {
    }

    public static AtomicInteger track(Object resultSet) {
        AtomicInteger counter = new AtomicInteger();
        try {
            COUNTERS.put(resultSet, counter);
            tracked = COUNTERS.size();
            Object[] last = LAST.get();
            last[0] = resultSet;
            last[1] = counter;
        } catch (Throwable ignored) {
            // best-effort
        }
        return counter;
    }

    /** Called after every {@code ResultSet#next} that returned a row. */
    public static void increment(Object resultSet) {
        try {
            Object[] last = LAST.get();
            if (last[0] == resultSet) {
                ((AtomicInteger) last[1]).incrementAndGet();
                return;
            }
            if (tracked == 0) {
                return;
            }
            AtomicInteger c = COUNTERS.get(resultSet);
            if (c != null) {
                c.incrementAndGet();
                last[0] = resultSet;
                last[1] = c;
            }
        } catch (Throwable ignored) {
            // best-effort
        }
    }
}
