package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GlTestSupport;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.glsm.backend.ScreenCapture;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.sdlgpu.frame.FenceTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ReadbackShadows;
import com.gtnewhorizons.angelica.sdlgpu.resource.SdlReflect;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.function.IntSupplier;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("glsm-sdl")
@ExtendWith(GlsmSdlFrameExtension.class)
class GlsmSdlReadbackTest {

    private static final int TEX_SIZE = 8;
    private static final int R = 0x12;
    private static final int G = 0x34;
    private static final int B = 0x56;
    private static final int A = 0xFF;

    private static final int SRC_W = 64;
    private static final int SRC_H = 32;
    private static final int CAPTURE_W = 16;
    private static final int CAPTURE_H = 8;
    private static final int COPY_BYTES = 64;

    private record StreamReadCopy(int src, int dst, ByteBuffer data) {}

    private static int computeProgram(String source) {
        return GlTestSupport.link(GlTestSupport.compile(GL43.GL_COMPUTE_SHADER, source));
    }

    private static int ssbo(int binding, int... words) {
        final int id = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, id);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BufferUtils.createIntBuffer(words.length).put(words).flip(), GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, id);
        return id;
    }

    private static void write(int buffer, int word) {
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, buffer);
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, BufferUtils.createIntBuffer(1).put(0, word));
    }

    private static int read(int buffer) {
        final IntBuffer out = BufferUtils.createIntBuffer(1);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffer);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, out);
        return out.get(0);
    }

    private static void deleteSsbos(int... buffers) {
        for (int i = 0; i < buffers.length; i++) {
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2 + i, 0);
            GLSMBuffers.glDeleteBuffers(buffers[i]);
        }
    }

    private static final String COMPUTE_ADD = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(std430, binding = 2) buffer Out { uint sum; };
        layout(std430, binding = 3) readonly buffer In { uint add; };
        void main() { atomicAdd(sum, add); }
        """;

    @Test
    void aWriteAfterADispatchDoesNotReachItsInputOrItsOutput() {
        final int program = computeProgram(COMPUTE_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        GLSMPrograms.glUseProgram(program);
        GLSMPrograms.glDispatchCompute(1, 1, 1);
        write(add, 100);
        assertEquals(11, read(sum), "the dispatch must read the value written before it");
        GLSMPrograms.glDispatchCompute(1, 1, 1);
        write(sum, 5);
        assertEquals(5, read(sum), "the write must land after the dispatch");
        GLSMPrograms.glUseProgram(0);
        deleteSsbos(sum, add);
        GLSMPrograms.glDeleteProgram(program);
    }

    @Test
    void eachIndirectDispatchReadsTheGroupsWrittenBeforeIt() {
        final int program = computeProgram(COMPUTE_ADD);
        final int sum = ssbo(2, 0);
        final int add = ssbo(3, 1);
        final int groups = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, groups);
        GLSMBuffers.glBufferData(GL43.GL_DISPATCH_INDIRECT_BUFFER, BufferUtils.createIntBuffer(3).put(new int[] { 1, 1, 1 }).flip(), GL15.GL_DYNAMIC_DRAW);
        GLSMPrograms.glUseProgram(program);
        BackendManager.RENDER_BACKEND.dispatchComputeIndirect(0L);
        GLSMBuffers.glBufferSubData(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0, BufferUtils.createIntBuffer(1).put(0, 3));
        BackendManager.RENDER_BACKEND.dispatchComputeIndirect(0L);
        assertEquals(4, read(sum));
        GLSMPrograms.glUseProgram(0);
        GLSMBuffers.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
        GLSMBuffers.glDeleteBuffers(groups);
        deleteSsbos(sum, add);
        GLSMPrograms.glDeleteProgram(program);
    }

    private static final String WHITE_FRAG = """
        #version 330 core
        out vec4 fragColor;
        void main() { fragColor = vec4(1.0); }
        """;

    private static final String REPLAY_ADD = """
        #version 430 core
        layout(local_size_x = 1) in;
        uniform ivec4 _vg_draw;
        uniform int _vg_invocationBase;
        layout(std430, binding = 2) buffer Out { uint sum; };
        layout(std430, binding = 3) readonly buffer In { uint add; };
        layout(rgba8, binding = 0) uniform writeonly image2D u_Out;
        void main() {
            if (_vg_draw.y + _vg_invocationBase >= 0 && gl_GlobalInvocationID == uvec3(0)) {
                atomicAdd(sum, add);
                imageStore(u_Out, ivec2(0), vec4(1.0));
            }
        }
        """;

    @ParameterizedTest(name = "write the output={0}")
    @ValueSource(booleans = { false, true })
    void aWriteAfterADrawDoesNotReachItsReplayBeforeItRuns(boolean output) {
        GlsmSdlHeadlessRig.bindTarget();
        final int image = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, BufferUtils.createByteBuffer(4));
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        final int graphics = GlTestSupport.program(GlsmSdlHeadlessRig.FULLSCREEN_VERTEX, WHITE_FRAG);
        final int twin = computeProgram(REPLAY_ADD);
        final int sum = ssbo(2, 1);
        final int add = ssbo(3, 10);
        try {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(twin, new String[0], new int[0],
                new IntSupplier[] { () -> image }, 1, new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 9, 4, 13));
            GLSMPrograms.glUseProgram(graphics);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            write(output ? sum : add, 100);
            assertEquals(output ? 100 : 11, read(sum));
        } finally {
            BackendManager.RENDER_BACKEND.setVertexWriteReplay(graphics, null);
            deleteSsbos(sum, add);
            GLSMTextures.glDeleteTextures(image);
            GLSMPrograms.glDeleteProgram(twin);
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(graphics);
        }
    }

    @Test
    void getTexImageSeesDeferredTextureUpload() {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);

        final ByteBuffer src = solidTexture(TEX_SIZE, TEX_SIZE);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, TEX_SIZE, TEX_SIZE, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, src);

        final ByteBuffer dst = BufferUtils.createByteBuffer(TEX_SIZE * TEX_SIZE * 4);
        GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, dst);

        assertPixels(dst, TEX_SIZE * TEX_SIZE);
        GLSMTextures.glDeleteTextures(texture);
    }

    @Test
    void getBufferSubDataSeesSameFrameStorageBufferWrite() {
        final int size = 64;
        final int ssbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ssbo);

        final ByteBuffer initial = BufferUtils.createByteBuffer(size);
        final ByteBuffer update = BufferUtils.createByteBuffer(size);
        for (int i = 0; i < size; i++) {
            initial.put(i, (byte) 0x11);
            update.put(i, (byte) (i + 1));
        }
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, initial, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, update);

        final ByteBuffer dst = BufferUtils.createByteBuffer(size);
        GLSMBuffers.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, dst);

        for (int i = 0; i < size; i++) {
            assertEquals((byte) (i + 1), dst.get(i), "byte " + i + " should hold the same-frame sub-data write");
        }
        GLSMBuffers.glDeleteBuffers(ssbo);
    }

    @Test
    void readPixelsSeesPriorDraw() {
        GlsmSdlHeadlessRig.bindTarget();
        GlsmSdlHeadlessRig.clearTo(0.0f, 0.0f, 0.0f, 1.0f);
        GlsmSdlHeadlessRig.solidQuad(1.0f, 0.0f, 0.0f);

        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(
            GlsmSdlHeadlessRig.SIZE / 2, GlsmSdlHeadlessRig.SIZE / 2, 1, 1,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);

        assertEquals(0xFF, pixel.get(0) & 0xFF);
        assertEquals(0x00, pixel.get(1) & 0xFF);
        assertEquals(0x00, pixel.get(2) & 0xFF);
        assertEquals(0xFF, pixel.get(3) & 0xFF);
    }

    @Test
    void screenCaptureSeesUserFramebuffer() {
        final int texture = GlsmSdlHeadlessRig.newNearestTexture();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SRC_W, SRC_H, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        final int framebuffer = GlsmSdlHeadlessRig.fboWithColor(texture, 0);
        GlTestSupport.fillQuadrants(SRC_W, SRC_H);
        final ScreenCapture capture = GLSMFramebuffer.createScreenCapture(CAPTURE_W, CAPTURE_H);
        try {
            assertTrue(capture.begin(framebuffer, SRC_W, SRC_H, 7L), "capture was not recorded");
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
            awaitPoll(capture);
            assertEquals(7L, capture.tag());
            GlTestSupport.assertQuadrantsBottomUp(capture.address(), CAPTURE_W, CAPTURE_H);
            capture.release();

            final long texture0 = Reflect.<long[]>get(capture, "textures")[0];
            final long transferBuffer0 = Reflect.<long[]>get(capture, "transferBuffers")[0];
            assertNotEquals(0L, texture0, "slot 0 was never created");
            assertNotEquals(0L, transferBuffer0, "slot 0 was never created");
            capture.delete();
            GlsmSdlHeadlessRig.endFrame();
            GlsmSdlHeadlessRig.beginFrame();
            assertNotLive(texture0, "liveTextureHandles");
            assertNotLive(transferBuffer0, "liveTransferBufferHandles");
        } finally {
            capture.delete();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static void assertNotLive(long handle, String field) {
        final LongOpenHashSet live = Reflect.get(GlsmSdlHeadlessRig.resourceManager(), field);
        assertFalse(live.contains(handle), field + " still holds capture handle " + handle + " after delete");
    }

    @Test
    void deleteSyncBeforeSubmitIsNotResurrected() {
        final long sync = GLSMBuffers.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        GLSMBuffers.glDeleteSync(sync);
        GlsmSdlHeadlessRig.endFrame();
        GlsmSdlHeadlessRig.beginFrame();

        final FenceTracker fences = Reflect.get(BackendManager.RENDER_BACKEND, "fenceTracker");
        final Long2LongOpenHashMap fenceMap = Reflect.get(fences, "fenceMap");
        assertFalse(fenceMap.containsKey(sync), "a sync deleted before its submit must not be bound to the frame fence afterwards");
    }

    private static void awaitPoll(ScreenCapture capture) {
        final long deadline = System.nanoTime() + 5_000_000_000L;
        while (!capture.poll()) {
            assertTrue(System.nanoTime() < deadline, "capture did not complete within 5 s");
            LockSupport.parkNanos(1_000_000L);
        }
    }

    @Test
    void streamReadCopyServesWithoutAppFence() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);
        assertTrue(hasShadow(copy.dst()), "copy into a GL_STREAM_READ buffer must take the shadow path");
        final ReadbackShadows shadows = Reflect.get(BackendManager.RENDER_BACKEND, "readbackShadows");
        assertNotEquals(0L, SdlReflect.readbackSlotSync(shadows, copy.dst(), 0), "the shadow download must carry a fence");

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);

        assertBytes(copy.data(), read, "glGetBufferSubData right after the copy");
        assertEquals(0L, SdlReflect.readbackSlotSync(shadows, copy.dst(), 0), "the read must be served from the shadow, which consumes its fence");
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowSkippedWhileBoundAsSsbo() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(true);
        assertFalse(hasShadow(copy.dst()), "a destination bound as an SSBO can be written by the GPU, so it must not be shadowed");

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);
        assertBytes(copy.data(), read, "glGetBufferSubData of an SSBO-bound copy destination");
        GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadCopyVisibleToMapAndGpu() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);

        final ByteBuffer mapped = GLSMBuffers.glMapBufferRange(GL31.GL_COPY_WRITE_BUFFER, 0, COPY_BYTES, GL30.GL_MAP_READ_BIT);
        assertNotNull(mapped, "glMapBufferRange returned null");
        assertBytes(copy.data(), mapped, "glMapBufferRange READ of the copy destination");
        GLSMBuffers.glUnmapBuffer(GL31.GL_COPY_WRITE_BUFFER);

        final int third = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, copy.dst());
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, third);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, COPY_BYTES, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, COPY_BYTES);

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);
        assertBytes(copy.data(), read, "GPU copy out of the copy destination");

        GLSMBuffers.glDeleteBuffers(third);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowDroppedOnSubData() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);

        final ByteBuffer other = BufferUtils.createByteBuffer(COPY_BYTES);
        for (int i = 0; i < COPY_BYTES; i++) other.put(i, (byte) (0xA0 ^ i));
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, other);

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);

        assertBytes(other, read, "glGetBufferSubData after glBufferSubData over the copy");
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    @Test
    void streamReadShadowServesOnlyDownloadedBytes() {
        GlsmSdlHeadlessRig.endFrame();
        final StreamReadCopy copy = streamReadCopy(false);
        final int half = COPY_BYTES / 2;
        final int quarter = COPY_BYTES / 4;

        final ByteBuffer tail = BufferUtils.createByteBuffer(half);
        for (int i = 0; i < half; i++) tail.put(i, (byte) (0x50 + i));
        GLSMBuffers.glBufferSubData(GL31.GL_COPY_WRITE_BUFFER, half, tail);

        final ByteBuffer head = BufferUtils.createByteBuffer(quarter);
        for (int i = 0; i < quarter; i++) head.put(i, (byte) (0xC0 + i));
        final int src2 = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, src2);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, head, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src2);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, quarter);

        final ByteBuffer read = BufferUtils.createByteBuffer(COPY_BYTES);
        GLSMBuffers.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, 0, read);

        for (int i = 0; i < COPY_BYTES; i++) {
            final byte expected = i < quarter ? head.get(i) : i < half ? copy.data().get(i) : tail.get(i - half);
            assertEquals(expected, read.get(i), "byte " + i + " after a shorter copy reused a larger shadow");
        }
        GLSMBuffers.glDeleteBuffers(src2);
        GLSMBuffers.glDeleteBuffers(copy.src());
        GLSMBuffers.glDeleteBuffers(copy.dst());
    }

    private static StreamReadCopy streamReadCopy(boolean dstBoundAsSsbo) {
        final ByteBuffer data = BufferUtils.createByteBuffer(COPY_BYTES);
        for (int i = 0; i < COPY_BYTES; i++) data.put(i, (byte) (i * 7 + 3));

        final int src = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, src);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, data, GL15.GL_DYNAMIC_DRAW);

        final int dst = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, src);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dst);
        GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, COPY_BYTES, GL15.GL_STREAM_READ);
        if (dstBoundAsSsbo) GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, dst);
        GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0, 0, COPY_BYTES);
        return new StreamReadCopy(src, dst, data);
    }

    private static boolean hasShadow(int glId) {
        final ReadbackShadows shadows = Reflect.get(BackendManager.RENDER_BACKEND, "readbackShadows");
        return shadows.hasSlotsFor(glId);
    }

    private static void assertBytes(ByteBuffer expected, ByteBuffer actual, String what) {
        for (int i = 0; i < COPY_BYTES; i++) {
            assertEquals(expected.get(i), actual.get(i), what + ": byte " + i);
        }
    }

    private static ByteBuffer solidTexture(int width, int height) {
        final ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
        for (int i = 0; i < width * height; i++) {
            pixels.put((byte) R);
            pixels.put((byte) G);
            pixels.put((byte) B);
            pixels.put((byte) A);
        }
        return pixels.flip();
    }

    private static void assertPixels(ByteBuffer pixels, int count) {
        for (int i = 0; i < count; i++) {
            assertEquals(R, pixels.get(i * 4) & 0xFF, "red at pixel " + i);
            assertEquals(G, pixels.get(i * 4 + 1) & 0xFF, "green at pixel " + i);
            assertEquals(B, pixels.get(i * 4 + 2) & 0xFF, "blue at pixel " + i);
            assertEquals(A, pixels.get(i * 4 + 3) & 0xFF, "alpha at pixel " + i);
        }
    }
}
