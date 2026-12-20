package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelType;
import com.gtnewhorizons.angelica.glsm.texture.TextureType;
import net.coderbot.iris.gl.image.ImageInformation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.taumc.glsl.Transformer;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static net.coderbot.iris.pipeline.transform.TransformTestSupport.format;
import static net.coderbot.iris.pipeline.transform.TransformTestSupport.occurrences;
import static net.coderbot.iris.pipeline.transform.TransformTestSupport.parse;
import static net.coderbot.iris.pipeline.transform.TransformTestSupport.squash;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplerToStorageImageRewriterTest {

    @BeforeEach
    void setUp() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of());
    }

    @AfterEach
    void tearDown() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of());
    }

    private static String transformFragment(String src) {
        final Transformer t = parse(src);
        final Map<PatchShaderType, Transformer> trees = new EnumMap<>(PatchShaderType.class);
        trees.put(PatchShaderType.FRAGMENT, t);
        SamplerToStorageImageRewriter.transformGrouped(trees, null);
        return format(t);
    }

    @Test
    void integerSampler_texelFetchOnly_rewrittenToImageLoad() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("wsr_sampler", "wsr_img", "r16ui", 3, false)
        ));

        String src =
            "#version 460 core\n" +
            "uniform usampler3D wsr_sampler;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "    uint v = texelFetch(wsr_sampler, ivec3(1,2,3), 0).r;\n" +
            "    ivec3 size = textureSize(wsr_sampler, 0);\n" +
            "    fragColor = vec4(float(v) + float(size.x));\n" +
            "}\n";

        String out = transformFragment(src);
        assertFalse(out.contains("usampler3D wsr_sampler"), "old sampler declaration must be gone: " + out);
        assertTrue(out.contains("uimage3D wsr_img"), "image declaration must be injected: " + out);
        assertTrue(out.contains("readonly"), "image must be marked readonly: " + out);
        assertTrue(out.contains("layout(r16ui)"), "layout qualifier must be present: " + out);
        assertTrue(out.contains("imageLoad(wsr_img,"), "texelFetch must be rewritten to imageLoad: " + out);
        assertFalse(out.contains("texelFetch(wsr_img"), "texelFetch must not remain on image: " + out);
        assertFalse(out.contains("wsr_sampler"), "no reference to the old sampler name: " + out);
        assertTrue(out.contains("imageSize(wsr_img)"), "textureSize lod 0 must be rewritten to imageSize: " + out);
        assertFalse(out.contains("textureSize"), "textureSize must not remain: " + out);
    }

    static Stream<Arguments> abortingReads() {
        return Stream.of(
            Arguments.of("filtered read", new SamplerToStorageImageRewriter.Candidate("ff_sampler", "ff_img", "r16ui", 3, false),
                "#version 460 core\n" +
                "uniform usampler3D ff_sampler;\n" +
                "out vec4 fragColor;\n" +
                "void main() {\n" +
                "    uvec4 v = texture(ff_sampler, vec3(0.5, 0.5, 0.5));\n" +
                "    fragColor = vec4(float(v.r));\n" +
                "}\n",
                "usampler3D ff_sampler", "uimage3D"),
            Arguments.of("legacy texture2D read", new SamplerToStorageImageRewriter.Candidate("puddle_sampler", "puddle_img", "r8ui", 2, false),
                "#version 460 core\n" +
                "uniform usampler2D puddle_sampler;\n" +
                "out vec4 fragColor;\n" +
                "void main() {\n" +
                "    float noPuddles = texture2D(puddle_sampler, vec2(0.5)).r;\n" +
                "    fragColor = vec4(noPuddles);\n" +
                "}\n",
                "usampler2D puddle_sampler", "puddle_img"),
            Arguments.of("legacy texture3D read", new SamplerToStorageImageRewriter.Candidate("voxel_sampler", "voxel_img", "r16ui", 3, false),
                "#version 460 core\n" +
                "uniform usampler3D voxel_sampler;\n" +
                "out vec4 fragColor;\n" +
                "void main() {\n" +
                "    fragColor = vec4(float(texture3D(voxel_sampler, vec3(0.5)).r));\n" +
                "}\n",
                "usampler3D voxel_sampler", "voxel_img"),
            lodRow("texelFetch lod 1", "texelFetch(lod_sampler, ivec3(0), 1).r"),
            lodRow("textureSize lod 1", "textureSize(lod_sampler, 1).x"),
            lodRow("texelFetchOffset", "texelFetchOffset(lod_sampler, ivec3(0), 0, ivec3(1)).r"),
            lodRow("textureQueryLevels", "textureQueryLevels(lod_sampler)"));
    }

    private static Arguments lodRow(String name, String read) {
        return Arguments.of(name, new SamplerToStorageImageRewriter.Candidate("lod_sampler", "lod_img", "r16ui", 3, false),
            "#version 460 core\n" +
            "uniform usampler3D lod_sampler;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "    fragColor = vec4(float(" + read + "));\n" +
            "}\n",
            "usampler3D lod_sampler", "lod_img");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("abortingReads")
    void nonTexelFetchRead_abortsRewrite(String name, SamplerToStorageImageRewriter.Candidate candidate, String src, String samplerDecl, String injected) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(candidate));

        String out = transformFragment(src);
        assertTrue(out.contains(samplerDecl), "sampler must remain: " + out);
        assertFalse(out.contains(injected), "no image may be injected: " + out);
    }

    static Stream<Arguments> nonCandidates() {
        return Stream.of(
            Arguments.of("float sampler", "sampler3D ff_sampler",
                "#version 460 core\n" +
                "uniform sampler3D ff_sampler;\n" +
                "out vec4 fragColor;\n" +
                "void main() {\n" +
                "    fragColor = texelFetch(ff_sampler, ivec3(0), 0);\n" +
                "}\n"),
            Arguments.of("integer sampler", "usampler3D wsr_sampler",
                "#version 460 core\n" +
                "uniform usampler3D wsr_sampler;\n" +
                "out vec4 fragColor;\n" +
                "void main() { fragColor = vec4(float(texelFetch(wsr_sampler, ivec3(0), 0).r)); }\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("nonCandidates")
    void noActiveCandidates_unchanged(String name, String samplerDecl, String src) {
        String out = transformFragment(src);
        assertTrue(out.contains(samplerDecl), "sampler must remain when no candidates: " + out);
        assertFalse(out.contains("uimage3D"), out);
    }

    @Test
    void crossStage_samplerOnlyInFragment_vertexUntouched() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("wsr_sampler", "wsr_img", "r16ui", 3, false)
        ));

        String vs =
            "#version 460 core\n" +
            "void main() { gl_Position = vec4(0.0); }\n";
        String fs =
            "#version 460 core\n" +
            "uniform usampler3D wsr_sampler;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "    uvec4 v = texelFetch(wsr_sampler, ivec3(0), 0);\n" +
            "    fragColor = vec4(float(v.r));\n" +
            "}\n";

        Transformer vt = parse(vs);
        Transformer ft = parse(fs);
        Map<PatchShaderType, Transformer> trees = new EnumMap<>(PatchShaderType.class);
        trees.put(PatchShaderType.VERTEX, vt);
        trees.put(PatchShaderType.FRAGMENT, ft);
        SamplerToStorageImageRewriter.transformGrouped(trees, null);

        String fout = format(ft);
        assertFalse(fout.contains("usampler3D wsr_sampler"), fout);
        assertTrue(fout.contains("uimage3D wsr_img"), fout);
        assertTrue(fout.contains("imageLoad(wsr_img,"), fout);

        String vout = format(vt);
        assertFalse(vout.contains("uimage3D"), "vertex must be untouched: " + vout);
        assertFalse(vout.contains("wsr_img"), vout);
    }

    @Test
    void multipleCandidates_sameStage_rewriteAllWithoutAnchorBug() {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("wsr_sampler", "wsr_img", "r16ui", 3, false),
            new SamplerToStorageImageRewriter.Candidate("wsr_lod_sampler", "wsr_lod_img", "r8ui", 3, false),
            new SamplerToStorageImageRewriter.Candidate("voxel_sampler", "voxel_img", "r16ui", 3, false)
        ));

        String src =
            "#version 460 core\n" +
            "uniform mat4 someMatrix;\n" +
            "uniform usampler3D wsr_sampler;\n" +
            "uniform usampler3D wsr_lod_sampler;\n" +
            "uniform usampler3D voxel_sampler;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "    uint a = texelFetch(wsr_sampler, ivec3(0), 0).r;\n" +
            "    uint b = texelFetch(wsr_lod_sampler, ivec3(0), 0).r;\n" +
            "    uint c = texelFetch(voxel_sampler, ivec3(0), 0).r;\n" +
            "    fragColor = vec4(float(a + b + c));\n" +
            "}\n";

        String out = transformFragment(src);
        assertFalse(out.contains("usampler3D"), "no sampler declarations left: " + out);
        assertTrue(out.contains("uimage3D wsr_img"), out);
        assertTrue(out.contains("uimage3D wsr_lod_img"), out);
        assertTrue(out.contains("uimage3D voxel_img"), out);
        assertTrue(out.contains("imageLoad(wsr_img,"), out);
        assertTrue(out.contains("imageLoad(wsr_lod_img,"), out);
        assertTrue(out.contains("imageLoad(voxel_img,"), out);
    }

    static Stream<Arguments> declaredImages() {
        final String fetch = "    uvec4 v = texelFetch(wsr_sampler, ivec3(0), 0);\n    fragColor = vec4(float(v.r));\n";
        return Stream.of(
            Arguments.of("written in the stage", "layout(r16ui) writeonly uniform uimage3D wsr_img;", fetch + "    imageStore(wsr_img, ivec3(0), v);\n", "layout(r16ui)uniformuimage3Dwsr_img;", "imageLoad(wsr_img,"),
            Arguments.of("declared without a write or format", "writeonly uniform uimage3D wsr_img;", fetch, "layout(r16ui)readonlyuniformuimage3Dwsr_img;", "imageLoad(wsr_img,"),
            Arguments.of("a binding and only textureSize", "layout(binding = 3) writeonly uniform uimage3D wsr_img;", "    fragColor = vec4(float(textureSize(wsr_sampler, 0).x));\n", "layout(r16ui,binding=3)readonlyuniformuimage3Dwsr_img;", "imageSize(wsr_img)"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("declaredImages")
    void imageAlreadyDeclared_samplerMovesOntoIt(String name, String imageDecl, String body, String expectedDecl, String expectedRead) {
        SamplerToStorageImageRewriter.setActiveCandidates(Set.of(
            new SamplerToStorageImageRewriter.Candidate("wsr_sampler", "wsr_img", "r16ui", 3, false)
        ));

        String src =
            "#version 460 core\n" +
            "uniform usampler3D wsr_sampler;\n" +
            imageDecl + "\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            body +
            "}\n";

        String out = transformFragment(src);
        String squashed = squash(out);
        assertFalse(out.contains("wsr_sampler"), "the sampler is gone: " + out);
        assertFalse(out.contains("writeonly"), "the image is read now: " + out);
        assertFalse(out.contains("texelFetch") || out.contains("textureSize"), "every read moved onto the image: " + out);
        assertEquals(1, occurrences(out, "uimage3D wsr_img"), "the existing declaration is reused, not duplicated: " + out);
        assertTrue(squashed.contains(expectedDecl), out);
        assertTrue(squashed.contains(expectedRead), out);
        assertEquals(body.contains("imageStore"), squashed.contains("imageStore(wsr_img,"), out);
    }

    @Test
    void integerCustomImages_produceNoCandidates_onNonSdlBackend() {
        assertTrue(BackendManager.RENDER_BACKEND.supportsIntegerTextureSampling(), "test backend must support integer texture sampling for this to mean anything");

        final ImageInformation voxel = new ImageInformation("voxel_img", "voxel_sampler", TextureType.TEXTURE_3D,
            PixelFormat.RED_INTEGER, InternalTextureFormat.R16UI, PixelType.UNSIGNED_INT,
            512, 256, 512, true, false, 0.0f, 0.0f);

        assertTrue(SamplerToStorageImageRewriter.buildCandidates(List.of(voxel)).isEmpty(), "integer custom images must not become storage images off SDL-GPU");
    }
}
