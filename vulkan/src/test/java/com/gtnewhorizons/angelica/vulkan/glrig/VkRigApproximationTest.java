package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.suite.Buf;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.resource.FormatTable;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.vulkan.VK10;

import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.suite.Tex.C0;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.TEXTURE_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@VkGlRig
@Tag("vk-gl-rig-fallback")
class VkRigApproximationTest extends GlSuite {

    private static final int FBO = GL30.GL_FRAMEBUFFER;
    private static final int T2D = GL11.GL_TEXTURE_2D;
    private static final int RGBA = GL11.GL_RGBA;
    private static final int RGBA8 = GL11.GL_RGBA8;
    private static final int UBYTE = GL11.GL_UNSIGNED_BYTE;
    private static final int STRIP = GL11.GL_TRIANGLE_STRIP;

    private static final String VS = "#version 460 core\nvoid main() { gl_Position = vec4(vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0, 0.0, 1.0); }\n";
    private static final String WHITE_FS = "#version 460 core\nout vec4 color;\nvoid main() { color = vec4(1.0); }\n";

    @BeforeEach
    void setUp() {
        draw.array();
        GLSMRasterizer.glViewport(0, 0, TEXTURE_SIZE, TEXTURE_SIZE);
    }

    private static final BooleanSupplier SIGNED_TARGETS_LACK = () -> VkKnownFailures.formatLacks(VK10.VK_FORMAT_R8G8B8A8_SNORM,
        VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT | VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT);

    private record Row(Approximation result, BooleanSupplier approximated, BiConsumer<VkRigApproximationTest, Boolean> body) {
        @Override
        public String toString() {
            return result.name();
        }
    }

    private static Row row(Approximation result, BooleanSupplier approximated, BiConsumer<VkRigApproximationTest, Boolean> body) {
        return new Row(result, approximated, body);
    }

    private static Row row(Approximation result, DeviceFeature feature, BiConsumer<VkRigApproximationTest, Boolean> body) {
        return new Row(result, () -> !GlRig.device().caps().has(feature), body);
    }

