package com.metrixwire.instrument;

/**
 * Nesting depth of R2DBC calls on this thread. Pools and proxies (r2dbc-pool,
 * Spring's connection proxies) delegate to the driver's own object inside the
 * same call, so only the outermost call is recorded.
 */
public final class R2dbcDepth {

    private static final ThreadLocal<int[]> DEPTH = new ThreadLocal<int[]>() {
        @Override
        protected int[] initialValue() {
            return new int[2];
        }
    };

    public static final int EXECUTE = 0;
    public static final int TRANSACTION = 1;

    private R2dbcDepth() {
    }

    public static int enter() {
        return enter(EXECUTE);
    }

    public static void exit() {
        exit(EXECUTE);
    }

    public static int enter(int kind) {
        return DEPTH.get()[kind]++;
    }

    public static void exit(int kind) {
        int[] d = DEPTH.get();
        if (d[kind] > 0) {
            d[kind]--;
        }
    }
}
