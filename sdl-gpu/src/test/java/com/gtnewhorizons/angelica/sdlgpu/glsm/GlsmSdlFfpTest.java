package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParityFixture;
import com.gtnewhorizons.angelica.glsm.ffp.FfpFixture;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleParityFixture;
import com.gtnewhorizons.angelica.glsm.testutil.ClipTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.BLACK;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.GREEN;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.SIZE;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.assertHalves;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.TEXEL;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.describe;
import static com.gtnewhorizons.angelica.sdlgpu.glsm.GlsmSdlHeadlessRig.pixelAt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlFfpTest {

    private static int baseTexture;
    private static int lightmapTexture;

    @BeforeAll
    static void boot() {
        GlsmSdlHeadlessRig.beginFrame();
        baseTexture = GlsmSdlHeadlessRig.createSolidTexture(TEXEL);
        lightmapTexture = GlsmSdlHeadlessRig.createLightmapTexture(true);
        GlsmSdlHeadlessRig.endFrame();
    }

    @AfterEach
    void cleanupInstancing() {
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        CubeParityFixture.deleteResources();
        ParticleParityFixture.deleteResources();
        FfpFixture.EntityIdInstances.delete();
    }

    private static void bindBaseTexture() {
        GlsmSdlHeadlessRig.bindBaseTexture(baseTexture);
    }

    private static void enableLightmapUnit(boolean vanillaTextureMatrix) {
        GlsmSdlHeadlessRig.enableLightmapUnit(lightmapTexture, vanillaTextureMatrix);
    }

    private static void quadUnit0Only() {
        GLSMDraws.glBegin(GL11.GL_QUADS);
        GlsmSdlHeadlessRig.emitVertex(-1.0f, -1.0f, 0.0f, 0.0f, false, (short) 0);
        GlsmSdlHeadlessRig.emitVertex(1.0f, -1.0f, 1.0f, 0.0f, false, (short) 0);
        GlsmSdlHeadlessRig.emitVertex(1.0f, 1.0f, 1.0f, 1.0f, false, (short) 0);
        GlsmSdlHeadlessRig.emitVertex(-1.0f, 1.0f, 0.0f, 1.0f, false, (short) 0);
        GLSMDraws.glEnd();
    }

    private static void quadTwoUnits(boolean vanillaBrightness) {
        GlsmSdlHeadlessRig.quadTwoUnits((short) (vanillaBrightness ? 240 : 0));
    }

    private static void assertTexelEverywhere(String label) {
        final int[] pixels = GlsmSdlHeadlessRig.readTarget();
        final int center = pixelAt(pixels, SIZE, SIZE / 2, SIZE / 2);
        final int corner = pixelAt(pixels, SIZE, 2, 2);
        assertEquals(TEXEL, center, () -> label + ": center " + describe(center));
        assertEquals(TEXEL, corner, () -> label + ": corner " + describe(corner));
    }

    @Test
    void singleUnitTexturedQuadShowsTheTexel() {
        bindBaseTexture();
        quadUnit0Only();
        assertTexelEverywhere("single unit");
    }

    /** Vanilla pairs its lightmap texture matrix with brightness 240; the identity matrix case uses brightness 0. */
    @ParameterizedTest(name = "vanilla lightmap matrix and brightness: {0}")
    @ValueSource(booleans = {true, false})
    void twoUnitTerrainQuadShowsTheTexel(boolean vanilla) {
        bindBaseTexture();
        enableLightmapUnit(vanilla);
        GlsmSdlHeadlessRig.terrainRenderState();
        quadTwoUnits(vanilla);
        assertTexelEverywhere(vanilla ? "two units, vanilla lightmap matrix" : "two units, identity lightmap matrix, zero brightness");
    }

    @Test
    void twoUnitTerrainQuadThroughDisplayListsShowsTheTexel() {
        bindBaseTexture();
        enableLightmapUnit(true);
        GlsmSdlHeadlessRig.terrainRenderState();

        final int list = GLSMDraws.glGenLists(1);
        GLSMDraws.glNewList(list, GL11.GL_COMPILE);
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glTranslatef(0.0f, 0.0f, 0.0f);
        quadTwoUnits(true);
        GLSMMatrices.glPopMatrix();
        GLSMDraws.glEndList();

        GLSMDraws.glCallList(list);
        assertTexelEverywhere("two units, glCallList");

        GlsmSdlHeadlessRig.beginFrameAndClear();

        final IntBuffer lists = BufferUtils.createIntBuffer(1);
        lists.put(0, list);
        lists.position(0);
        GLSMDraws.glCallLists(lists);
        assertTexelEverywhere("two units, glCallLists");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void disabledClipPlaneDoesNotClip(boolean emulated) {
        try (var ignored = ClipTestSupport.emulation(emulated)) {
            bindBaseTexture();
            try {
                ClipTestSupport.setPlane(1, 0.0, 0.0, 0.0, -1.0);
                GLSMEnable.glDisable(GL11.GL_CLIP_PLANE1);
                ClipTestSupport.setPlane(0, 1.0, 0.0, 0.0, 0.0);
                GLSMEnable.glEnable(GL11.GL_CLIP_PLANE0);
                quadUnit0Only();

                final int[] pixels = GlsmSdlHeadlessRig.readTarget();
                final int left = pixelAt(pixels, SIZE, SIZE / 4, SIZE / 2);
                final int right = pixelAt(pixels, SIZE, 3 * SIZE / 4, SIZE / 2);
                assertTrue(left != TEXEL, () -> "left quarter must be clipped by enabled plane 0: " + describe(left));
                assertEquals(TEXEL, right, () -> "right quarter must survive; disabled plane 1 must not clip: " + describe(right));
            } finally {
                GLSMEnable.glDisable(GL11.GL_CLIP_PLANE0);
                GLSMEnable.glDisable(GL11.GL_CLIP_PLANE1);
            }
        }
    }

    private static void quadsOutsideTheDepthRange() {
        GlsmSdlHeadlessRig.beginFrameAndClear();
        GLSMDraws.glBegin(GL11.GL_QUADS);
        for (int half = 0; half < 2; half++) {
            final float x = half - 1.0f;
            final float z = half == 0 ? -2.0f : 2.0f;
            GLSMCurrentAttribs.glColor4f(0.0f, 1.0f, 0.0f, 1.0f);
            GLSMDraws.glVertex3f(x, -1.0f, z);
            GLSMDraws.glVertex3f(x + 1.0f, -1.0f, z);
            GLSMDraws.glVertex3f(x + 1.0f, 1.0f, z);
            GLSMDraws.glVertex3f(x, 1.0f, z);
        }
        GLSMDraws.glEnd();
    }

    @Test
    void geometryOutsideTheDepthRangeIsClippedUnlessDepthClampIsEnabled() {
        try {
            quadsOutsideTheDepthRange();
            assertHalves(BLACK, BLACK);
            GLSMEnable.glEnable(GL32.GL_DEPTH_CLAMP);
            quadsOutsideTheDepthRange();
            assertHalves(GREEN, GREEN);
            GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP);
            quadsOutsideTheDepthRange();
            assertHalves(BLACK, BLACK);
        } finally {
            GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP);
        }
    }

    @Test
    void fragmentDepthPastTheFarPlaneIsClampedOnFloatDepthStorage() {
        final int color = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        final int depth = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_DEPTH_COMPONENT32F, SIZE, SIZE, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(color, 0);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
        final int program = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, """
            #version 330 core
            out vec4 color;
            void main() {
                gl_FragDepth = 1.5;
                color = vec4(0.0, 1.0, 0.0, 1.0);
            }
            """);
        try {
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
            GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
            GLSMPrograms.glUseProgram(program);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GlsmSdlHeadlessRig.assertUniform(GlsmSdlHeadlessRig.readTextureLevel(color, 0), GREEN, "gl_FragDepth 1.5 against a clear of 1.0");
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(color);
            GLSMTextures.glDeleteTextures(depth);
        }
    }

    @Test
    void onePolygonOffsetUnitIsTwoDepthSteps() {
        final int color = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        final int depth = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL14.GL_DEPTH_COMPONENT24, SIZE, SIZE, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, (ByteBuffer) null);
        final int fbo = GlsmSdlHeadlessRig.fboWithColor(color, 0);
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
        try {
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LESS);
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
            GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
            GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
            GLSMRasterizer.glPolygonOffset(0.0f, 8.0f);
            GLSMMatrices.glTranslatef(0.0f, 0.0f, 0.5f);
            GlsmSdlHeadlessRig.solidQuad(1.0f, 1.0f, 1.0f);
            final FloatBuffer texel = BufferUtils.createFloatBuffer(1);
            GLSMFramebuffer.glReadPixels(SIZE / 2, SIZE / 2, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, texel);
            assertEquals(16.0f, (texel.get(0) - 0.75f) / Math.ulp(0.75f), 2.0f);
        } finally {
            GLSMMatrices.glLoadIdentity();
            GLSMRasterizer.glPolygonOffset(0.0f, 0.0f);
            GLSMEnable.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
            GLSMTextures.glDeleteTextures(color);
            GLSMTextures.glDeleteTextures(depth);
        }
    }

    @Test
    void litTexturedQuadIsShaded() {
        bindBaseTexture();
        enableGuiStandardItemLighting();
        GLSMEnable.glEnable(GL12.GL_RESCALE_NORMAL);
        quadUnit0Only();

        final int[] pixels = GlsmSdlHeadlessRig.readTarget();
        final int center = pixelAt(pixels, SIZE, SIZE / 2, SIZE / 2);
        final int red = (center >> 16) & 0xFF;
        assertEquals(255, (center >>> 24) & 0xFF, () -> "lit quad alpha: " + describe(center));
        assertTrue(red > 100, () -> "lit quad red: " + describe(center));
        assertTrue(red < ((TEXEL >> 16) & 0xFF), () -> "lit quad is not attenuated: " + describe(center));
    }

    @Test
    void unitCubeMatchesBakedQuadsWithLightmap() {
        CubeParityFixture.setupScene(true, false);

        final CubeParityFixture.Spec[] specs = CubeParityFixture.specs();

        CubeParityFixture.drawReference(specs, true);
        final int[] reference = GlsmSdlHeadlessRig.readTarget();

        GlsmSdlHeadlessRig.beginFrameAndClear();
        CubeParityFixture.drawInstanced(specs);
        final int[] instanced = GlsmSdlHeadlessRig.readTarget();

        CubeParityFixture.assertPixelParity(reference, instanced, SIZE, 0xFF000000, GlsmSdlHeadlessRig::describe);
    }

    @Test
    void particleFirstPersonRotationMatchesReference() {
        final ParticleParityFixture.Rotation rot = ParticleParityFixture.Rotation.of(35f, -12f, false);
        ParticleParityFixture.setupScene(false);

        final ParticleParityFixture.Particle[] particles = ParticleParityFixture.particles();

        ParticleParityFixture.drawReference(particles, rot.x(), rot.xz(), rot.z(), rot.yz(), rot.xy());
        final int[] reference = GlsmSdlHeadlessRig.readTarget();

        GlsmSdlHeadlessRig.beginFrameAndClear();
        ParticleParityFixture.drawInstanced(particles, rot.x(), rot.xz(), rot.z(), rot.yz(), rot.xy());
        final int[] instanced = GlsmSdlHeadlessRig.readTarget();

        ParticleParityFixture.assertPixelParity(reference, instanced, SIZE, 0xFF000000, GlsmSdlHeadlessRig::describe);
    }

    @Test
    void entityAttribSelectsColorPerInstance() {
        FfpFixture.EntityIdInstances.build(0.6f);

        GlsmSdlHeadlessRig.beginFrameAndClear();

        FfpFixture.EntityIdInstances.draw();

        final int[] pixels = GlsmSdlHeadlessRig.readTarget();

        GlsmSdlHeadlessRig.assertPixel(pixels, SIZE, 13, SIZE / 2, GlsmSdlHeadlessRig.RED, "entity -1 must render red");
        GlsmSdlHeadlessRig.assertPixel(pixels, SIZE, 32, SIZE / 2, GlsmSdlHeadlessRig.GREEN, "entity 7 must render green");
        GlsmSdlHeadlessRig.assertPixel(pixels, SIZE, 51, SIZE / 2, GlsmSdlHeadlessRig.BLUE, "entity 50020 must render blue");
    }

    private static void enableGuiStandardItemLighting() {
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glRotatef(-30.0f, 0.0f, 1.0f, 0.0f);
        GLSMMatrices.glRotatef(165.0f, 1.0f, 0.0f, 0.0f);

        GLSMEnable.glEnable(GL11.GL_LIGHTING);
        GLSMEnable.glEnable(GL11.GL_LIGHT0);
        GLSMEnable.glEnable(GL11.GL_LIGHT1);
        GLSMEnable.glEnable(GL11.GL_COLOR_MATERIAL);
        GLSMLighting.glColorMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT_AND_DIFFUSE);

        final float[] first = normalize(0.2f, 1.0f, -0.7f);
        final float[] second = normalize(-0.2f, 1.0f, 0.7f);
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_POSITION, floats(first[0], first[1], first[2], 0.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_DIFFUSE, floats(0.6f, 0.6f, 0.6f, 1.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_AMBIENT, floats(0.0f, 0.0f, 0.0f, 1.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_SPECULAR, floats(0.0f, 0.0f, 0.0f, 1.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_POSITION, floats(second[0], second[1], second[2], 0.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_DIFFUSE, floats(0.6f, 0.6f, 0.6f, 1.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_AMBIENT, floats(0.0f, 0.0f, 0.0f, 1.0f));
        GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_SPECULAR, floats(0.0f, 0.0f, 0.0f, 1.0f));
        GLSMRasterizer.glShadeModel(GL11.GL_FLAT);
        GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, floats(0.4f, 0.4f, 0.4f, 1.0f));

        GLSMMatrices.glPopMatrix();
    }

    private static float[] normalize(float x, float y, float z) {
        final float len = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[]{ x / len, y / len, z / len };
    }

    private static FloatBuffer floats(float a, float b, float c, float d) {
        final FloatBuffer buf = BufferUtils.createFloatBuffer(4);
        buf.put(a).put(b).put(c).put(d);
        buf.flip();
        return buf;
    }
}
