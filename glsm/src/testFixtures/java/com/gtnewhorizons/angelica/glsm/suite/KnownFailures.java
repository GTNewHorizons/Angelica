package com.gtnewhorizons.angelica.glsm.suite;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Shared GL tests that a backend fails. Bugs and missing features still run, to tell us when they work. */
public final class KnownFailures {

    record Failure(String reason, boolean runs) {}

    private final Map<String, Failure> failures = new HashMap<>();
    private final Map<String, Failure> unsafe = new HashMap<>();

    /** A wrong picture, lost data or a wrong answer. */
    public void bug(String reason, String... tests) {
        add(failures, new Failure("bug: " + reason, true), tests);
    }

    /** A feature that nobody has built yet. */
    public void missing(String reason, String... tests) {
        add(failures, new Failure("missing: " + reason, true), tests);
    }

    /** Nothing but the error of a call that GL refuses is missing. */
    public void harmless(String reason, String... tests) {
        add(failures, new Failure("harmless: " + reason, false), tests);
    }

    /** The driver is wrong, or drivers differ. */
    public void driver(String reason, String... tests) {
        add(failures, new Failure("driver: " + reason, false), tests);
    }

    /** Can crash or hang, or passes by chance. Wins over the other kinds. */
    public void unsafe(String reason, String... tests) {
        add(unsafe, new Failure("unsafe: " + reason, false), tests);
    }

    private static void add(Map<String, Failure> to, Failure failure, String... tests) {
        for (String test : tests) {
            final Failure other = to.put(test, failure);
            if (other != null) throw new IllegalArgumentException(test + " is listed twice: " + other.reason() + ", " + failure.reason());
        }
    }

    Failure of(String test, String method) {
        final Failure stopped = unsafe.getOrDefault(test, unsafe.get(method));
        return stopped != null ? stopped : failures.getOrDefault(test, failures.get(method));
    }

    Set<String> tests() {
        final Set<String> tests = new TreeSet<>(failures.keySet());
        tests.addAll(unsafe.keySet());
        return tests;
    }
}
