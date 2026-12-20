package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import com.gtnewhorizons.angelica.glsm.texture.StorageImageReads;
import com.gtnewhorizons.angelica.spirv.SpirvTestShaders;
import com.gtnewhorizons.angelica.spirv.transform.ComputeSamplerAliasRewrite;
import com.gtnewhorizons.angelica.spirv.reflect.SpvImageFormatMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComputeSamplerAliasRewriteTest {

    private static final List<ComputeSamplerAliasRewrite.Alias> SRC_ALIASES_DST = List.of(new ComputeSamplerAliasRewrite.Alias("src", "dst", "rgba8"));

    @Test
    void formatQualifiersAreTheSpirvStorageImageFormats() {
        final Set<Integer> spirv = new HashSet<>();
        for (int spv = Spv.SpvImageFormatRgba32f; spv <= Spv.SpvImageFormatR8ui; spv++) spirv.add(SpvImageFormatMap.glInternalFormat(spv));
        for (InternalTextureFormat format : InternalTextureFormat.values()) {
            assertEquals(spirv.contains(format.getGlFormat()), StorageImageReads.formatQualifier(format.getGlFormat()) != null, format.name());
        }
    }

    @Test
    void rewriteClonesSamplerHelpersAndCompilesWithoutTheAliasedSamplers() {
        final String source = """
            #version 430 core
            layout(local_size_x = 8, local_size_y = 8, local_size_z = 8) in;
            uniform sampler3D floodfill_sampler;
            uniform sampler3D floodfill_sampler_copy;
            uniform int framemod2;
            writeonly uniform image3D floodfill_img;
            writeonly uniform image3D floodfill_img_copy;
            vec4 GetLightSample(sampler3D lightSampler, ivec3 pos) { return texelFetch(lightSampler, pos, 0); }
            vec4 GetLightCalculated(sampler3D lightSampler, ivec3 pos, ivec3 size) {
                vec4 px = GetLightSample(lightSampler, clamp(pos + ivec3(1, 0, 0), ivec3(0), size - 1));
                vec4 nx = GetLightSample(lightSampler, clamp(pos - ivec3(1, 0, 0), ivec3(0), size - 1));
                return (px + nx) * 0.5;
            }
            void main() {
                ivec3 pos = ivec3(gl_GlobalInvocationID);
                ivec3 size = textureSize(floodfill_sampler, 0);
                if (framemod2 == 0) imageStore(floodfill_img_copy, pos, GetLightCalculated(floodfill_sampler, pos, size));
                else imageStore(floodfill_img, pos, GetLightSample(floodfill_sampler_copy, pos));
            }
            """;
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), List.of(
            new ComputeSamplerAliasRewrite.Alias("floodfill_sampler", "floodfill_img", "rgba16f"),
            new ComputeSamplerAliasRewrite.Alias("floodfill_sampler_copy", "floodfill_img_copy", "rgba16f")));
        assertNull(result.reason(), result.reason());
        final String rewritten = result.source();
        assertFalse(rewritten.contains("floodfill_sampler"), rewritten);
        assertFalse(rewritten.contains("writeonly"), rewritten);
        assertEquals(3, rewritten.split("AngelicaAlias\\d+\\s*\\(\\s*ivec3\\s+pos").length - 1, () -> "two GetLightSample clones and one GetLightCalculated clone:\n" + rewritten);
        assertCompiledBindings(rewritten, Set.of(), Set.of("floodfill_img", "floodfill_img_copy"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "vec4 fetch(sampler2D src) { return texelFetch(src, ivec2(0), 0); } vec4 fetch(sampler2D src, int k) { return texelFetch(src, ivec2(k), 0); } | fetch(other) + fetch(other, 1) | | 2",
        "vec4 fetch(sampler2D); | fetch(other) | vec4 fetch(sampler2D src) { return texelFetch(src, ivec2(0), 0); } | 1",
    })
    void parameterNamedAfterTheAliasedSamplerKeepsReadingTheParameter(String before, String calls, String after, int parameterFetches) {
        final String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            uniform sampler2D other;
            writeonly uniform image2D dst;
            %s
            void main() { imageStore(dst, ivec2(0), %s + texelFetch(src, ivec2(0), 0)); }
            %s
            """.formatted(before, calls, after == null ? "" : after);
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), SRC_ALIASES_DST);
        assertNull(result.reason(), result.reason());
        final String rewritten = result.source();
        assertEquals(parameterFetches, occurrences(rewritten, "texelFetch(src,"), rewritten);
        assertEquals(1, occurrences(rewritten, "imageLoad(dst,"), rewritten);
        assertCompiledBindings(rewritten, Set.of("other"), Set.of("dst"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "texture(src, vec2(0.5))                       | used with texture()",
        "texelFetch(src, ivec2(0), lod)                | lod other than the literal 0",
        "vec2(textureSize(src, 1)), 0.0, 0.0           | lod other than the literal 0",
        "fetch(src) + fetch(other)                     | also receives another sampler",
    })
    void unprovableUsesKeepTheSampler(String expression, String reason) {
        final String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            uniform sampler2D other;
            uniform int lod;
            writeonly uniform image2D dst;
            vec4 fetch(sampler2D s) { return texelFetch(s, ivec2(0), 0); }
            void main() { imageStore(dst, ivec2(0), vec4(%s) + texelFetch(other, ivec2(0), 0)); }
            """.formatted(expression);
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), SRC_ALIASES_DST);
        assertNull(result.source(), () -> "rewrote:\n" + result.source());
        assertEquals("src", result.sampler());
        assertNotNull(result.reason());
        assertTrue(result.reason().contains(reason), result.reason());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "vec4 shadow(sampler2D s) { vec4 dst = texelFetch(s, ivec2(0), 0); return dst; } | shadow(src)",
        "vec4 shadow(sampler2D s, float dst) { return texelFetch(s, ivec2(0), 0) + dst; } | shadow(src, 1.0)",
    })
    void localNamedAfterTheImageKeepsTheSampler(String function, String call) {
        final String source = """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform sampler2D src;
            writeonly uniform image2D dst;
            %s
            void main() { imageStore(dst, ivec2(0), %s); }
            """.formatted(function, call);
        final ComputeSamplerAliasRewrite.Result result = ComputeSamplerAliasRewrite.rewrite(preprocess(source), SRC_ALIASES_DST);
        assertNull(result.source(), () -> "rewrote:\n" + result.source());
        assertEquals("src", result.sampler());
        assertTrue(result.reason().contains("named after image 'dst'"), result.reason());
    }

    private static void assertCompiledBindings(String rewritten, Set<String> samplers, Set<String> images) {
        final ByteBuffer spirv = SpirvTestShaders.compileOrFail(rewritten, Shaderc.shaderc_compute_shader, SpirvCompiler.Options.vulkanForced460Core());
        try {
            final ShaderManager.ComputeBindingMap map = ShaderManager.remapSpirvForComputeSDLGPU(spirv);
            assertEquals(samplers, Set.of(map.samplerNames()));
            assertEquals(images, Set.of(map.rwStorageTextureNames()));
        } finally {
            MemoryUtil.memFree(spirv);
        }
    }

    private static int occurrences(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) n++;
        return n;
    }

    private static String preprocess(String source) {
        final String transformed = ShaderManager.applyPrewarmTransformsFull(source, GL43.GL_COMPUTE_SHADER, null, null).source();
        final String pre = SpirvCompiler.preprocess(transformed, Shaderc.shaderc_compute_shader, "alias.comp", SpirvCompiler.Options.vulkanForced460Core());
        assertNotNull(pre);
        return pre;
    }
}
