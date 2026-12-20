package com.gtnewhorizons.angelica.sdlgpu.shader.cross;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.spvc.Spvc;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

public final class CrossCompileUtil {

    private static final Logger LOG = LogManager.getLogger("Angelica-SDLGPU");

    public static final AtomicInteger SHADER_DUMP_COUNTER = new AtomicInteger();

    private static final class SpvcId {
        static final String VALUE = ShaderCacheIO.libraryId(Spvc.getLibrary());
    }

    private CrossCompileUtil() {}

    public static String spvcId() {
        return SpvcId.VALUE;
    }

    public static String stageSuffix(int glShaderType) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) return "vert";
        if (glShaderType == GL20.GL_FRAGMENT_SHADER) return "frag";
        if (glShaderType == GL32.GL_GEOMETRY_SHADER) return "geom";
        if (glShaderType == GL43.GL_COMPUTE_SHADER) return "comp";
        return "unknown";
    }

    public static void dumpSpirv(ByteBuffer spirv, int id, int glShaderType) {
        final Path dir = SystemProperties.shaderDumpDir("cross");
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            final ByteBuffer dup = spirv.duplicate();
            final byte[] bytes = new byte[dup.remaining()];
            dup.get(bytes);
            Files.write(dir.resolve(id + "." + stageSuffix(glShaderType) + ".spv"), bytes);
        } catch (IOException e) {
            LOG.warn("Failed to dump SPIR-V #{}: {}", id, e.getMessage());
        }
    }

    public static void dumpText(String src, int id, int glShaderType, String ext) {
        final Path dir = SystemProperties.shaderDumpDir("cross");
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(id + "." + stageSuffix(glShaderType) + "." + ext), src, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("Failed to dump {} #{}: {}", ext, id, e.getMessage());
        }
    }

    public static void dumpBytes(ByteBuffer data, int id, int glShaderType, String ext) {
        final Path dir = SystemProperties.shaderDumpDir("cross");
        if (dir == null) return;
        try {
            Files.createDirectories(dir);
            final ByteBuffer dup = data.duplicate();
            final byte[] bytes = new byte[dup.remaining()];
            dup.get(bytes);
            Files.write(dir.resolve(id + "." + stageSuffix(glShaderType) + "." + ext), bytes);
        } catch (IOException e) {
            LOG.warn("Failed to dump {} #{}: {}", ext, id, e.getMessage());
        }
    }

    public static RuntimeException spvcError(long ctx, String backend, String stage) {
        final String msg = Spvc.spvc_context_get_last_error_string(ctx);
        return new RuntimeException(backend + " cross-compile failed at " + stage + ": " + (msg != null ? msg : "(no message)"));
    }
}
