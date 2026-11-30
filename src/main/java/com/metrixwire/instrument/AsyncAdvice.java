package com.metrixwire.instrument;

import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;

/**
 * Advice for servers and libraries that do not run a request on one thread.
 * Each hands its object to a framework helper (see {@link HelperLoader}).
 */
public final class AsyncAdvice {

    private AsyncAdvice() {
    }

    /** Ktor: install the MetrixWire interceptors on every {@code Application}. */
    public static final class KtorApplication {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.This Object app) {
            HelperLoader.call(app.getClass().getClassLoader(), "com.metrixwire.helper.ktor.KtorHelper", "install", null, app);
        }
    }

    /**
     * kotlinx.coroutines: a coroutine started while a request is traced
     * carries the trace (launch, async, withContext — Dispatchers.IO included).
     */
    public static final class NewCoroutineContext {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Origin Class<?> owner,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object context) {
            if (context != null && MetrixWireGateway.current() != null) {
                context = HelperLoader.call(owner.getClassLoader(),
                        "com.metrixwire.helper.coroutines.CoroutinesHelper", "withTrace", context, context);
            }
        }
    }

    /** Spring WebFlux: trace every exchange handled by the DispatcherHandler. */
    public static final class WebFluxHandle {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.This Object handler, @Advice.Argument(0) Object exchange,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object mono) {
            if (mono != null) {
                mono = HelperLoader.call(handler.getClass().getClassLoader(),
                        "com.metrixwire.helper.reactor.WebFluxHelper", "wrap", mono, exchange, mono);
            }
        }
    }

    /** R2DBC: remember the SQL a statement was created with. */
    public static final class R2dbcCreateStatement {
        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Argument(0) String sql, @Advice.Return Object statement) {
            JdbcRegistry.rememberSql(statement, sql);
        }
    }

    /** R2DBC: time the statement's results and count their rows. */
    public static final class R2dbcExecute {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter() {
            return R2dbcDepth.enter();
        }

        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth, @Advice.This Object statement,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object results) {
            R2dbcDepth.exit();
            // Only the outermost statement: pools and proxies wrap the driver's.
            if (depth == 0 && results != null) {
                Object trace = MetrixWireGateway.current();
                String sql = JdbcRegistry.sqlFor(statement);
                if (trace != null && sql != null) {
                    results = HelperLoader.call(statement.getClass().getClassLoader(),
                            "com.metrixwire.helper.reactor.R2dbcHelper", "wrap", results, trace, sql, JdbcBridge.source(), results);
                }
            }
        }
    }

    /** R2DBC: a transaction runs from beginTransaction() until its commit or rollback completes. */
    public static final class R2dbcBegin {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter() {
            return R2dbcDepth.enter(R2dbcDepth.TRANSACTION);
        }

        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth, @Advice.This Object connection) {
            R2dbcDepth.exit(R2dbcDepth.TRANSACTION);
            if (depth == 0 && MetrixWireGateway.current() != null) {
                JdbcRegistry.beginTransaction(connection);
            }
        }
    }

    public static final class R2dbcEnd {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static int enter() {
            return R2dbcDepth.enter(R2dbcDepth.TRANSACTION);
        }

        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Enter int depth, @Advice.This Object connection,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object done) {
            R2dbcDepth.exit(R2dbcDepth.TRANSACTION);
            if (depth != 0) {
                return;
            }
            Object trace = MetrixWireGateway.current();
            long elapsedMs = JdbcRegistry.endTransaction(connection);
            if (trace != null && elapsedMs >= 0 && done != null) {
                long started = System.nanoTime() - elapsedMs * 1_000_000L;
                done = HelperLoader.call(connection.getClass().getClassLoader(),
                        "com.metrixwire.helper.reactor.R2dbcHelper", "transaction", done, trace, started, done);
            }
        }
    }

    /** R2DBC Result#map: count the rows a traced statement's result yields. */
    public static final class R2dbcResultMap {
        @Advice.OnMethodEnter(suppress = Throwable.class)
        public static Object enter(@Advice.This Object result,
                                   @Advice.Argument(value = 0, readOnly = false, typing = Assigner.Typing.DYNAMIC) Object fn) {
            Object timing = R2dbcResults.get(result);
            if (timing == null || fn == null) {
                return null;
            }
            Object counting = HelperLoader.call(result.getClass().getClassLoader(),
                    "com.metrixwire.helper.reactor.R2dbcHelper", "counting", fn, timing, fn);
            if (counting == fn) {
                return null; // already counted (one map overload delegating to the other)
            }
            fn = counting;
            return timing;
        }

        @Advice.OnMethodExit(suppress = Throwable.class)
        public static void exit(@Advice.Enter Object timing, @Advice.This Object result,
                                @Advice.Return(readOnly = false, typing = Assigner.Typing.DYNAMIC) Object rows) {
            if (timing != null && rows != null) {
                rows = HelperLoader.call(result.getClass().getClassLoader(),
                        "com.metrixwire.helper.reactor.R2dbcHelper", "watch", rows, timing, rows);
            }
        }
    }
}
