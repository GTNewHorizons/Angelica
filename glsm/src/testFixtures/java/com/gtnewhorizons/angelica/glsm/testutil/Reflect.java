package com.gtnewhorizons.angelica.glsm.testutil;

import com.gtnewhorizons.angelica.glsm.GlsmRedirectAgent;
import sun.misc.Unsafe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

public final class Reflect {

    private Reflect() {}

    public static Field field(Class<?> owner, String name) {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            try {
                final Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new AssertionError("no field " + name + " on " + owner.getName() + " or its supertypes");
    }

    @SuppressWarnings("unchecked")
    public static <T> T get(Object target, String name) {
        try {
            return (T) field(target.getClass(), name).get(target);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T getStatic(Class<?> owner, String name) {
        try {
            return (T) field(owner, name).get(null);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("removal")
    public static Object getStaticUninitialized(Class<?> owner, String name) {
        final Unsafe unsafe = getStatic(Unsafe.class, "theUnsafe");
        final Field field = field(owner, name);
        return unsafe.getObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field));
    }

    public static void set(Object target, String name, Object value) {
        try {
            field(target.getClass(), name).set(target, value);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    public static void setStatic(Class<?> owner, String name, Object value) {
        try {
            field(owner, name).set(null, value);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    public static <F> void setStaticFinal(Class<?> owner, String name, Class<F> type, F value) {
        final Field f = field(owner, name);
        if (f.getType() != type) throw new AssertionError(owner.getName() + "." + name + " is " + f.getType().getName() + ", not " + type.getName());
        if (Modifier.isFinal(f.getModifiers())) {
            GlsmRedirectAgent.assertNoFailures();
            throw new AssertionError(owner.getName() + "." + name + " is still final; add it to MutableStatics");
        }
        setStatic(owner, name, value);
    }

    public static void setDeclared(Class<?> owner, Object target, String name, Object value) {
        try {
            field(owner, name).set(target, value);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T invoke(Object target, String name, Class<?>[] signature, Object... args) {
        try {
            final Method m = resolve(target.getClass(), name, signature);
            return (T) m.invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T invokeStatic(Class<?> owner, String name, Class<?>[] signature, Object... args) {
        try {
            return (T) resolve(owner, name, signature).invoke(null, args);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T construct(Class<?> owner) {
        try {
            final Constructor<?> ctor = owner.getDeclaredConstructor();
            ctor.setAccessible(true);
            return (T) ctor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static <T> T allocate(Class<T> type) {
        try {
            final Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (T) ((Unsafe) f.get(null)).allocateInstance(type);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Method resolve(Class<?> owner, String name, Class<?>[] signature) throws NoSuchMethodException {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            try {
                final Method m = c.getDeclaredMethod(name, signature);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException(name + " on " + owner.getName() + " or its supertypes");
    }
}
