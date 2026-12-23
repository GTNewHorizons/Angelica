package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizons.angelica.glsm.shader.UniformDefaults;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL20;

import java.nio.IntBuffer;
import java.util.Map;

import static com.gtnewhorizons.angelica.glsm.GLStateManager.LOGGER;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class GlesUniformDefaults {

    private static final Int2ObjectOpenHashMap<Map<String, int[]>> byShader = new Int2ObjectOpenHashMap<>();

    private GlesUniformDefaults() {}

    static void sourced(int shader, Map<String, int[]> defaults) {
        UniformDefaults.warnNotEvaluated(LOGGER, shader, defaults);
        synchronized (byShader) {
            if (defaults.isEmpty()) byShader.remove(shader);
            else byShader.put(shader, defaults);
        }
    }

    static Map<String, int[]> of(int shader) {
        synchronized (byShader) {
            final Map<String, int[]> defaults = byShader.get(shader);
            return defaults == null ? Map.of() : defaults;
        }
    }

    static void forgetDeletedShaders() {
        synchronized (byShader) {
            byShader.keySet().removeIf((int shader) -> !RENDER_BACKEND.isShader(shader));
        }
    }

    static void write(int program, Map<String, int[]> defaults) {
        RENDER_BACKEND.useProgram(program);
        final int count = RENDER_BACKEND.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
        final int maxLength = RENDER_BACKEND.getProgrami(program, GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH);
        final IntBuffer sizeType = BufferUtils.createIntBuffer(2);
        for (int i = 0; i < count; i++) {
            final String name = RENDER_BACKEND.getActiveUniform(program, i, maxLength, sizeType);
            final int[] words = defaults.get(name.endsWith("[0]") ? name.substring(0, name.length() - 3) : name);
            if (words == null) continue;
            final IntBuffer buffer = BufferUtils.createIntBuffer(words.length);
            buffer.put(words).flip();
            RENDER_BACKEND.uniformWords(RENDER_BACKEND.getUniformLocation(program, name), sizeType.get(1), buffer);
        }
        GLSMPrograms.rebindActiveProgram();
    }
}
