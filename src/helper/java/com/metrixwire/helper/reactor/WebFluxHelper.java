package com.metrixwire.helper.reactor;

import com.metrixwire.instrument.MetrixWireGateway;
import org.reactivestreams.Subscription;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.CoreSubscriber;
import reactor.core.publisher.Hooks;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Operators;
import reactor.core.publisher.SignalType;
import reactor.core.scheduler.Schedulers;
import reactor.util.context.Context;

import java.lang.reflect.Method;

/**
 * Spring WebFlux: one trace per exchange. Reactor runs a request on whatever
 * thread delivers each signal, so the trace travels in the Reactor context and
 * is bound to the thread around every signal (and every task scheduled while
 * it is bound) — JDBC on boundedElastic and R2DBC queries land on the request.
 * Compiled against Spring 5.3 / Reactor 3.4; status is read reflectively,
 * since its type differs between Spring 5 and 6.
 */
public final class WebFluxHelper {

    static final String KEY = "metrixwire.trace";
    private static final String PATTERN = "org.springframework.web.reactive.HandlerMapping.bestMatchingPattern";
    private static volatile boolean hooked;

    private WebFluxHelper() {
    }

    @SuppressWarnings("unchecked")
    public static Object wrap(Object exchange, Object mono) {
        installHooks();
        final ServerWebExchange ex = (ServerWebExchange) exchange;
        final Mono<Void> source = (Mono<Void>) mono;
        return Mono.defer(() -> {
            String method = ex.getRequest().getMethod() == null ? "GET" : ex.getRequest().getMethod().name();
            final Object trace = MetrixWireGateway.startDetached(method + " " + ex.getRequest().getPath().value(), method);
            if (trace == null) {
                return source;
            }
            Mono<Void> traced = source
                    .doOnError(e -> MetrixWireGateway.attachExceptionTo(trace, e))
                    .doFinally(signal -> finish(trace, ex, signal))
                    .contextWrite(Context.of(KEY, trace));
            return new Bound<Void>(traced, trace);
        });
    }

    private static void finish(Object trace, ServerWebExchange ex, SignalType signal) {
        try {
            Object pattern = ex.getAttribute(PATTERN);
            if (pattern != null) {
                MetrixWireGateway.refineRoute(trace, ex.getRequest().getMethod().name() + " " + pattern);
            }
            long length = ex.getResponse().getHeaders().getContentLength();
            if (length > 0) {
                MetrixWireGateway.putMetaOn(trace, "responseBytes", length);
            }
            int status = signal == SignalType.ON_ERROR ? 500 : status(ex);
            MetrixWireGateway.endDetached(trace, status);
        } catch (Throwable t) {
            MetrixWireGateway.endDetached(trace, 200);
        }
    }

    private static int status(ServerWebExchange ex) {
        try {
            // getStatusCode() returns HttpStatus in Spring 5 and HttpStatusCode in 6+:
            // a compiled call would not link on one of them, so both are reflective.
            Object response = ex.getResponse();
            Method getter = response.getClass().getMethod("getStatusCode");
            getter.setAccessible(true);
            Object code = getter.invoke(response);
            if (code == null) {
                return 200;
            }
            Method value = code.getClass().getMethod("value");
            value.setAccessible(true);
            return (Integer) value.invoke(code);
        } catch (Throwable t) {
            return 200;
        }
    }

    static synchronized void installHooks() {
        if (hooked) {
            return;
        }
        hooked = true;
        // A task scheduled while a trace is bound runs with it bound.
        Schedulers.onScheduleHook("metrixwire", task -> {
            final Object trace = MetrixWireGateway.current();
            if (trace == null) {
                return task;
            }
            return () -> {
                Object prev = MetrixWireGateway.bind(trace);
                try {
                    task.run();
                } finally {
                    MetrixWireGateway.restore(prev);
                }
            };
        });
        // Every operator of a traced exchange delivers its signals with the trace bound.
        Hooks.onEachOperator("metrixwire", Operators.lift((scannable, subscriber) -> {
            Object trace = subscriber.currentContext().getOrDefault(KEY, null);
            return trace == null ? subscriber : new BoundSubscriber<Object>((CoreSubscriber<Object>) subscriber, trace);
        }));
    }

    /** Subscribes its source with the trace bound. */
    static final class Bound<T> extends Mono<T> {
        private final Mono<T> source;
        private final Object trace;

        Bound(Mono<T> source, Object trace) {
            this.source = source;
            this.trace = trace;
        }

        @Override
        public void subscribe(CoreSubscriber<? super T> actual) {
            Object prev = MetrixWireGateway.bind(trace);
            try {
                source.subscribe(actual);
            } finally {
                MetrixWireGateway.restore(prev);
            }
        }
    }

    /**
     * Binds the trace around every signal. The upstream subscription is passed
     * on unchanged, so operator fusion (QueueSubscription) keeps working.
     */
    static final class BoundSubscriber<T> implements CoreSubscriber<T> {
        private final CoreSubscriber<T> actual;
        private final Object trace;

        BoundSubscriber(CoreSubscriber<T> actual, Object trace) {
            this.actual = actual;
            this.trace = trace;
        }

        @Override
        public Context currentContext() {
            return actual.currentContext();
        }

        @Override
        public void onSubscribe(Subscription s) {
            Object prev = MetrixWireGateway.bind(trace);
            try {
                actual.onSubscribe(s);
            } finally {
                MetrixWireGateway.restore(prev);
            }
        }

        @Override
        public void onNext(T t) {
            Object prev = MetrixWireGateway.bind(trace);
            try {
                actual.onNext(t);
            } finally {
                MetrixWireGateway.restore(prev);
            }
        }

        @Override
        public void onError(Throwable e) {
            Object prev = MetrixWireGateway.bind(trace);
            try {
                actual.onError(e);
            } finally {
                MetrixWireGateway.restore(prev);
            }
        }

        @Override
        public void onComplete() {
            Object prev = MetrixWireGateway.bind(trace);
            try {
                actual.onComplete();
            } finally {
                MetrixWireGateway.restore(prev);
            }
        }
    }
}
