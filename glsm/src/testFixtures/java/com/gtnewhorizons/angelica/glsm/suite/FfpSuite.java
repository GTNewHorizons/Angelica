package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizons.angelica.glsm.EntityIdsOnlyHandler;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParityFixture;
import com.gtnewhorizons.angelica.glsm.ffp.FfpFixture;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ParticleParityFixture;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.streaming.TessellatorEntityIdsFixture;
import com.gtnewhorizons.angelica.glsm.testutil.ClipTestSupport;
import com.gtnewhorizons.angelica.glsm.testutil.TestPaths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.nio.ByteBuffer;

import static com.gtnewhorizons.angelica.glsm.GlTestSupport.floats;
import static com.gtnewhorizons.angelica.glsm.suite.Draw.TARGET_SIZE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.BLUE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.GREEN;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.RED;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.WHITE;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.hex;
import static com.gtnewhorizons.angelica.glsm.suite.Tex.rgba;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public abstract class FfpSuite extends DrawRows {

    private static final int SIZE = 64;
    private static final int TEXEL = Tex.rgba(255, 64, 32, 255);

    @BeforeEach
    final void makeTarget() {
        target = draw.target(GL11.GL_RGBA8, SIZE, SIZE);
        clear();
    }

    @AfterEach
    final void deleteFixtures() {
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
        CubeParityFixture.deleteResources();
        ParticleParityFixture.deleteResources();
        FfpFixture.EntityIdInstances.delete();
    }

    private static void clear() {
        Tex.clear(BLACK);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private void bindTexel() {
        tex.filled(GL11.GL_RGBA8, 1, 1, TEXEL);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
    }

    private void bindLightmap(boolean scaled) {
        final int lightmap = tex.filled(GL11.GL_RGBA8, 16, 16, Tex.texels(16, 16, (x, y) -> x == 15 && y == 15 ? Tex.WHITE : GREEN));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, lightmap);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        if (scaled) {
            GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
            GLSMMatrices.glScalef(1 / 256f, 1 / 256f, 1 / 256f);
            GLSMMatrices.glTranslatef(8f, 8f, 8f);
            GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        }
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
    }

    private static void terrainState() {
        GLSMEnable.glEnable(GL11.GL_ALPHA_TEST);
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        GLSMEnable.glEnable(GL11.GL_FOG);
        GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
        GLSMFog.glFogf(GL11.GL_FOG_START, 1.0e6f);
        GLSMFog.glFogf(GL11.GL_FOG_END, 1.0e7f);
    }

    private static void texturedQuad(int brightness) {
        GLSMDraws.glBegin(GL11.GL_QUADS);
        for (int i = 0; i < 4; i++) {
            final int u = i == 1 || i == 2 ? 1 : 0;
            GLSMCurrentAttribs.glTexCoord2f(u, i / 2);
            GLSMCurrentAttribs.glMultiTexCoord2s(GL13.GL_TEXTURE1, (short) brightness, (short) brightness);
            Draw.vertex(u * 2 - 1, i / 2 * 2 - 1, 0f, Tex.WHITE);
        }
        GLSMDraws.glEnd();
    }

    private void assertDrawn(int color, String what) {
        Tex.assertAll(color, target.read(), what);
    }

    @Test
    void aTexturedQuadShowsTheTexel() {
        bindTexel();
        texturedQuad(0);
        assertDrawn(TEXEL, "one unit");
    }

    @Test
    void theTextureMatrixMovesTheTexture() {
        tex.filled(GL11.GL_RGBA8, 2, 1, TEXEL, GREEN);
        GLSMEnable.glEnable(GL11.GL_TEXTURE_2D);
        GLSMMatrices.glMatrixMode(GL11.GL_TEXTURE);
        GLSMMatrices.glScalef(0.5f, 1f, 1f);
        GLSMMatrices.glTranslatef(1f, 0f, 0f);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        texturedQuad(0);
        assertDrawn(GREEN, "the second texel");
    }

    @ParameterizedTest(name = "brightness {0}, with the texture matrix: {1}")
    @CsvSource({"240, true, true", "0, true, false", "0, false, false", "240, false, false"})
    void theLightmapModulatesThroughItsTextureMatrix(int brightness, boolean scaled, boolean bright) {
        bindLightmap(scaled);
        bindTexel();
        terrainState();
        texturedQuad(brightness);
        assertDrawn(bright ? TEXEL : Tex.rgba(0, 64, 0, 255), "two units");
    }

    @Test
    void aDisplayListDrawsWhatItsCommandsWould() {
        final int lists = GLSMDraws.glGenLists(2);
        for (int i = 0; i < 2; i++) {
            GLSMDraws.glNewList(lists + i, GL11.GL_COMPILE);
            GLSMMatrices.glPushMatrix();
            texturedQuad(i * 240);
            GLSMMatrices.glPopMatrix();
            GLSMDraws.glEndList();
        }
        assertDrawn(BLACK, "only compiled");
        bindLightmap(true);
        bindTexel();
        terrainState();
        GLSMDraws.glCallList(lists);
        assertDrawn(Tex.rgba(0, 64, 0, 255), "glCallList, dark");
        clear();
        GLSMDraws.glCallLists(Buf.intBuffer(lists + 1));
        assertDrawn(TEXEL, "glCallLists, bright");
        GLSMDraws.glDeleteLists(lists, 2);
    }

    @Test
    void aLitQuadIsShaded() {
        bindTexel();
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.glRotatef(-30f, 0f, 1f, 0f);
        GLSMMatrices.glRotatef(165f, 1f, 0f, 0f);
        for (int cap : new int[] {GL11.GL_LIGHTING, GL11.GL_LIGHT0, GL11.GL_LIGHT1, GL11.GL_COLOR_MATERIAL, GL12.GL_RESCALE_NORMAL}) GLSMEnable.glEnable(cap);
        for (int light = 0; light < 2; light++) {
            GLSMLighting.glLight(GL11.GL_LIGHT0 + light, GL11.GL_POSITION, light == 0 ? floats(0.16f, 0.81f, -0.57f, 0f) : floats(-0.16f, 0.81f, 0.57f, 0f));
            GLSMLighting.glLight(GL11.GL_LIGHT0 + light, GL11.GL_DIFFUSE, floats(0.6f, 0.6f, 0.6f, 1f));
        }
        GLSMLighting.glLight(GL11.GL_LIGHT0, GL11.GL_SPECULAR, floats(0f, 0f, 0f, 1f));
        GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, floats(0.4f, 0.4f, 0.4f, 1f));
        GLSMRasterizer.glShadeModel(GL11.GL_FLAT);
        GLSMMatrices.glPopMatrix();
        texturedQuad(0);
        final double light = 0.4 + 0.6 * 0.736;
        Tex.assertNear(SIZE, (x, y) -> Tex.rgba((int) Math.round(255 * light), (int) Math.round(64 * light), (int) Math.round(32 * light), 255), target.read(), 2, "lit");
    }

    @Test
    void anOwnShaderSeesTheCurrentLightAndTexCoord() {
        GLSMLighting.glLight(GL11.GL_LIGHT1, GL11.GL_DIFFUSE, floats(0.2f, 0.4f, 0f, 1f));
        GLSMCurrentAttribs.glMultiTexCoord2f(GL13.GL_TEXTURE2, 0.6f, 1f);
        final int program = programs.link("#version 120\nvarying vec4 tc;\nvoid main() { tc = gl_MultiTexCoord2; gl_Position = ftransform(); }\n",
            "#version 120\nvarying vec4 tc;\nvoid main() { gl_FragColor = vec4(gl_LightSource[1].diffuse.rg, tc.x, tc.w); }\n");
        GLSMPrograms.glUseProgram(program);
        Draw.fixedQuad(-1, -1, 1, 1, 0, RED);
        assertDrawn(Tex.rgba(51, 102, 153, 255), "drawn");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"gl_FrontLightProduct[2].diffuse", "gl_FrontLightModelProduct.sceneColor"})
    void anOwnShaderSeesTheCurrentColorAsTheMaterial(String value) {
        GLSMLighting.glLight(GL11.GL_LIGHT2, GL11.GL_DIFFUSE, floats(0.2f, 0.4f, 1f, 1f));
        GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, floats(0.2f, 0.4f, 1f, 1f));
        GLSMLighting.glMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT_AND_DIFFUSE, floats(1f, 1f, 1f, 1f));
        GLSMPrograms.glUseProgram(programs.link(Draw.POSITION_VS, "#version 120\nvoid main() { gl_FragColor = vec4(" + value + ".rgb, 1.0); }\n"));
        draw.fill();
        assertDrawn(rgba(51, 102, 255, 255), "the material");
        GLSMCurrentAttribs.glColor4f(1f, 0f, 0f, 1f);
        GLSMEnable.glEnable(GL11.GL_COLOR_MATERIAL);
        draw.fill();
        assertDrawn(rgba(51, 0, 0, 255), "red when enabled");
        GLSMCurrentAttribs.glColor4f(0f, 1f, 0f, 1f);
        draw.fill();
        assertDrawn(rgba(0, 102, 0, 255), "green while enabled");
    }

    private void compare(Runnable baked, Runnable instanced, int minCoverageDivisor) {
        baked.run();
        final int[] reference = target.read();
        clear();
        instanced.run();
        FfpFixture.assertPixelParity("instances", reference, target.read(), SIZE, BLACK, minCoverageDivisor, 1, Tex::hex);
    }

    @ParameterizedTest(name = "lit: {0}")
    @ValueSource(booleans = {false, true})
    void instancedCubesMatchBakedQuads(boolean lit) {
        CubeParityFixture.setupScene(!lit, lit);
        final CubeParityFixture.Spec[] specs = CubeParityFixture.specs();
        compare(() -> CubeParityFixture.drawReference(specs, !lit), () -> CubeParityFixture.drawInstanced(specs), 8);
    }

    @ParameterizedTest(name = "with a texture matrix: {0}")
    @ValueSource(booleans = {false, true})
    void instancedParticlesMatchBakedQuads(boolean matrix) {
        final ParticleParityFixture.Rotation rot = ParticleParityFixture.Rotation.of(35f, -12f, false);
        ParticleParityFixture.setupScene(matrix);
        final ParticleParityFixture.Particle[] particles = ParticleParityFixture.particles();
        compare(() -> ParticleParityFixture.drawReference(particles, rot.x(), rot.xz(), rot.z(), rot.yz(), rot.xy()),
            () -> ParticleParityFixture.drawInstanced(particles, rot.x(), rot.xz(), rot.z(), rot.yz(), rot.xy()), 16);
    }

    @Test
    void anEntityAttributeSelectsTheColorOfItsInstance() {
        FfpFixture.EntityIdInstances.build(0.6f);
        FfpFixture.EntityIdInstances.draw();
        final int[] out = target.read();
        final int[] columns = {13, 32, 51};
        final int[] colors = {RED, GREEN, BLUE};
        for (int i = 0; i < 3; i++) assertEquals(Tex.hex(colors[i]), Tex.hex(out[SIZE / 2 * SIZE + columns[i]]), "instance " + i);
    }

    @ParameterizedTest(name = "after the last vertex: {0}")
    @ValueSource(booleans = {false, true})
    void changedEntityIdsApplyToTheVerticesAddedAfterwards(boolean afterTheLast) {
        final ImmediateExtendedAttribHandler before = EntityIdsOnlyHandler.install();
        try {
            GLSMPrograms.glUseProgram(programs.link(TessellatorEntityIdsFixture.VERTEX, TessellatorEntityIdsFixture.FRAGMENT));
            if (afterTheLast) TessellatorEntityIdsFixture.drawIdsChangedAfterTheLastVertex();
            else TessellatorEntityIdsFixture.drawIdsChangedMidBatch();
        } finally {
            GLSMHooks.immediateExtendedHandler = before;
        }
        Tex.assertTexels(SIZE, (x, y) -> x < SIZE / 2 || afterTheLast ? GREEN : BLUE, target.read(), "drawn");
    }

    /** Leaves out the diagonal, where pixel centers lie on the edge. */
    @ParameterizedTest(name = "framebuffer 0: {0}")
    @ValueSource(booleans = {false, true})
    void aTriangleCoversItsCorner(boolean window) {
        final int[] size = window ? backend().window() : new int[] {SIZE, SIZE};
        if (window) GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMRasterizer.glViewport(0, 0, size[0], size[1]);
        Tex.clear(BLUE);
        GLSMDraws.glBegin(GL11.GL_TRIANGLES);
        Draw.vertex(-1, -1, 0, GREEN);
        Draw.vertex(1, -1, 0, GREEN);
        Draw.vertex(-1, 1, 0, GREEN);
        GLSMDraws.glEnd();
        final int[] out = Tex.readRgba(0, 0, size[0], size[1]);
        for (int i = 0; i < out.length; i++) {
            final double edge = (i % size[0] + 0.5) / size[0] + (i / size[0] + 0.5) / size[1] - 1;
            if (Math.abs(edge) > 0.01) assertEquals(Tex.hex(edge < 0 ? GREEN : BLUE).substring(2), Tex.hex(out[i]).substring(2), "pixel " + i % size[0] + ", " + i / size[0]);
        }
    }

    @ParameterizedTest(name = "emulated: {0}")
    @ValueSource(booleans = {false, true})
    void onlyAnEnabledClipPlaneClips(boolean emulated) {
        if (!emulated) require(Need.CLIP_DISTANCES);
        try (ClipTestSupport.Emulation ignored = ClipTestSupport.emulation(emulated)) {
            ClipTestSupport.setPlane(1, 0, 0, 0, -1);
            GLSMEnable.glEnable(GL11.GL_CLIP_PLANE1);
            GLSMEnable.glDisable(GL11.GL_CLIP_PLANE1);
            ClipTestSupport.setPlane(0, 1, 0, 0, 0);
            GLSMEnable.glEnable(GL11.GL_CLIP_PLANE0);
            Draw.fixedQuad(-1, -1, 1, 1, 0, RED);
        }
        Tex.assertTexels(SIZE, (x, y) -> x < SIZE / 2 ? BLACK : RED, target.read(), "clipped");
    }

    @Test
    void whatIsOutsideTheDepthRangeIsClippedUnlessItIsClamped() {
        for (boolean clamp : new boolean[] {false, true, false}) {
            clear();
            if (clamp) GLSMEnable.glEnable(GL32.GL_DEPTH_CLAMP);
            else GLSMEnable.glDisable(GL32.GL_DEPTH_CLAMP);
            Draw.fixedQuad(-1, -1, 0, 1, -2, GREEN);
            Draw.fixedQuad(0, -1, 1, 1, 2, GREEN);
            assertDrawn(clamp ? GREEN : BLACK, "clamped: " + clamp);
        }
    }

    private void depthTarget(int format) {
        target.bind();
        final int depth = tex.texture(format, SIZE, SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL30.GL_RENDERBUFFER, 0);
        Tex.attach(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, depth);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        clear();
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
    }

    @Test
    void aFragmentDepthPastTheFarPlaneIsClamped() {
        depthTarget(GL30.GL_DEPTH_COMPONENT32F);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        draw.cover(programs.link(Draw.COVER_VS, "out vec4 color;\nvoid main() { gl_FragDepth = 1.5; color = vec4(0.0, 1.0, 0.0, 1.0); }\n"));
        assertDrawn(GREEN, "1.5 against 1");
    }

    @Test
    void aPolygonOffsetMovesTheDepth() {
        depthTarget(GL14.GL_DEPTH_COMPONENT24);
        GLSMEnable.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GLSMRasterizer.glPolygonOffset(0f, 8f);
        Draw.fixedQuad(-1, -1, 1, 1, 0.5f, RED);
        final double steps = (Tex.readDepth(3, 3, 1, 1)[0] - 0.75) * (1 << 24);
        assertEquals(12.0, steps, 6.0, "8 units, each of one step or two");
    }

    @ParameterizedTest(name = "mode {0}")
    @CsvSource({"0, 255", "1, 143", "2, 159"})
    void theFontProgramDrawsItsColorWhereTheTextureIsOpaque(int mode, int edgeAlpha) {
        target = draw.target();
        Tex.clear(BLUE);
        final String shader = "src/main/resources/assets/angelica/shaders/fontFilter.";
        final int program = use(TestPaths.readString(shader + "vsh"), TestPaths.readString(shader + "fsh"));
        GLSMPrograms.glUniformMatrix4(Programs.location(program, "u_MVPMatrix"), false, GlTestSupport.floats(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1));
        GLSMPrograms.glUniform3f(Programs.location(program, "u_Lightmap"), 0, 0, 0);
        GLSMPrograms.glUniform1i(Programs.location(program, "lightmap"), 1);
        GLSMPrograms.glUniform1f(Programs.location(program, "alphaTestRef"), 0.1f);
        GLSMPrograms.glUniform1f(Programs.location(program, "strength"), 0.45f);
        GLSMPrograms.glUniform1f(Programs.location(program, "fontBrightness"), 0.625f * 0.6f + 0.1875f);
        GLSMPrograms.glUniform1i(Programs.location(program, "aaMode"), mode);
        tex.filled(GL11.GL_RGBA8, 16, 16, Tex.texels(16, 16, (x, y) -> x >= 4 && x < 12 && y >= 4 && y < 12 ? WHITE : 0));
        draw.array();
        attribute(0, 2, -1, -1, 1, -1, 1, 1, -1, 1);
        attribute(1, 2, 0, 0, 1, 0, 1, 1, 0, 1);
        buf.bound(ARRAY, RED, RED, RED, RED);
        pointer(2, 4, UB, true, 0, 0L);
        attribute(3, 4, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1);
        elements(T, US, 0, 1, 2, 2, 3, 0);
        final int[] texels = target.read();
        assertTexel(RED, texels, 16, 16, "the glyph's center");
        assertTexel(BLUE, texels, 1, 1, "a transparent texel is discarded");
        final int edge = texels[16 * TARGET_SIZE + 8];
        assertTrue((edge & 0xFFFFFF) == 0xFF && Math.abs((edge >>> 24) - edgeAlpha) <= 2, () -> "the block's edge: " + hex(edge));
    }

    private void instances(int leftColor, int leftOverlay, int rightColor, int rightOverlay) {
        draw.array();
        attribute(0, 3, -0.4f, -0.4f, 0, 0.4f, -0.4f, 0, 0, 0.4f, 0);
        buf.bound(ARRAY, WHITE, WHITE, WHITE);
        pointer(1, 4, UB, true, 0, 0L);
        buf.bound(ARRAY, 0x7F0000, 0x7F0000, 0x7F0000);
        pointer(4, 3, GL11.GL_BYTE, true, 4, 0L);
        VAOManager.setCurrentVertexFlags(VertexFlags.COLOR_BIT | VertexFlags.NORMAL_BIT);
        final ByteBuffer data = BufferUtils.createByteBuffer(2 * InstancedAttribs.STRIDE);
        for (int i = 0; i < 2; i++) {
            final long at = MemoryUtilities.memAddress0(data) + (long) i * InstancedAttribs.STRIDE;
            InstancedAttribs.writeHead(at, FfpFixture.translationMatrix(i - 0.5f), 0, i == 0 ? leftColor : rightColor, i == 0 ? leftOverlay : rightOverlay, 0L);
            data.putFloat(i * InstancedAttribs.STRIDE + InstancedAttribs.OFFSET_LIGHTMAP, 240f).putFloat(i * InstancedAttribs.STRIDE + InstancedAttribs.OFFSET_LIGHTMAP + 4, 240f);
        }
        GLSMBuffers.glBindBuffer(ARRAY, buf.filled(data));
        InstancedAttribs.enableHeadArrays();
        InstancedAttribs.pointTemplate(0L);
        GLSMPrograms.setFfpInstancing(Instancing.TEMPLATE);
        GLSMDraws.glDrawArraysInstanced(T, 0, 3, 2);
        GLSMPrograms.setFfpInstancing(Instancing.NONE);
    }

    private void assertInstances(int left, int right, String what) {
        final int[] texels = target.read();
        Tex.assertNear(3, (x, y) -> x == 0 ? left : x == 1 ? right : BLACK, new int[] {texels[16 * TARGET_SIZE + 8], texels[16 * TARGET_SIZE + 24], texels[29 * TARGET_SIZE + 16]}, 1, what);
    }

    @Test
    void instancesOfTheFixedPipelineTakeTheirOwnMatrixColorAndOverlay() {
        target = draw.target();
        Tex.clear(BLACK);
        instances(RED, 0, GREEN, 0);
        assertInstances(RED, GREEN, "matrix and color");
        Tex.clear(BLACK);
        GLSMDepthStencilAlpha.enableAlphaTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        instances(RED, 0, rgba(255, 0, 0, 13), 0);
        GLSMDepthStencilAlpha.disableAlphaTest();
        assertInstances(RED, BLACK, "alpha test");
        GLSMCurrentAttribs.setOverlayColor(0, 1, 0, 1);
        instances(WHITE, 0, WHITE, RED);
        GLSMCurrentAttribs.setOverlayColor(0, 0, 0, 0);
        assertInstances(WHITE, RED, "overlay");
    }

    @Test
    void anOverlayOfTheSameDepthIsBlendedOverItsBaseOnly() {
        target = draw.target();
        Tex.clear(BLACK);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMEnable.glEnable(GL11.GL_DEPTH_TEST);
        instances(RED, 0, GREEN, 0);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
        GLSMEnable.glEnable(GL11.GL_BLEND);
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ZERO, GL11.GL_ONE);
        instances(rgba(0, 0, 255, 128), 0, rgba(0, 0, 255, 128), 0);
        assertInstances(rgba(127, 0, 128, 255), rgba(0, 127, 128, 255), "overlay over base");
    }
}
