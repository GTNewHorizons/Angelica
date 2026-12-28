package com.gtnewhorizons.angelica.glsm.testutil;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.function.Function;

/** Child-first for the classes it has bytes for, so a same-named class on the test classpath cannot shadow them. */
public final class DefiningClassLoader extends ClassLoader {

    private final Function<String, byte[]> bytesByDottedName;

    private DefiningClassLoader(Function<String, byte[]> bytesByDottedName) {
        super(DefiningClassLoader.class.getClassLoader());
        this.bytesByDottedName = bytesByDottedName;
    }

    public static Class<?> define(String dottedName, byte[] bytes) {
        return initialize(dottedName, name -> name.equals(dottedName) ? bytes : null);
    }

    public static Class<?> reload(String dottedName, String packagePrefix) {
        return initialize(dottedName, name -> name.startsWith(packagePrefix) ? classFile(name) : null);
    }

    private static Class<?> initialize(String dottedName, Function<String, byte[]> bytesByDottedName) {
        try {
            return Class.forName(dottedName, true, new DefiningClassLoader(bytesByDottedName));
        } catch (ClassNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    private static byte[] classFile(String dottedName) {
        try (InputStream in = DefiningClassLoader.class.getClassLoader().getResourceAsStream(dottedName.replace('.', '/') + ".class")) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            final Class<?> loaded = findLoadedClass(name);
            if (loaded != null) return loaded;
            final byte[] bytes = bytesByDottedName.apply(name);
            return bytes != null ? defineClass(name, bytes, 0, bytes.length) : super.loadClass(name, resolve);
        }
    }
}
