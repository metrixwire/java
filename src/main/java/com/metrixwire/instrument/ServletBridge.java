package com.metrixwire.instrument;

/**
 * Reflection bridge between the servlet advice and the MetrixWire core. Kept
 * separate from {@link ServletAdvice} because advice bodies are inlined into the
 * instrumented class; this bridge is invoked as a plain static call and can use
 * reflection freely. Handles {@code javax.servlet} and {@code jakarta.servlet}
 * transparently, since {@code HttpServletRequest} exposes the same method names
 * in both namespaces.
 */
public final class ServletBridge {

    private ServletBridge() {
    }

    /** Open a trace for the incoming request. Never throws. */
    public static ServletAdvice.Ctx onEnter(Object request, Object response) {
        try {
            String method = str(invoke(request, "getMethod"));
            String uri = str(invoke(request, "getRequestURI"));
            if (uri == null || uri.isEmpty()) {
                uri = "/";
            }
            String route = (method == null ? "GET" : method) + " " + uri;
            boolean opened = MetrixWireGateway.startTrace(route, method) != null;
            if (opened) {
                captureVisitor(request);
            }
            long startMem = usedMemory();
            return new ServletAdvice.Ctx(request, response, startMem, opened);
        } catch (Throwable t) {
            return new ServletAdvice.Ctx(request, response, 0L, false);
        }
    }

    private static void captureVisitor(final Object request) {
        Object remote = invoke(request, "getRemoteAddr");
        Object protocol = invoke(request, "getProtocol");
        Object secure = invoke(request, "isSecure");
        VisitorCapture.capture(
            new VisitorCapture.Headers() {
                @Override
                public String get(String name) {
                    return str(invoke(request, "getHeader", new Class<?>[] { String.class }, name));
                }
            },
            str(remote),
            str(protocol),
            Boolean.TRUE.equals(secure));
    }

    /** Close the trace, capturing status and any thrown exception (the core adds memory). */
    public static void onExit(ServletAdvice.Ctx ctx, Throwable thrown) {
        try {
            if (ctx == null || !ctx.opened) {
                return;
            }
            if (thrown != null) {
                MetrixWireGateway.attachException(thrown);
            }
            int status = 200;
            try {
                Object s = invoke(ctx.response, "getStatus");
                if (s instanceof Integer) {
                    status = (Integer) s;
                }
            } catch (Throwable ignored) {
                // getStatus not available on very old containers — assume 200/500.
            }
            if (thrown != null && status < 500) {
                status = 500;
            }
            if (thrown == null && status >= 500) {
                Throwable handled = handledException(ctx.request);
                if (handled != null) {
                    MetrixWireGateway.attachHandledException(handled);
                }
            }

            // Best-effort response size from Content-Length header.
            long bytes = contentLength(ctx.response);
            if (bytes > 0) {
                MetrixWireGateway.putTraceMeta("responseBytes", bytes);
            }

            MetrixWireGateway.endTrace(status);
        } catch (Throwable t) {
            // swallow
        }
    }

    /**
     * Request attributes where Spring MVC (a resolved handler exception) and the
     * servlet container (an error-page dispatch) leave an exception they turned
     * into a 5xx themselves.
     */
    private static final String[] EXCEPTION_ATTRIBUTES = {
        "org.springframework.web.servlet.DispatcherServlet.EXCEPTION",
        "jakarta.servlet.error.exception",
        "javax.servlet.error.exception",
    };

    private static Throwable handledException(Object request) {
        for (String name : EXCEPTION_ATTRIBUTES) {
            try {
                Object v = invoke(request, "getAttribute", new Class<?>[] { String.class }, name);
                if (v instanceof Throwable) {
                    return (Throwable) v;
                }
            } catch (Throwable ignored) {
                // ignore
            }
        }
        return null;
    }

    private static long contentLength(Object response) {
        try {
            Object v = invoke(response, "getHeader", new Class<?>[] { String.class }, "Content-Length");
            if (v instanceof String && !((String) v).isEmpty()) {
                return Long.parseLong((String) v);
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return 0L;
    }

    private static long usedMemory() {
        try {
            Runtime rt = Runtime.getRuntime();
            return rt.totalMemory() - rt.freeMemory();
        } catch (Throwable t) {
            return 0L;
        }
    }

    private static Object invoke(Object target, String method) {
        return invoke(target, method, new Class<?>[0]);
    }

    /**
     * Invoke a method resolving it against the first accessible class in the
     * target's hierarchy. Servlet container request/response impls often live in
     * non-exported packages, so we must call through the public servlet-API
     * supertype (HttpServletRequest / HttpServletResponse) to avoid access errors.
     */
    private static Object invoke(Object target, String method, Class<?>[] sig, Object... args) {
        if (target == null) {
            return null;
        }
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                return c.getMethod(method, sig).invoke(target, args);
            } catch (Throwable t) {
                // try the supertype
            }
        }
        // Fall back to interfaces (the servlet API types are interfaces).
        try {
            for (Class<?> iface : target.getClass().getInterfaces()) {
                try {
                    return iface.getMethod(method, sig).invoke(target, args);
                } catch (Throwable ignored) {
                    // next interface
                }
            }
        } catch (Throwable ignored) {
            // ignore
        }
        return null;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
