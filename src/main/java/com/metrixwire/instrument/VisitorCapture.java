package com.metrixwire.instrument;

import com.metrixwire.Visitor;
import java.util.HashMap;
import java.util.Map;

/**
 * Copies the request facts worth forwarding (see {@link Visitor#HEADERS}) off
 * whatever request object a bridge holds, and hands them to the core. The
 * bridges differ only in how they read a header, which they supply.
 */
final class VisitorCapture {

    interface Headers {
        String get(String name);
    }

    private VisitorCapture() {
    }

    static void capture(Headers headers, String remoteAddr, String protocol, boolean secure) {
        try {
            Map<String, String> raw = new HashMap<String, String>();
            for (String name : Visitor.HEADERS) {
                String v = headers.get(name);
                if (v != null && !v.isEmpty()) {
                    raw.put(name, v);
                }
            }
            if (remoteAddr != null) {
                raw.put(":remote", remoteAddr);
            }
            if (protocol != null) {
                raw.put(":protocol", protocol);
            }
            if (secure) {
                raw.put(":secure", "true");
            }
            MetrixWireGateway.putVisitor(raw);
        } catch (Throwable t) {
            // never throw into the host app
        }
    }
}
