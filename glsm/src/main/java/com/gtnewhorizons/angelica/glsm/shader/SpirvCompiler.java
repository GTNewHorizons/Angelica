package com.gtnewhorizons.angelica.glsm.shader;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memUTF8;

/** GLSL -> SPIR-V via shaderc */
@Lwjgl3Aware
public final class SpirvCompiler {
    private static final Logger LOGGER = LogManager.getLogger("SpirvCompiler");

    private static final ThreadLocal<Long> COMPILER = ThreadLocal.withInitial(() -> {
        final long c = Shaderc.shaderc_compiler_initialize();
        if (c == 0L) throw new IllegalStateException("shaderc_compiler_initialize failed");
        return c;
    });

    private static final int SPIRV_HEADER_WORDS = 5;
    private static final Path FAILURE_DIR = Paths.get("shaderc_failures");
    private static final AtomicInteger FAILURE_COUNTER = new AtomicInteger();

    private static final int CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<CacheKey, byte[]> CACHE = new Object2ObjectLinkedOpenHashMap<>();

    @Lwjgl3Aware
    private static final class Toolchain {
        static final String ID = ShaderCacheIO.libraryId(Shaderc.getLibrary());
    }

    private record CacheKey(String source, int shaderKind, Options opts) {}

    private SpirvCompiler() {}

    public record Options(int targetEnv, int envVersion, boolean vulkanRulesRelaxed, boolean autoBindUniforms, boolean autoMapLocations, boolean autoCombinedImageSampler, int forcedVersion, int forcedProfile) {

        public static Options vulkanRelaxed() {
            return new Options(Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_0, true, true, true, true, 0, 0);
        }

        public static Options vulkanForced460Core() {
            return new Options(Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_0, true, true, true, false, 460, Shaderc.shaderc_profile_core);
        }
    }

    public record Result(@Nullable ByteBuffer spirv, @Nullable String error, @Nullable Path dumpPath) {}

    public static Result compile(String source, int shaderKind, String debugName, Options opts) {
        return compile(source, shaderKind, debugName, opts, true);
    }

    public static Result compile(String source, int shaderKind, String debugName, Options opts, boolean diskCache) {
        final String cleanSrc = source.indexOf('\0') >= 0 ? source.replace("\0", "") : source;

        final CacheKey key = new CacheKey(cleanSrc, shaderKind, opts);
        final byte[] cached;
        synchronized (CACHE) {
            cached = CACHE.getAndMoveToFirst(key);
        }
        if (cached != null) return new Result(ShaderCacheIO.toNative(cached), null, null);

        ShaderDiskCache.Key diskKey = null;
        if (diskCache && ShaderDiskCache.isEnabled()) {
            diskKey = diskKey(cleanSrc, shaderKind, opts);
            final byte[] disk = ShaderDiskCache.get(diskKey);
            if (disk != null) {
                ShaderCacheIO.lruPut(CACHE, key, disk, CACHE_MAX);
                return new Result(ShaderCacheIO.toNative(disk), null, null);
            }
        }

        Result result = compileUncached(cleanSrc, shaderKind, debugName, opts);
        if (result.spirv() == null) {
            final String renamed = GlslVulkanPreprocess.renameUserFunctions(cleanSrc);
            final Result retry = renamed == null ? null : compileUncached(renamed, shaderKind, debugName, opts);
            if (retry == null || retry.spirv() == null) {
                return new Result(null, result.error(), writeFailureDump(debugName, shaderKind, result.error(), cleanSrc));
            }
            LOGGER.info("'{}' compiled after renaming its functions; shaderc rejected the original: {}", debugName, result.error());
            result = retry;
        }
        final ByteBuffer spirv = result.spirv();
        if (spirv != null) {
            final byte[] heap = ShaderCacheIO.toHeap(spirv);
            ShaderCacheIO.lruPut(CACHE, key, heap, CACHE_MAX);
            if (diskKey != null) ShaderDiskCache.put(diskKey, heap);
        }
        return result;
    }

    public static String toolchainId() {
        return Toolchain.ID;
    }

    static ShaderDiskCache.Key diskKey(String cleanSrc, int shaderKind, Options opts) {
        return ShaderDiskCache.key("spirv").str(toolchainId()).str(cleanSrc).i(shaderKind).str(opts.toString());
    }

    private static Result compileUncached(String cleanSrc, int shaderKind, String debugName, Options opts) {
        final long compiler = COMPILER.get();
        final long optionsHandle = Shaderc.shaderc_compile_options_initialize();
        if (optionsHandle == 0L) {
            return new Result(null, "shaderc_compile_options_initialize failed", null);
        }
        try {
            configureOptions(optionsHandle, opts);

            ByteBuffer srcBuf = null, nameBuf = null, entryBuf = null;
            long result = 0L;
            try {
                srcBuf = memUTF8(cleanSrc, false);
                nameBuf = memUTF8(debugName == null ? "shader" : debugName);
                entryBuf = memUTF8("main");
                result = Shaderc.shaderc_compile_into_spv(compiler, srcBuf, shaderKind, nameBuf, entryBuf, optionsHandle);
                if (result == 0L) {
                    return new Result(null, "shaderc_compile_into_spv returned null", null);
                }
                final int status = Shaderc.shaderc_result_get_compilation_status(result);
                if (status != Shaderc.shaderc_compilation_status_success) {
                    final String msg = Shaderc.shaderc_result_get_error_message(result);
                    return new Result(null, msg == null ? "(no error message)" : msg, null);
                }
                final ByteBuffer spirv = Shaderc.shaderc_result_get_bytes(result);
                if (spirv == null || spirv.remaining() == 0) {
                    return new Result(null, "shaderc returned empty SPIR-V", null);
                }
                if (cleanSrc.contains("rayQuery") && losesAccelerationStructure(spirv)) {
                    return new Result(null, "a ray query has no acceleration structure: nothing can bind one here, and the compiler drops one made from an address "
                        + "unless the argument of rayQueryInitializeEXT itself reads a sampler: accelerationStructureEXT(address + uint64_t(textureSize(aSampler, 0).x & 0))", null);
                }

                final ByteBuffer copy = MemoryUtil.memAlloc(spirv.remaining());
                copy.put(spirv);
                copy.flip();
                return new Result(copy, null, null);
            } finally {
                if (result != 0L) Shaderc.shaderc_result_release(result);
                if (entryBuf != null) memFree(entryBuf);
                if (nameBuf != null) memFree(nameBuf);
                if (srcBuf != null) memFree(srcBuf);
            }
        } finally {
            Shaderc.shaderc_compile_options_release(optionsHandle);
        }
    }

