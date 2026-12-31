package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL15;

import java.util.function.IntSupplier;

public final class Queries {

    private final IntArrayList queries = new IntArrayList();

    void delete() {
        for (int i = 0; i < queries.size(); i++) GLSMQueries.glDeleteQueries(queries.getInt(i));
        queries.clear();
    }

    public int gen() {
        final int query = GLSMQueries.glGenQueries();
        queries.add(query);
        return query;
    }

    public int around(int target, Runnable work) {
        final int query = gen();
        again(target, query, work);
        return query;
    }

    public static void again(int target, int query, Runnable work) {
        GLSMQueries.glBeginQuery(target, query);
        work.run();
        GLSMQueries.glEndQuery(target);
    }

    public static long samples(long exact) {
        return GlSuite.backend().has(Need.SAMPLE_COUNTS) ? exact : Math.min(1L, exact);
    }

    public static int until(int wanted, IntSupplier poll) {
        final long deadline = System.nanoTime() + 1_000_000_000L;
        int got;
        do {
            got = poll.getAsInt();
        } while (got != wanted && System.nanoTime() < deadline);
        return got;
    }

    public static long result(int query) {
        return GLSMQueries.glGetQueryObjectui64(query, GL15.GL_QUERY_RESULT);
    }
}
