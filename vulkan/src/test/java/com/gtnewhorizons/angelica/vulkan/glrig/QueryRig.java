package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.query.RecorderQueries;
import org.lwjgl.opengl.GL15;

import java.util.Set;
import java.util.stream.Collectors;

final class QueryRig {

    private QueryRig() {}

    static boolean isAvailable(int query) {
        return GLSMQueries.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0;
    }

    static void withDriver(Faults.Handler driver, Runnable body) {
        try (Faults intercepted = Faults.intercept(GlRig.session().operation().queries, "backend", driver)) {
            body.run();
        }
    }

    static void without(String kind, Runnable body) {
        final Set<?> all = Reflect.get(GlRig.session().operation().queries, "supported");
        with("supported", all.stream().filter(k -> !k.toString().startsWith(kind)).collect(Collectors.toSet()), body);
    }

    static void with(String field, Object value, Runnable body) {
        final RecorderQueries queries = GlRig.session().operation().queries;
        final Object before = Reflect.get(queries, field);
        Reflect.set(queries, field, value);
        try {
            body.run();
        } finally {
            Reflect.set(queries, field, before);
        }
    }
}
