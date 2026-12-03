package com.metrixwire;

import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns the raw request facts the instrumentation copied (header name -> value,
 * plus ":remote", ":protocol", ":secure") into the {@code meta.visitor} object
 * the collector enriches. Nothing is parsed here — the collector derives device,
 * browser, location and network and drops the IP. Collected automatically;
 * METRIXWIRE_VISITOR=off disables it.
 */
public final class Visitor {

    /** Request headers worth forwarding; the instrumentation reads exactly these. */
    public static final String[] HEADERS = {
        "cf-connecting-ip", "true-client-ip", "x-real-ip", "fly-client-ip", "fastly-client-ip", "x-client-ip",
        "x-forwarded-for", "x-forwarded-proto", "user-agent", "accept-language", "referer", "dnt", "save-data",
        "cf-ipcountry", "cloudfront-viewer-country", "x-vercel-ip-country", "x-country-code", "x-appengine-country",
        "cf-region", "cloudfront-viewer-country-region-name", "x-vercel-ip-country-region", "x-appengine-region",
        "cf-ipcity", "cloudfront-viewer-city", "x-vercel-ip-city", "x-appengine-city",
        "cf-timezone", "cloudfront-viewer-time-zone", "x-vercel-ip-timezone",
        "cf-iplatitude", "cloudfront-viewer-latitude", "x-vercel-ip-latitude",
        "cf-iplongitude", "cloudfront-viewer-longitude", "x-vercel-ip-longitude",
        "ect", "downlink", "rtt",
        "sec-ch-ua-model", "sec-ch-ua-platform", "sec-ch-ua-platform-version", "sec-ch-ua-mobile",
    };

    private Visitor() {
    }

    static Map<String, Object> fromRaw(Map<String, String> h) {
        try {
            String ip = first(h, "cf-connecting-ip", "true-client-ip", "x-real-ip", "fly-client-ip", "fastly-client-ip", "x-client-ip");
            if (ip == null) {
                ip = clip(h.get("x-forwarded-for"), 512);
            }
            if (ip == null) {
                ip = clip(h.get(":remote"), 64);
            }
            if (ip != null && ip.indexOf(',') >= 0) {
                ip = ip.substring(0, ip.indexOf(',')).trim();
            }
            String ua = clip(h.get("user-agent"), 512);
            if (ip == null && ua == null) {
                return null;
            }
            Map<String, Object> v = new LinkedHashMap<String, Object>();
            put(v, "ip", ip == null ? null : clip(ip, 64));
            put(v, "ua", ua);
            put(v, "acceptLanguage", clip(h.get("accept-language"), 200));
            put(v, "referer", clip(h.get("referer"), 512));
            String proto = h.get("x-forwarded-proto");
            String secure = h.get(":secure");
            if ("true".equals(secure)) {
                v.put("secure", Boolean.TRUE);
            } else if (proto != null) {
                v.put("secure", Boolean.valueOf(proto.split(",")[0].trim().equals("https")));
            }
            String protocol = h.get(":protocol");
            if (protocol != null && protocol.indexOf('/') >= 0) {
                put(v, "httpVersion", protocol.substring(protocol.indexOf('/') + 1));
            }
            if ("1".equals(h.get("dnt"))) {
                v.put("dnt", Boolean.TRUE);
            }
            if ("on".equals(h.get("save-data"))) {
                v.put("saveData", Boolean.TRUE);
            }
            put(v, "country", first(h, "cf-ipcountry", "cloudfront-viewer-country", "x-vercel-ip-country", "x-country-code", "x-appengine-country"));
            put(v, "region", unq(first(h, "cf-region", "cloudfront-viewer-country-region-name", "x-vercel-ip-country-region", "x-appengine-region")));
            put(v, "city", unq(first(h, "cf-ipcity", "cloudfront-viewer-city", "x-vercel-ip-city", "x-appengine-city")));
            put(v, "timezone", first(h, "cf-timezone", "cloudfront-viewer-time-zone", "x-vercel-ip-timezone"));
            put(v, "latitude", num(first(h, "cf-iplatitude", "cloudfront-viewer-latitude", "x-vercel-ip-latitude")));
            put(v, "longitude", num(first(h, "cf-iplongitude", "cloudfront-viewer-longitude", "x-vercel-ip-longitude")));

            Map<String, Object> conn = new LinkedHashMap<String, Object>();
            put(conn, "type", clip(h.get("ect"), 12));
            put(conn, "downlink", num(h.get("downlink")));
            put(conn, "rtt", num(h.get("rtt")));
            if (!conn.isEmpty()) {
                v.put("connection", conn);
            }
            Map<String, Object> hints = new LinkedHashMap<String, Object>();
            put(hints, "model", strip(h.get("sec-ch-ua-model")));
            put(hints, "platform", strip(h.get("sec-ch-ua-platform")));
            put(hints, "platformVersion", strip(h.get("sec-ch-ua-platform-version")));
            String mobile = h.get("sec-ch-ua-mobile");
            if ("?1".equals(mobile)) {
                hints.put("mobile", Boolean.TRUE);
            } else if ("?0".equals(mobile)) {
                hints.put("mobile", Boolean.FALSE);
            }
            if (!hints.isEmpty()) {
                v.put("hints", hints);
            }
            return v;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void put(Map<String, Object> m, String k, Object v) {
        if (v != null) {
            m.put(k, v);
        }
    }

    private static String clip(String v, int max) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        if (t.isEmpty()) {
            return null;
        }
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String first(Map<String, String> h, String... names) {
        for (String n : names) {
            String v = clip(h.get(n), 512);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    private static Double num(String v) {
        try {
            return v == null || v.trim().isEmpty() ? null : Double.valueOf(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String unq(String v) {
        try {
            return v == null ? null : URLDecoder.decode(v, "UTF-8");
        } catch (Throwable t) {
            return v;
        }
    }

    private static String strip(String v) {
        return v == null ? null : clip(v.replace("\"", ""), 64);
    }
}
