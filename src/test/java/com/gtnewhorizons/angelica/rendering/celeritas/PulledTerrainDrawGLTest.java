package com.gtnewhorizons.angelica.rendering.celeritas;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLCoreTest;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.BlockRenderContext;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexEncoder;
import com.gtnewhorizons.angelica.rendering.celeritas.iris.IrisQuadRelativeChunkVertexType;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.TransformPatcher;
import net.coderbot.iris.pipeline.transform.TransformTestSupport;
import net.coderbot.iris.vertices.ExtendedDataHelper;
import org.embeddedt.embeddium.impl.render.chunk.DefaultChunkRenderer;
import org.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import org.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexType;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@GLCoreTest
class PulledTerrainDrawGLTest {

    private static final int SIZE = 8;
    private static final int BLOCK_UNIT = 0;
    private static final int LIGHT_UNIT = 1;
    private static final ChunkVertexType TYPE = ChunkMeshFormats.QUAD_RELATIVE;
    private static final int RECORD_BYTES = TYPE.getLayout().bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED);
    private static final Material MATERIAL = new Material(new TerrainRenderPass("pulled_draw", null, false, false, false, false, 0, ChunkMeshFormats.VANILLA_LIKE, QuadPrimitiveType.TRIANGULATED, Map.of()), AlphaCutoffParameter.ZERO, true);
    private static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

    private static final String PACK_VERTEX = """
        #version 120
        attribute %s mc_Entity;
        attribute vec4 at_midBlock;
        varying vec4 entityAndLight;
        varying vec4 midBlock;
        vec2 readEntity();
        vec4 globalEntity = vec4(mc_Entity);
        vec2 chainedEntity = globalEntity.xy;
        vec2 calledEntity = readEntity();
        float unsizedEntity[] = float[](calledEntity.y, calledEntity.x);
        float copiedEntity[] = unsizedEntity;
        vec3 globalNormal = gl_Normal;
        vec3 storedNormal;
        bool storeNormal() {
            storedNormal = globalNormal;
            return true;
        }
        bool normalStored = storeNormal();
        vec3 copiedNormal = storedNormal;
        vec2 globalMidTex = gl_MultiTexCoord3.xy;
        vec2 readEntity() {
            return chainedEntity;
        }
        void main() {
            entityAndLight = vec4(copiedEntity[1], copiedEntity[0], at_midBlock.w, length(copiedNormal));
            midBlock = vec4(at_midBlock.xyz, globalMidTex.x + globalMidTex.y);
            gl_Position = vec4(gl_MultiTexCoord0.xy * 2.0 - 1.0, 0.0, 1.0);
        }
        """;

    private static final String PACK_FRAGMENT = """
        #version 120
        varying vec4 entityAndLight;
        varying vec4 midBlock;
        void main() {
            gl_FragData[0] = gl_FragCoord.x < 4.0 ? entityAndLight : midBlock;
        }
        """;

    private int colorTex;
    private GlFramebuffer framebuffer;
    private int whiteTex;
    private int program;
    private int vao;
    private int indexBuffer;
    private int vertexBuffer;
    private int vertexTex;

    @BeforeEach
    void setUp() {
        colorTex = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, colorTex);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        framebuffer = new GlFramebuffer();
        framebuffer.addColorAttachment(0, colorTex);
        framebuffer.drawBuffers(new int[] {0});
        framebuffer.readBuffer(0);
        framebuffer.bind();
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        GLSMBlend.glClearColor(0f, 0f, 0f, 0f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);

        final ByteBuffer white = BufferUtils.createByteBuffer(4);
        white.put(0, (byte) 0xFF).put(1, (byte) 0xFF).put(2, (byte) 0xFF).put(3, (byte) 0xFF);
        whiteTex = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, whiteTex);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, white);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + LIGHT_UNIT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, whiteTex);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + BLOCK_UNIT);

        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        final ByteBuffer indices = BufferUtils.createByteBuffer(6 * 4);
        for (int index : new int[] {0, 1, 2, 2, 3, 0}) indices.putInt(index);
        indices.flip();
        indexBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indexBuffer);
        GLSMBuffers.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indices, GL15.GL_STATIC_DRAW);
    }

    private static void assumeSupported(VertexFetchMode mode) {
        assumeTrue(mode == VertexFetchMode.PULLED || GLStateManager.capabilities.OpenGL43, "storage pulling needs GL 4.3");
    }

    private void useProgram(VertexFetchMode mode) {
        assumeSupported(mode);
        program = TerrainShaderLinkTest.link(TYPE, mode, TerrainShaderLinkTest.constants(ChunkFogMode.NONE, TYPE, mode, TerrainShaderLinkTest.Filter.PLAIN, true));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniformMatrix4(GLSMPrograms.glGetUniformLocation(program, "u_ProjectionMatrix"), false, GlTestSupport.floats(IDENTITY));
        GLSMPrograms.glUniformMatrix4(GLSMPrograms.glGetUniformLocation(program, "u_ModelViewMatrix"), false, GlTestSupport.floats(IDENTITY));
        GLSMPrograms.glUniform3f(GLSMPrograms.glGetUniformLocation(program, "u_RegionOffset"), 0f, 0f, 0f);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_BlockTex"), BLOCK_UNIT);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_LightTex"), LIGHT_UNIT);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_VertexData"), DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT);
    }

    private void usePackProgram(VertexFetchMode mode, String entityType) {
        assumeSupported(mode);
        final int previousMaxGlslVersion = TransformTestSupport.pinGlslVersion(330);
        final Map<PatchShaderType, String> sources;
        try {
            sources = TransformPatcher.patchCeleritasTerrain(String.format(PACK_VERTEX, entityType), null, PACK_FRAGMENT, new IrisQuadRelativeChunkVertexType(), mode, false);
        } finally {
            TransformTestSupport.restoreGlslVersion(previousMaxGlslVersion);
        }
        program = GlTestSupport.program(sources.get(PatchShaderType.VERTEX), sources.get(PatchShaderType.FRAGMENT));
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "u_VertexData"), DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT);
        GLSMPrograms.glUniform1i(GLSMPrograms.glGetUniformLocation(program, "iris_currentAlphaFunc"), GL11.GL_ALWAYS - GL11.GL_NEVER);
    }

    @AfterEach
    void tearDown() {
        GLSMVertexInput.glBindVertexArray(0);
        GLSMPrograms.glUseProgram(0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT);
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
        if (GLStateManager.capabilities.OpenGL43) GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + LIGHT_UNIT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + BLOCK_UNIT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        framebuffer.destroy();
        if (vertexTex != 0) GLSMTextures.glDeleteTextures(vertexTex);
        GLSMTextures.glDeleteTextures(whiteTex);
        GLSMTextures.glDeleteTextures(colorTex);
        if (vertexBuffer != 0) GLSMBuffers.glDeleteBuffers(vertexBuffer);
        GLSMBuffers.glDeleteBuffers(indexBuffer);
        GLSMVertexInput.glDeleteVertexArrays(vao);
        if (program != 0) GLSMPrograms.glDeleteProgram(program);
    }

    private static ChunkVertexEncoder.Vertex[] quad(float[][] corners, int[] colors) {
        final ChunkVertexEncoder.Vertex[] vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        for (int i = 0; i < 4; i++) {
            vertices[i].x = corners[i][0];
            vertices[i].y = corners[i][1];
            vertices[i].z = 0f;
            vertices[i].u = 0.5f;
            vertices[i].v = 0.5f;
            vertices[i].color = colors[i];
        }
        return vertices;
    }

    private static int rgb(int r, int g, int b) {
        return 0xFF000000 | (b << 16) | (g << 8) | r;
    }

    private void upload(VertexFetchMode mode, ChunkVertexEncoder.Vertex[]... quads) {
        final ByteBuffer data = BufferUtils.createByteBuffer(RECORD_BYTES * quads.length);
        final ChunkVertexEncoder encoder = TYPE.createEncoder();
        long ptr = MemoryUtilities.memAddress(data);
        for (ChunkVertexEncoder.Vertex[] quad : quads) {
            ptr = encoder.writePrimitive(ptr, MATERIAL, quad, 0);
        }
        uploadArena(mode, data);
    }

    private void uploadArena(VertexFetchMode mode, ByteBuffer data) {
        vertexBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, vertexBuffer);
        GLSMBuffers.glBufferData(GL31.GL_TEXTURE_BUFFER, data, GL15.GL_STATIC_DRAW);
        GLSMBuffers.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);

        if (mode == VertexFetchMode.PULLED_STORAGE) {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING, vertexBuffer);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, whiteTex);
            return;
        }

        vertexTex = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + DefaultChunkRenderer.VERTEX_DATA_TEXTURE_UNIT);
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, vertexTex);
        GLSMTextures.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, vertexBuffer);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + BLOCK_UNIT);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, whiteTex);
    }

    private static void draw(int record) {
        GLSMDraws.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, record * 4);
    }

    private static ByteBuffer readColor() {
        final ByteBuffer rgba = BufferUtils.createByteBuffer(SIZE * SIZE * 4).order(ByteOrder.LITTLE_ENDIAN);
        GLSMFramebuffer.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
        return rgba;
    }

    private static int pixel(ByteBuffer rgba, int x, int y) {
        return rgba.getInt((y * SIZE + x) * 4);
    }

    @ParameterizedTest
    @EnumSource(value = VertexFetchMode.class, names = {"PULLED", "PULLED_STORAGE"})
    void baseVertexSelectsTheRecordItPointsAt(VertexFetchMode mode) {
        useProgram(mode);
        final float[][] square = {{-1f, -1f}, {1f, -1f}, {1f, 1f}, {-1f, 1f}};
        final int red = rgb(0xFF, 0, 0);
        final int green = rgb(0, 0xFF, 0);
        upload(mode, quad(square, new int[] {red, red, red, red}), quad(square, new int[] {green, green, green, green}));
        draw(1);

        final ByteBuffer rgba = readColor();
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                assertEquals(green, pixel(rgba, x, y), "pixel " + x + "," + y);
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = VertexFetchMode.class, names = {"PULLED", "PULLED_STORAGE"})
    void storedRdhFactorBringsTheCenterCloseToBilinear(VertexFetchMode mode) {
        useProgram(mode);
        final float[][] square = {{-1f, -1f}, {1f, -1f}, {1f, 1f}, {-1f, 1f}};
        final int black = rgb(0, 0, 0);
        upload(mode, quad(square, new int[] {rgb(0, 0xFF, 0), black, black, rgb(0xFF, 0, 0)}));
        draw(0);

        final ByteBuffer rgba = readColor();
        int red = 0;
        int green = 0;
        for (int y = SIZE / 2 - 1; y <= SIZE / 2; y++) {
            for (int x = SIZE / 2 - 1; x <= SIZE / 2; x++) {
                red += pixel(rgba, x, y) & 0xFF;
                green += (pixel(rgba, x, y) >> 8) & 0xFF;
            }
        }
        red /= 4;
        green /= 4;

        assertTrue(red >= 48 && red <= 80, "center red " + red + " must be near the bilinear 64, not the 0-2 diagonal's 0");
        assertTrue(green >= 48 && green <= 80, "center green " + green + " must be near the bilinear 64, not the 0-2 diagonal's 128");
    }

    @ParameterizedTest
    @EnumSource(value = VertexFetchMode.class, names = {"PULLED", "PULLED_STORAGE"})
    void repeatedVertexQuadsSharingAnEdgeMatchAcrossIt(VertexFetchMode mode) {
        useProgram(mode);
        final float[] a = {-1f, -1f};
        final float[] b = {1f, -1f};
        final float[] c = {1f, 1f};
        final float[] d = {-1f, 1f};
        final int colorA = rgb(0, 0, 0);
        final int colorMid = rgb(64, 64, 64);
        final int colorC = rgb(128, 128, 128);
        upload(mode, quad(new float[][] {a, b, c, c}, new int[] {colorA, colorMid, colorC, colorC}), quad(new float[][] {a, c, d, d}, new int[] {colorA, colorC, colorMid, colorMid}));
        draw(0);
        draw(1);

        final ByteBuffer rgba = readColor();
        for (int y = 0; y < SIZE; y++) {
            for (int x = y + 1; x < SIZE; x++) {
                assertEquals(0xFF, pixel(rgba, x, y) >>> 24, "pixel " + x + "," + y + " must be drawn");
                assertEquals(pixel(rgba, x, y), pixel(rgba, y, x), "pixel " + x + "," + y + " against its mirror across the shared edge");
            }
        }
    }

    private record DecodeCase(String name, String entityType, float[] corner, int[] block, int blockId, int renderType, int light, float[] entityAndLight, float[] midBlockNearMiddle, float[] midBlockTopRight) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Arguments> decodeCases() {
        final float[] corner = {2f, 4f, 1f};
        final int[] block = {2, 4, 1};
        final float[] nearMiddle = {-4f, 28f, 32f, 1f};
        final float[] topRight = {-28f, -28f, 32f, 1f};
        return Stream.of(
            new DecodeCase("positive block id", "vec4", corner, block, 0x1234, 0, 7, new float[] {4660f, 0f, 7f, 1f}, nearMiddle, topRight),
            new DecodeCase("negative block id", "vec4", corner, block, -300, 0, 7, new float[] {-300f, 0f, 7f, 1f}, nearMiddle, topRight),
            new DecodeCase("no block id as uint", "uint", corner, block, -1, 0, 7, new float[] {4294967296f, 4294967296f, 7f, 1f}, nearMiddle, topRight),
            new DecodeCase("fluid", "vec4", corner, block, 10, ExtendedDataHelper.FLUID_RENDER_TYPE, 0, new float[] {10f, 1f, 0f, 1f}, nearMiddle, topRight),
            new DecodeCase("light 15", "vec4", corner, block, 10, 0, 15, new float[] {10f, 0f, 15f, 1f}, nearMiddle, topRight),
            new DecodeCase("offset block", "vec4", new float[] {3f, 3f, 2f}, new int[] {2, 4, 0}, 10, 0, 0, new float[] {10f, 0f, 0f, 1f}, new float[] {-68f, 92f, -96f, 1f}, new float[] {-92f, 36f, -96f, 1f})
        ).flatMap(c -> Stream.of(Arguments.of(VertexFetchMode.PULLED, c), Arguments.of(VertexFetchMode.PULLED_STORAGE, c)));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("decodeCases")
    void packReadsTheEncodedExtensionFields(VertexFetchMode mode, DecodeCase c) {
        usePackProgram(mode, c.entityType);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, colorTex);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA32F, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer) null);

        final ChunkVertexEncoder.Vertex[] quad = ChunkVertexEncoder.Vertex.uninitializedQuad();
        for (int i = 0; i < 4; i++) {
            quad[i].u = i == 1 || i == 2 ? 1f : 0f;
            quad[i].v = i >> 1;
            quad[i].x = c.corner[0] + quad[i].u;
            quad[i].y = c.corner[1] + quad[i].v;
            quad[i].z = c.corner[2];
            quad[i].color = -1;
        }
        final BlockRenderContext context = new BlockRenderContext();
        context.set(c.block[0], c.block[1], c.block[2], (short) c.blockId, (short) c.renderType, (byte) c.light);
        final IrisQuadRelativeChunkVertexEncoder encoder = new IrisQuadRelativeChunkVertexEncoder();
        encoder.setContext(context);
        final ByteBuffer data = BufferUtils.createByteBuffer(IrisQuadRelativeChunkVertexType.LAYOUT.bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED));
        encoder.writePrimitive(MemoryUtilities.memAddress(data), MATERIAL, quad, 0);
        uploadArena(mode, data);
        draw(0);

        final FloatBuffer rgba = BufferUtils.createFloatBuffer(SIZE * SIZE * 4);
        GLSMFramebuffer.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_FLOAT, rgba);
        assertArrayEquals(c.entityAndLight, floatPixel(rgba, 0, 0), 0.01f, "mc_Entity.xy, light");
        assertArrayEquals(c.midBlockNearMiddle, floatPixel(rgba, 4, 0), 0.01f, "at_midBlock at 9/16, 1/16 of the quad");
        assertArrayEquals(c.midBlockTopRight, floatPixel(rgba, 7, 7), 0.01f, "at_midBlock at 15/16, 15/16 of the quad");
    }

    private static float[] floatPixel(FloatBuffer rgba, int x, int y) {
        final float[] pixel = new float[4];
        for (int i = 0; i < 4; i++) pixel[i] = rgba.get((y * SIZE + x) * 4 + i);
        return pixel;
    }
}
