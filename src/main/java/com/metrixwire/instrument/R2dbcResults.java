package com.metrixwire.instrument;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Results emitted by a traced R2DBC statement, mapped to that statement's
 * timing, so the driver's own {@code Result.map} can count the rows read
 * without the Result object ever being replaced (drivers cast it to their type).
 */
public final class R2dbcResults {

    private static final Map<Object, Object> TIMINGS = Collections.synchronizedMap(new WeakHashMap<Object, Object>());

    private R2dbcResults() {
    }

    public static void put(Object result, Object timing) {
        if (result != null && timing != null) {
            TIMINGS.put(result, timing);
        }
    }

    public static Object get(Object result) {
        return result == null || TIMINGS.isEmpty() ? null : TIMINGS.get(result);
    }
}