    static boolean losesAccelerationStructure(ByteBuffer spirv) {
        final IntBuffer words = spirv.slice().order(ByteOrder.nativeOrder()).asIntBuffer();
        final IntOpenHashSet pointers = new IntOpenHashSet();
        final IntOpenHashSet structures = new IntOpenHashSet();
        int type = 0;
        for (int at = SPIRV_HEADER_WORDS, count; at < words.limit(); at += count) {
            count = words.get(at) >>> 16;
            switch (words.get(at) & 0xFFFF) {
                case Spv.SpvOpTypeAccelerationStructureKHR -> type = words.get(at + 1);
                case Spv.SpvOpTypePointer -> {
                    if (type != 0 && words.get(at + 3) == type) pointers.add(words.get(at + 1));
                }
                case Spv.SpvOpVariable -> {
                    if (pointers.contains(words.get(at + 1))) return true;
                }
                case Spv.SpvOpConvertUToAccelerationStructureKHR -> structures.add(words.get(at + 2));
                case Spv.SpvOpFunctionCall -> {
                    if (words.get(at + 1) == type) structures.add(words.get(at + 2));
                }
                case Spv.SpvOpRayQueryInitializeKHR -> {
                    if (!structures.contains(words.get(at + 2))) return true;
                }
            }
        }
        return false;
    }

    public static String preprocess(String source, int shaderKind, String debugName, Options opts) {
        final String cleanSrc = source.indexOf('\0') >= 0 ? source.replace("\0", "") : source;
        final long compiler = COMPILER.get();
        final long optionsHandle = Shaderc.shaderc_compile_options_initialize();
        if (optionsHandle == 0L) return null;
        try {
            configureOptions(optionsHandle, opts);
            ByteBuffer srcBuf = null, nameBuf = null, entryBuf = null;
            long result = 0L;
            try {
                srcBuf = memUTF8(cleanSrc, false);
                nameBuf = memUTF8(debugName == null ? "shader" : debugName);
                entryBuf = memUTF8("main");
                result = Shaderc.shaderc_compile_into_preprocessed_text(compiler, srcBuf, shaderKind, nameBuf, entryBuf, optionsHandle);
                if (result == 0L) return null;
                if (Shaderc.shaderc_result_get_compilation_status(result) != Shaderc.shaderc_compilation_status_success) {
                    return null;
                }
                final ByteBuffer text = Shaderc.shaderc_result_get_bytes(result);
                if (text == null || text.remaining() == 0) return null;
                return MemoryUtil.memUTF8(text);
            } finally {
                if (result != 0L) Shaderc.shaderc_result_release(result);
                if (entryBuf != null) memFree(entryBuf);
                if (nameBuf != null) memFree(nameBuf);
                if (srcBuf != null) memFree(srcBuf);
            }
        } finally {
            Shaderc.shaderc_compile_options_release(optionsHandle);
        }
    }

    private static void configureOptions(long h, Options o) {
        Shaderc.shaderc_compile_options_set_target_env(h, o.targetEnv(), o.envVersion());
        Shaderc.shaderc_compile_options_set_source_language(h, Shaderc.shaderc_source_language_glsl);
        if (o.vulkanRulesRelaxed()) Shaderc.shaderc_compile_options_set_vulkan_rules_relaxed(h, true);
        if (o.autoBindUniforms()) Shaderc.shaderc_compile_options_set_auto_bind_uniforms(h, true);
        if (o.autoMapLocations()) Shaderc.shaderc_compile_options_set_auto_map_locations(h, true);
        if (o.autoCombinedImageSampler()) Shaderc.shaderc_compile_options_set_auto_combined_image_sampler(h, true);
        if (o.forcedVersion() != 0) {
            Shaderc.shaderc_compile_options_set_forced_version_profile(h, o.forcedVersion(), o.forcedProfile());
        }
    }

    public static void clearCache() {
        synchronized (CACHE) { CACHE.clear(); }
    }

    private static @Nullable Path writeFailureDump(String debugName, int shaderKind, String msg, String source) {
        try {
            Files.createDirectories(FAILURE_DIR);
            final int n = FAILURE_COUNTER.getAndIncrement();
            final Path p = FAILURE_DIR.resolve(String.format("%03d_%s_kind0x%s.glsl", n, debugName == null ? "shader" : debugName, Integer.toHexString(shaderKind)));
            final StringBuilder sb = new StringBuilder();
            sb.append("// shaderc errors:\n");
            if (msg != null) for (String line : msg.split("\\R")) sb.append("// ").append(line).append('\n');
            sb.append('\n').append(source);
            Files.writeString(p, sb.toString());
            return p;
        } catch (IOException e) {
            LOGGER.warn("Failed to write shaderc failure dump for '{}': {}", debugName, e.getMessage());
            return null;
        }
    }
}
