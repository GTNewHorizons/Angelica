package com.gtnewhorizons.angelica.vulkan.query;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.IssuedState;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.gl.NameTable;
import com.gtnewhorizons.angelica.vulkan.gl.RecorderState;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import com.gtnewhorizons.angelica.vulkan.query.QueryObject.Kind;
import com.gtnewhorizons.angelica.vulkan.query.QueryObject.Status;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;

public final class QueryManager {

    public static final long NOTHING = -1L;

    private static final int POINTS = 2;

    private static final class Query {
        final Context context;
        int target;
        boolean active;
        boolean lost;
        @Nullable QueryObject gpu;

        Query(Context context) {
            this.context = context;
        }

        long value() {
            return gpu == null ? 0L : gpu.value;
        }
    }

    private static final class Context {
        final GLContextState state;
        final Query[] active = new Query[POINTS];
        long lastProfilerTime;

        Context(GLContextState state) {
            this.state = state;
        }
    }

    private final VulkanSession session;
    private final NameTable<Query> names = new NameTable<>();
    private final ConcurrentHashMap<GLContextState, Context> contexts = new ConcurrentHashMap<>();

    public QueryManager(VulkanSession session) {
        this.session = session;
    }

    private static GLContextState current(String call) {
        GLStateManager.requireContext(call);
        return GLStateManager.ctx();
    }

    private Context context(GLContextState c) {
        final Context known = contexts.get(c);
        return known != null ? known : contexts.computeIfAbsent(c, Context::new);
    }

    private @Nullable Query owned(GLContextState c, int id) {
        final Query q = names.get(id);
        return q != null && q.context.state == c ? q : null;
    }

    private static void invalidOperation() {
        GLStateManager.recordError(GL11.GL_INVALID_OPERATION);
    }

    public int gen() {
        final Context h = context(current("glGenQueries"));
        final int id = names.gen();
        names.putIfAbsent(id, new Query(h));
        return id;
    }

    public boolean isQuery(int id) {
        final Query q = owned(current("glIsQuery"), id);
        return q != null && q.target != 0;
    }

    public void delete(int id) {
        final Query q = owned(current("glDeleteQueries"), id);
        if (q == null) return;
        if (q.active) finish(q);
        if (q.gpu != null) {
            if (q.gpu.users == 0) session.recorder().queries.delete(q.gpu);
            else session.recorder().queries.release(q.gpu);
        }
        names.delete(id);
    }

    public void begin(int target, int id) {
        final GLContextState c = current("glBeginQuery");
        final int index = bindingIndex(target);
        if (index < 0) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final Query q = owned(c, id);
        if (q == null || q.context.active[index] != null || hasOtherTarget(q, target)) {
            invalidOperation();
            return;
        }
        restart(q, target);
        final RecorderState r = session.recorder();
        final RecorderQueries queries = r.queries;
        if (queries.needsNewPass()) r.scope.end();
        final Kind kind = kind(queries, target);
        if (kind != null) {
            queries.begin(gpu(queries, q), kind);
            reportLost(q);
        }
        q.active = true;
        q.context.active[index] = q;
    }

    private static boolean hasOtherTarget(Query q, int target) {
        return q.target != 0 && q.target != target;
    }

    private static void restart(Query q, int target) {
        q.target = target;
        q.lost = false;
    }

    private static QueryObject gpu(RecorderQueries queries, Query q) {
        if (q.gpu != null && q.gpu.users != 0) {
            queries.release(q.gpu);
            q.gpu = null;
        }
        if (q.gpu == null) q.gpu = new QueryObject();
        return q.gpu;
    }

    public void end(int target) {
        final GLContextState c = current("glEndQuery");
        final int index = bindingIndex(target);
        if (index < 0) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final Context h = contexts.get(c);
        final Query q = h == null ? null : h.active[index];
        if (q == null || q.target != target) invalidOperation();
        else finish(q);
    }

    private void finish(Query q) {
        q.active = false;
        q.context.active[bindingIndex(q.target)] = null;
        if (q.gpu != null && q.gpu.active) session.recorder().queries.end(q.gpu.kind);
    }

    public void counter(int id, int target) {
        final GLContextState c = current("glQueryCounter");
        if (target != GL33.GL_TIMESTAMP) {
            GLStateManager.recordError(GL11.GL_INVALID_ENUM);
            return;
        }
        final Query q = owned(c, id);
        if (q == null || hasOtherTarget(q, target)) {
            invalidOperation();
            return;
        }
        restart(q, target);
        final RecorderQueries queries = session.recorder().queries;
        if (kind(queries, target) != null) {
            queries.counter(gpu(queries, q));
            reportLost(q);
        }
    }

