package com.gtnewhorizons.angelica.glsm.suite;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.lwjgl.opengl.GL11;
import org.opentest4j.TestAbortedException;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/** Known failures: only a wrong result or a refused call counts, to keep new exceptions red. */
public final class KnownFailureExtension implements InvocationInterceptor, AfterAllCallback {

    private final Set<String> ran = new HashSet<>();

    @Override
    public void interceptTestMethod(Invocation<Void> row, ReflectiveInvocationContext<Method> method, ExtensionContext context) throws Throwable {
        run(row, method, name(method.getExecutable()));
    }

    @Override
    public void interceptTestTemplateMethod(Invocation<Void> row, ReflectiveInvocationContext<Method> method, ExtensionContext context) throws Throwable {
        run(row, method, name(method.getExecutable()) + "[" + context.getDisplayName() + "]");
    }

    private void run(Invocation<Void> row, ReflectiveInvocationContext<Method> method, String name) throws Throwable {
        final String every = name(method.getExecutable());
        final KnownFailures.Failure known = GlSuite.backend().knownFailures().of(name, every);
        ran.add(name);
        ran.add(every);
        if (known != null && !known.runs()) {
            row.skip();
            throw new TestAbortedException(known.reason());
        }
        try {
            row.proceed();
            assertEquals(GL11.GL_NO_ERROR, GlState.takeError(), "GL error left by the row");
        } catch (TestAbortedException skipped) {
            throw skipped;
        } catch (Throwable failure) {
            if (known == null || !isWrongResultOrRefusal(failure)) throw failure;
            GlState.recover();
            throw new TestAbortedException(known.reason(), failure);
        }
        if (known != null) fail(name + " works now, take it off the known failures: " + known.reason());
    }

    private static boolean isWrongResultOrRefusal(Throwable failure) {
        return failure instanceof AssertionError || failure instanceof UnsupportedOperationException || failure instanceof IllegalArgumentException || failure instanceof IllegalStateException;
    }

    private static String name(Method method) {
        return method.getDeclaringClass().getSimpleName() + "." + method.getName();
    }

    /** A row is only missed when its method ran, so that a run of single tests stays green. */
    @Override
    public void afterAll(ExtensionContext context) {
        final Class<?> suite = context.getRequiredTestClass();
        if (suite.getEnclosingClass() == null) return;
        final Set<String> suites = new HashSet<>();
        for (Class<?> nested : suite.getEnclosingClass().getDeclaredClasses()) suites.add(nested.getSuperclass().getSimpleName());
        final Set<String> methods = new HashSet<>();
        for (Method method : suite.getSuperclass().getDeclaredMethods()) methods.add(name(method));
        final List<String> stale = new ArrayList<>();
        for (String entry : GlSuite.backend().knownFailures().tests()) {
            final String method = entry.split("\\[")[0];
            final String owner = entry.split("\\.")[0];
            if (!suites.contains(owner)) stale.add(entry);
            else if (owner.equals(suite.getSuperclass().getSimpleName()) && (!methods.contains(method) || ran.contains(method) && !ran.contains(entry))) stale.add(entry);
        }
        assertEquals(new ArrayList<>(), stale, "known failures that match no test");
    }
}
