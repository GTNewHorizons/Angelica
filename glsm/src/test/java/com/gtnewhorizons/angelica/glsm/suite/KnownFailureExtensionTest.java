package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

@GLCoreTest
class KnownFailureExtensionTest {

    @Tag("suite-fixture")
    static class Holder {
        @Nested class Rows extends RowsSuite {}
    }

    abstract static class RowsSuite extends GlSuite {
        @Test void green() {}
        @Test void red() { fail("red"); }
        @Test void redBug() { fail("red"); }
        @Test void bugWithError() { GLSMDraws.glPrimitiveRestartIndex(0); GLSMDraws.glProvokingVertex(1); }
        @Test void bugWithNewException() { throw new NullPointerException("new"); }
        @Test void fixedBug() {}
        @Test void missing() { throw new UnsupportedOperationException(); }
        @Test void harmless() { fail("ran"); }
        @Test void driver() { fail("ran"); }
        @Test void unsafe() { fail("ran"); }
        @ParameterizedTest(name = "{0}") @ValueSource(strings = {"bug", "red", "green", "unsafe"}) void row(String name) { if (!name.equals("green")) fail(name); }
    }

    private static Map<String, String> run(KnownFailures failures) {
        final GlBackend real = GlSuite.backend();
        final Map<String, String> results = new TreeMap<>();
        GlSuite.setBackend(new GlBackend() {
            @Override public void nextFrame() { real.nextFrame(); }
            @Override public int[] window() { return real.window(); }
            @Override public boolean has(Need need) { return real.has(need); }
            @Override public KnownFailures knownFailures() { return failures; }
        });
        try {
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(DiscoverySelectors.selectClass(Holder.class)).build(), new TestExecutionListener() {
                @Override
                public void executionFinished(TestIdentifier test, TestExecutionResult result) {
                    if (test.isTest() || result.getThrowable().isPresent()) results.put(test.getDisplayName(), result.getStatus() + result.getThrowable().map(t -> " " + t.getMessage()).orElse(""));
                }
            });
        } finally {
            GlSuite.setBackend(real);
        }
        return results;
    }

    @Test
    void aBugIsSkippedUntilItWorks() {
        final KnownFailures failures = new KnownFailures();
        failures.bug("one", "RowsSuite.redBug", "RowsSuite.bugWithError", "RowsSuite.bugWithNewException", "RowsSuite.row[bug]", "RowsSuite.row[unsafe]", "RowsSuite.unsafe");
        failures.bug("two", "RowsSuite.fixedBug");
        failures.missing("three", "RowsSuite.missing");
        failures.harmless("four", "RowsSuite.harmless");
        failures.driver("five", "RowsSuite.driver");
        failures.unsafe("six", "RowsSuite.unsafe", "RowsSuite.row[unsafe]");
        final Map<String, String> expected = new TreeMap<>();
        expected.put("green()", "SUCCESSFUL");
        expected.put("red()", "FAILED red");
        expected.put("redBug()", "ABORTED bug: one");
        expected.put("bugWithError()", "ABORTED bug: one");
        expected.put("bugWithNewException()", "FAILED new");
        expected.put("fixedBug()", "FAILED RowsSuite.fixedBug works now, take it off the known failures: bug: two");
        expected.put("missing()", "ABORTED missing: three");
        expected.put("harmless()", "ABORTED harmless: four");
        expected.put("driver()", "ABORTED driver: five");
        expected.put("unsafe()", "ABORTED unsafe: six");
        expected.put("bug", "ABORTED bug: one");
        expected.put("unsafe", "ABORTED unsafe: six");
        expected.put("red", "FAILED red");
        expected.put("green", "SUCCESSFUL");
        assertEquals(expected, run(failures));
    }

    @Test
    void anEntryWithoutATestFailsItsSuite() {
        for (String entry : new String[] {"RowsSuite.gone", "RowsSuite.row[gone]", "GoneSuite.red"}) {
            final KnownFailures failures = new KnownFailures();
            failures.unsafe("stale", entry);
            assertEquals("FAILED known failures that match no test ==> expected: <[]> but was: <[" + entry + "]>", run(failures).get("Rows"));
        }
    }
}
