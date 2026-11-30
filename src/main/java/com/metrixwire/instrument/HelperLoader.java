package com.metrixwire.instrument;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

/**
 * Loads the helpers that are compiled against an application's frameworks
 * (Ktor, kotlinx.coroutines, Reactor/WebFlux, R2DBC). The agent itself lives on
 * the bootstrap class path, where those frameworks are not visible, so each
 * helper is defined by a child loader of the application's class loader: it
 * sees the framework through its parent and the MetrixWire core through the
 * bootstrap loader.
 *
 * <p>Helpers ship in the agent jar as {@code metrixwire-helpers/…/X.classdata},
 * not {@code .class}, so the bootstrap loader can never pick them up itself.
 */
public final class HelperLoader extends ClassLoader {

    private static final String PREFIX = "com.metrixwire.helper.";
    private static volatile String jarPath;
    private static final Map<ClassLoader, HelperLoader> LOADERS =
            Collections.synchronizedMap(new WeakHashMap<ClassLoader, HelperLoader>());
    private static final Map<String, Method> METHODS = new ConcurrentHashMap<String, Method>();

    static {
        registerAsParallelCapable();
    }

    private HelperLoader(ClassLoader parent) {
        super(parent);
    }

    /** Called once by the installer with the agent jar's path. */
    public static void init(String agentJarPath) {
        jarPath = agentJarPath;
    }

    /**
     * Invoke {@code helperClass.method(args)} for the application loaded by
     * {@code app}. Returns {@code fallback} if anything goes wrong — a helper
     * must never break the application.
     */
    public static Object call(ClassLoader app, String helperClass, String method, Object fallback, Object... args) {
        try {
            HelperLoader loader = forLoader(app);
            if (loader == null) {
                return fallback;
            }
            String key = System.identityHashCode(loader) + "/" + helperClass + "#" + method + "/" + args.length;
            Method m = METHODS.get(key);
            if (m == null) {
                Class<?> c = Class.forName(helperClass, true, loader);
                for (Method candidate : c.getMethods()) {
                    if (candidate.getName().equals(method) && candidate.getParameterTypes().length == args.length) {
                        m = candidate;
                        break;
                    }
                }
                if (m == null) {
                    return fallback;
                }
                METHODS.put(key, m);
            }
            return m.invoke(null, args);
        } catch (Throwable t) {
            if (System.getProperty("metrixwire.debug") != null) {
                System.err.println("[metrixwire] helper " + helperClass + "." + method + " failed: " + t);
                t.printStackTrace();
            }
            return fallback;
        }
    }

    private static HelperLoader forLoader(ClassLoader app) {
        if (app == null || jarPath == null) {
            return null;
        }
        synchronized (LOADERS) {
            HelperLoader l = LOADERS.get(app);
            if (l == null) {
                l = new HelperLoader(app);
                LOADERS.put(app, l);
            }
            return l;
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        if (!name.startsWith(PREFIX)) {
            throw new ClassNotFoundException(name);
        }
        byte[] bytes = read("metrixwire-helpers/" + name.replace('.', '/') + ".classdata");
        if (bytes == null) {
            throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
    }

    private static byte[] read(String entry) {
        JarFile jar = null;
        try {
            jar = new JarFile(jarPath);
            ZipEntry e = jar.getEntry(entry);
            if (e == null) {
                return null;
            }
            InputStream in = jar.getInputStream(e);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            in.close();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (jar != null) {
                try {
                    jar.close();
                } catch (Throwable ignored) {
                    // ignore
                }
            }
        }
    }
}