    static Stream<Row> rows() {
        return Stream.of(
            row(Approximation.SIGNED_TARGET, SIGNED_TARGETS_LACK, (t, approximated) -> {
                final int texture = t.tex.texture(GL31.GL_RGBA8_SNORM, TEXTURE_SIZE, TEXTURE_SIZE, RGBA, GL11.GL_BYTE);
                t.tex.fbo(FBO, C0, texture);
                t.strip("vec4(-2.0, 0.5, 0.0, 1.0)");
                final float[] texel = Tex.floatsOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE);
                assertEquals(approximated ? -2f : -1f, texel[0], 0.01f);
                assertEquals(0.5f, texel[1], 0.01f);
            }),
            row(Approximation.SMOOTH_LINES, DeviceFeature.SMOOTH_LINES, VkRigApproximationTest::smoothLine),
            row(Approximation.IMAGE_FEEDBACK, () -> true, VkRigApproximationTest::imageFeedback),
            row(Approximation.IMAGE_COPY, SIGNED_TARGETS_LACK, (t, approximated) -> {
                final int source = t.tex.texture(GL31.GL_RGBA8_SNORM, 1, 1, RGBA, GL11.GL_BYTE, RED);
                final int destination = t.tex.texture(GL30.GL_RGBA8UI, 1, 1, GL30.GL_RGBA_INTEGER, UBYTE, 7);
                GLSMTextures.glCopyImageSubData(source, T2D, 0, 0, 0, 0, destination, T2D, 0, 0, 0, 0, 1, 1, 1);
                assertArrayEquals(new int[] {approximated ? 7 : RED}, Buf.ints(Tex.level(T2D, destination, 0, GL30.GL_RGBA_INTEGER, UBYTE, 4)));
            }),
            row(Approximation.ADJACENCY, DeviceFeature.GEOMETRY_SHADER, (t, _) -> {
                t.target();
                t.draws(GL32.GL_LINES_ADJACENCY, 4, VS, WHITE_FS);
            }));
    }

    @ParameterizedTest
    @MethodSource("rows")
    void anApproximationIsReportedWhereItIsUsed(Row row) {
        final boolean approximated = row.approximated.getAsBoolean();
        Approximations.forget(row.result);
        row.body.accept(this, approximated);
        assertEquals(approximated, Approximations.reported(row.result));
    }

    private void draws(int mode, int count, String vertex, String fragment) {
        GLSMPrograms.glUseProgram(programs.link(vertex, fragment));
        GLSMDraws.glDrawArrays(mode, 0, count);
    }

    private void strip(String color) {
        draws(STRIP, 4, VS, WHITE_FS.replace("vec4(1.0)", color));
    }

    private int target() {
        final int texture = tex.black(RGBA8, TEXTURE_SIZE, TEXTURE_SIZE);
        tex.fbo(FBO, C0, texture);
        return texture;
    }

    private void smoothLine(boolean approximated) {
        target();
        Tex.clear(rgba(0, 0, 0, 255));
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMEnable.glEnable(GL11.GL_LINE_SMOOTH);
        draws(GL11.GL_LINES, 2, "#version 460 core\nvoid main() { gl_Position = vec4(gl_VertexID * 1.8 - 0.9, gl_VertexID * 0.55 - 0.3, 0.0, 1.0); }\n", WHITE_FS);
        final int[] reds = Arrays.stream(Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE)).map(texel -> texel & 0xFF).filter(red -> red != 0).toArray();
        assertTrue(reds.length > 0, "a line was drawn");
        assertEquals(approximated, Arrays.stream(reds).allMatch(red -> red == 255), () -> "partial coverage: " + Arrays.toString(reds));
    }

    private void store(int texture, String image, String value) {
        target();
        GLSMTextures.glBindImageTexture(0, texture, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RG16UI);
        draws(STRIP, 4, VS, "#version 460 core\nlayout(binding = 0) writeonly uniform " + image + " image;\nout vec4 color;\nvoid main() { imageStore(image, ivec2(0), " + value + "); color = vec4(0.0); }\n");
        GLSMBuffers.glMemoryBarrier(GL42.GL_ALL_BARRIER_BITS);
    }

    private int uintImage() {
        GlRig.require(DeviceFeature.SHADER_STORAGE_IMAGE_WRITE_WITHOUT_FORMAT);
        return tex.texture(GL30.GL_RG16UI, TEXTURE_SIZE, TEXTURE_SIZE, GL30.GL_RG_INTEGER, GL11.GL_UNSIGNED_SHORT, new int[TEXTURE_SIZE * TEXTURE_SIZE]);
    }

    private int storedUint(int texture) {
        store(texture, "uimage2D", "uvec4(7u)");
        return Tex.level(T2D, texture, 0, GL30.GL_RED_INTEGER, UBYTE, TEXTURE_SIZE * TEXTURE_SIZE)[0];
    }

    @Test
    void onlyAnImageFormatThatTheProgramCouldUseIsReported() {
        final int texture = uintImage();
        final Object formats = Reflect.get(GlRig.session(), "formats");
        Reflect.set(GlRig.session(), "formats", new FormatTable(vk -> VkKnownFailures.format(vk).optimalTilingFeatures() & (vk == VK10.VK_FORMAT_R16G16_UINT ? ~VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT : -1)));
        try {
            Approximations.forget(Approximation.IMAGE_FORMAT);
            Approximations.forget(Approximation.IMAGE_FEEDBACK);
            store(texture, "image2D", "vec4(7.0)");
            assertFalse(Approximations.reported(Approximation.IMAGE_FORMAT), "an image of another type is the caller's error");
            store(0, "uimage2D", "uvec4(7u)");
            assertFalse(Approximations.reported(Approximation.IMAGE_FORMAT), "a unit without a texture");
            assertEquals(0, storedUint(texture));
            assertTrue(Approximations.reported(Approximation.IMAGE_FORMAT));
        } finally {
            Reflect.set(GlRig.session(), "formats", formats);
        }
        assertEquals(7, storedUint(texture));
        assertFalse(Approximations.reported(Approximation.IMAGE_FEEDBACK), "the image is not attached");
    }

    private static final Pattern FEEDBACK_HAZARD = Pattern.compile(
        "vkCmdDraw\\(\\): WRITE_AFTER_READ hazard detected\\. Shader stage VK_SHADER_STAGE_FRAGMENT_BIT writes to VkImageView 0x\\p{XDigit}+\\[texture \\d+/view\\], which was previously read by vkCmdBeginRendering(KHR)?\\.");

    private void drawLeftAndStoreRight(int image) {
        GLSMTextures.glBindImageTexture(0, image, 0, false, 0, GL15.GL_WRITE_ONLY, RGBA8);
        draws(STRIP, 4, VS.replace("* 2.0 - 1.0", "* vec2(1.0, 2.0) - 1.0"), """
            #version 460 core
            layout(rgba8, binding = 0) writeonly uniform image2D image;
            out vec4 color;
            void main() { imageStore(image, ivec2(gl_FragCoord.xy) + ivec2(4, 0), vec4(1.0, 0.0, 0.0, 1.0)); color = vec4(0.0, 1.0, 0.0, 1.0); }
            """);
    }

    private void imageFeedback(boolean approximated) {
        final int texture = target();
        Tex.assertAll(0, Tex.readRgba(0, 0, TEXTURE_SIZE, TEXTURE_SIZE), "before the draw");
        assertEquals(List.of(), VkRig.drainErrors(), "before the draw");
        assertEquals(List.of(), Failures.drain(), "before the draw");
        drawLeftAndStoreRight(texture);
        Failures.takeMessages(FEEDBACK_HAZARD);
        GLSMBuffers.glMemoryBarrier(GL42.GL_ALL_BARRIER_BITS);
        final int[] after = Tex.rgbaOf(texture, 0, TEXTURE_SIZE, TEXTURE_SIZE);
        Tex.assertTexels(TEXTURE_SIZE, (x, y) -> {
            if (x < TEXTURE_SIZE / 2) return GREEN;
            return after[y * TEXTURE_SIZE + x] == 0 ? 0 : RED;
        }, after, "drawn on the left, stored or kept on the right");
    }
}
