package com.gtnewhorizons.angelica.spirv.object;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.LinkedProgram;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.jetbrains.annotations.Nullable;

import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

public final class ShaderObjects<M, P extends LinkedProgram> {

    private static final int INITIAL_CAPACITY = 256;
    private static final int STAGE_COUNT = ShaderType.values().length;

    private final StageCompiler<M> compiler;
    private final Supplier<P> programFactory;
    private final Int2ObjectOpenHashMap<ShaderObject<M>> shaders = new Int2ObjectOpenHashMap<>();
    // Reads are lock-free: reassign this field after writing an element, or other threads may not see the write.
    private volatile P[] programs = emptyTable();
    private int nextId = 1;

    public ShaderObjects(StageCompiler<M> compiler, Supplier<P> programFactory) {
        this.compiler = compiler;
        this.programFactory = programFactory;
    }

    @SuppressWarnings("unchecked")
    private P[] emptyTable() {
        return (P[]) new LinkedProgram[INITIAL_CAPACITY];
    }

    public synchronized int createShader(int type) {
        final ShaderObject<M> shader = new ShaderObject<>(nextId, type);
        shaders.put(shader.id, shader);
        return nextId++;
    }

    public synchronized int createProgram() {
        final int id = nextId++;
        P[] table = programs;
        if (id >= table.length) table = Arrays.copyOf(table, Math.max(id + 1, table.length * 2));
        table[id] = programFactory.get();
        programs = table;
        return id;
    }

    public synchronized @Nullable ShaderObject<M> shader(int id) {
        return shaders.get(id);
    }

    public @Nullable P program(int id) {
        final P[] table = programs;
        return id >= 0 && id < table.length ? table[id] : null;
    }

    public synchronized void attach(int program, int shader) {
        final P prog = program(program);
        final ShaderObject<M> obj = shaders.get(shader);
        if (prog == null || obj == null || prog.attachedShaders.contains(shader)) return;
        prog.attachedShaders.add(shader);
        obj.attachCount++;
    }

    public synchronized void detach(int program, int shader) {
        final P prog = program(program);
        if (prog != null && prog.attachedShaders.rem(shader)) releaseAttachment(shader);
    }

    public synchronized void deleteShader(int id) {
        final ShaderObject<M> shader = shaders.get(id);
        if (shader == null) return;
        if (shader.attachCount > 0) shader.deletePending = true;
        else free(shader);
    }

    public synchronized int attachedCount(int program) {
        final P prog = program(program);
        return prog != null ? prog.attachedShaders.size() : 0;
    }

    public synchronized int copyAttached(int program, IntBuffer out) {
        final P prog = program(program);
        if (prog == null) return 0;
        final IntArrayList attached = prog.attachedShaders;
        final int count = Math.min(attached.size(), out.remaining());
        for (int i = 0; i < count; i++) out.put(out.position() + i, attached.getInt(i));
        return count;
    }

    public synchronized @Nullable P deleteProgram(int id, boolean current) {
        if (!current) return removeProgram(id);
        final P prog = program(id);
        if (prog != null) prog.deletePending = true;
        return null;
    }

    public @Nullable P programNoLongerCurrent(int id) {
        final P prog = program(id);
        return prog != null && prog.deletePending ? removeProgram(id) : null;
    }

    private synchronized @Nullable P removeProgram(int id) {
        final P prog = program(id);
        if (prog == null) return null;
        final P[] table = programs;
        table[id] = null;
        programs = table;
        final IntArrayList attached = prog.attachedShaders;
        for (int i = 0; i < attached.size(); i++) releaseAttachment(attached.getInt(i));
        attached.clear();
        return prog;
    }

    public synchronized ShaderObject<M> @Nullable [] stagesOrFailLink(P program) {
        @SuppressWarnings("unchecked")
        final ShaderObject<M>[] byStage = (ShaderObject<M>[]) new ShaderObject<?>[STAGE_COUNT];
        final IntArrayList attached = program.attachedShaders;
        program.glslVersion = 0;
        for (int i = 0; i < attached.size(); i++) {
            final ShaderObject<M> shader = shaders.get(attached.getInt(i));
            program.glslVersion = Math.max(program.glslVersion, shader.compiledVersion);
            final int stage = shader.stage.ordinal();
            if (byStage[stage] != null) {
                program.failLink("More than one " + shader.stage.name().toLowerCase(Locale.ROOT) + " shader is attached");
                return null;
            }
            byStage[stage] = shader;
        }
        return byStage;
    }

    public synchronized <T> T @Nullable [] copyStagesOrFailLink(P program, IntFunction<T[]> newArray, Function<ShaderObject<M>, T> copy) {
        final ShaderObject<M>[] byStage = stagesOrFailLink(program);
        if (byStage == null) return null;
        final T[] copies = newArray.apply(byStage.length);
        for (int i = 0; i < byStage.length; i++) if (byStage[i] != null) copies[i] = copy.apply(byStage[i]);
        return copies;
    }

    public void releaseAll(Consumer<? super P> releaseProgram) {
        final P[] released;
        synchronized (this) {
            released = programs;
            programs = emptyTable();
            for (ShaderObject<M> shader : shaders.values()) compiler.discard(shader);
            shaders.clear();
        }
        for (P program : released) if (program != null) releaseProgram.accept(program);
    }

    private void releaseAttachment(int id) {
        final ShaderObject<M> shader = shaders.get(id);
        if (--shader.attachCount == 0 && shader.deletePending) free(shader);
    }

    private void free(ShaderObject<M> shader) {
        shaders.remove(shader.id);
        compiler.discard(shader);
    }
}