    public void profilerCounter(int id) {
        final GLContextState c = current("a GPU zone");
        final RecorderQueries queries = session.recorder().queries;
        final Query q = owned(c, id);
        if (!queries.timesOnlyPasses() || q == null || hasOtherTarget(q, GL33.GL_TIMESTAMP) || kind(queries, GL33.GL_TIMESTAMP) == null) {
            counter(id, GL33.GL_TIMESTAMP);
            return;
        }
        restart(q, GL33.GL_TIMESTAMP);
        final QueryObject before = q.gpu;
        q.gpu = queries.sharedTime();
        if (before == null) return;
        if (before.users == 0) queries.delete(before);
        else queries.release(before);
    }

    public boolean isProfilerTimeReady(int id) {
        final Query q = owned(current("a GPU zone"), id);
        return q == null || isSettled(q, false);
    }

    public long profilerTime(int id) {
        final GLContextState c = current("a GPU zone");
        final Query q = owned(c, id);
        if (q == null) return 0L;
        final boolean known = isSettled(q, true) && !q.lost;
        if (known) q.context.lastProfilerTime = q.value();
        return q.context.lastProfilerTime;
    }

    private static void reportLost(Query q) {
        if (q.gpu.lost) GLStateManager.recordError(GL11.GL_OUT_OF_MEMORY);
    }

    public long get(int id, int pname) {
        final GLContextState c = current("glGetQueryObject");
        final Query q = owned(c, id);
        if (q == null || q.active || q.target == 0 || IssuedState.boundBuffer(c, GL44.GL_QUERY_BUFFER) != 0) {
            invalidOperation();
            return NOTHING;
        }
        switch (pname) {
            case GL45.GL_QUERY_TARGET -> {
                return q.target;
            }
            case GL15.GL_QUERY_RESULT, GL44.GL_QUERY_RESULT_NO_WAIT, GL15.GL_QUERY_RESULT_AVAILABLE -> {
                final boolean asks = pname == GL15.GL_QUERY_RESULT_AVAILABLE;
                final boolean ready = isSettled(q, pname == GL15.GL_QUERY_RESULT);
                if (q.lost) {
                    invalidOperation();
                    return asks ? GL11.GL_TRUE : NOTHING;
                }
                if (asks) return ready ? GL11.GL_TRUE : GL11.GL_FALSE;
                return ready ? q.value() : NOTHING;
            }
            default -> {
                GLStateManager.recordError(GL11.GL_INVALID_ENUM);
                return NOTHING;
            }
        }
    }

    private boolean isSettled(Query q, boolean wait) {
        if (q.gpu == null || q.lost) return true;
        switch (session.recorder().queries.result(q.gpu, wait)) {
            case OK -> {}
            case PENDING -> {
                return false;
            }
            case NO_RESULT -> q.lost = true;
        }
        return true;
    }

    public long gpuTimestamp() {
        current("glGetInteger64(GL_TIMESTAMP)");
        final RecorderQueries queries = session.recorder().queries;
        if (kind(queries, GL33.GL_TIMESTAMP) == null) return 0L;
        final QueryObject now = new QueryObject();
        queries.counter(now);
        return queries.result(now, true) == Status.OK ? now.value : 0L;
    }

    public void contextLeaving(GLContextState c) {
        final Context h = contexts.get(c);
        final RecorderQueries queries = session.recorder().queries;
        if (h != null) {
            for (Query q : h.active) {
                if (q != null) finish(q);
            }
            names.forEach(q -> {
                if (q.context == h && q.gpu != null) queries.lose(q.gpu);
            });
        }
        queries.destroyFreePools();
    }

    public void threadDied(GLContextState c) {
        names.forEach(q -> {
            if (q.context.state != c || q.gpu == null || !q.gpu.active && q.gpu.head < 0) return;
            q.gpu = null;
            q.lost = true;
        });
    }

    private static int bindingIndex(int target) {
        return switch (target) {
            case GL15.GL_SAMPLES_PASSED, GL33.GL_ANY_SAMPLES_PASSED, GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE -> 0;
            case GL33.GL_TIME_ELAPSED -> 1;
            default -> -1;
        };
    }

    private static @Nullable Kind kind(RecorderQueries queries, int target) {
        return switch (target) {
            case GL15.GL_SAMPLES_PASSED -> {
                if (queries.supports(Kind.SAMPLES_PASSED)) yield Kind.SAMPLES_PASSED;
                Approximation.SAMPLE_COUNT.report();
                yield Kind.ANY_SAMPLES_PASSED;
            }
            case GL33.GL_ANY_SAMPLES_PASSED, GL43.GL_ANY_SAMPLES_PASSED_CONSERVATIVE -> Kind.ANY_SAMPLES_PASSED;
            case GL33.GL_TIME_ELAPSED -> supported(queries, Kind.TIME_ELAPSED);
            default -> supported(queries, Kind.TIMESTAMP);
        };
    }

    private static @Nullable Kind supported(RecorderQueries queries, Kind kind) {
        if (queries.supports(kind)) return kind;
        Approximation.TIMESTAMPS.report();
        return null;
    }
}
