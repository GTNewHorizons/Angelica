package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.GlSyncTable;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.RecordingEpochs;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.memory.Memory;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClassPolicy;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.ResourceAccessTracker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class BufferGpuTest {

    private static final int OK = GL11.GL_NO_ERROR;
    private static final int STATIC = GL15.GL_STATIC_DRAW;
    private static final int STREAM = GL15.GL_STREAM_DRAW;
    private static final int WRITE = GL30.GL_MAP_WRITE_BIT;
    private static final int READ = GL30.GL_MAP_READ_BIT;
    private static final int UNSYNCHRONIZED = WRITE | GL30.GL_MAP_UNSYNCHRONIZED_BIT;
    private static final int[] USAGES = {STATIC, STREAM};
    private static final int BYTES = 8192;
    private static final int AT = 4096;
    private static final byte[] CONTENT = pattern(1, BYTES);
    private static final byte[] OURS = pattern(2, 64);
    private static final byte[] THEIRS = pattern(3, 64);

    @RegisterExtension final VkRig rig = new VkRig();

    private final List<BufferObject> buffers = new ArrayList<>();
    private final List<ByteBuffer> allocated = Collections.synchronizedList(new ArrayList<>());
    private Recorders recorders;
    private Recorder r;
    private BufferRecorder record;

    @BeforeEach
    void open() {
        recorders = rig.recorders();
        r = rig.recorder();
        record = recordOn(r);
    }

    @AfterEach
    void close() {
        rig.shutdownRecorders();
        buffers.forEach(BufferObject::destroy);
        allocated.forEach(MemoryUtil::memFree);
    }

    private BufferRecorder recordOn(Recorder recorder) {
        return new BufferRecorder(recorders, recorder);
    }

    private static byte[] pattern(int seed, int length) {
        final byte[] bytes = new byte[length];
        for (int i = 0; i < length; i++) {
            bytes[i] = (byte) (seed * 31 + i * 7 + (i >> 8));
        }
        return bytes;
    }

    private static byte[] patched(byte[] base, int offset, byte[] patch) {
        final byte[] out = base.clone();
        System.arraycopy(patch, 0, out, offset, patch.length);
        return out;
    }

    private long address(byte[] bytes) {
        final ByteBuffer buffer = MemoryUtil.memAlloc(bytes.length).put(0, bytes);
        allocated.add(buffer);
        return MemoryUtil.memAddress(buffer);
    }

    private static byte[] at(long address, long length) {
        final byte[] bytes = new byte[(int) length];
        MemoryUtil.memByteBuffer(address, bytes.length).get(bytes);
        return bytes;
    }

    private BufferObject buffer(Memory memory, int usage, byte[] content) {
        final BufferObject b = new BufferObject(memory);
        buffers.add(b);
        assertEquals(OK, b.data(record, content.length, address(content), usage));
        return b;
    }

    private BufferObject buffer(int usage) {
        return buffer(rig.allocations(), usage, CONTENT);
    }

    private BufferObject undefined(int usage) {
        final BufferObject b = buffer(usage);
        assertEquals(OK, b.data(record, BYTES, 0L, usage));
        return b;
    }

    private BufferObject immutable() {
        final BufferObject b = new BufferObject(rig.allocations());
        buffers.add(b);
        assertEquals(OK, b.storage(record, BYTES, address(CONTENT), GL44.GL_DYNAMIC_STORAGE_BIT));
        return b;
    }

    private void subData(BufferRecorder on, BufferObject b, int offset, byte[] bytes) {
        assertEquals(OK, b.subData(on, offset, address(bytes), bytes.length));
    }

    private void subData(BufferObject b, int offset, byte[] bytes) {
        subData(record, b, offset, bytes);
    }

    private void map(BufferObject b, int offset, int access, byte[] bytes) {
        assertEquals(OK, b.mapRange(record, offset, bytes.length, access));
        MemoryUtil.memByteBuffer(b.mapPointer(), bytes.length).put(bytes);
        assertEquals(OK, b.unmap(record));
    }

    private void clear(BufferObject b, long offset, long bytes, byte[] texel) {
        assertEquals(OK, b.clear(record, GL30.GL_RGB32UI, offset, bytes, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_INT, MemoryUtil.memByteBuffer(address(texel), texel.length)));
    }

    private static byte[] mapped(BufferRecorder on, BufferObject b, int access) {
        assertEquals(OK, b.mapRange(on, 0, b.size(), access));
        final byte[] seen = at(b.mapPointer(), b.size());
        assertEquals(OK, b.unmap(on));
        return seen;
    }

    private byte[] contents(BufferRecorder on, BufferObject b) {
        final long out = address(new byte[(int) b.size()]);
        assertEquals(OK, b.getSubData(on, 0, out, b.size()));
        return at(out, b.size());
    }

    private byte[] contents(BufferObject b) {
        return contents(record, b);
    }

    private VkRig.Buf draw(Recorder on, BufferObject b) {
        final long bytes = Math.min(BYTES, b.size());
        final VkRig.Buf out = rig.buffer(bytes);
        final BufferVersion v = b.read(on);
        on.uses().write(out);
        copy(on, v.handle(), out.handle(), bytes);
        return out;
    }

    private VkRig.Buf draw(BufferObject b) {
        return draw(r, b);
    }

    private static void copy(Recorder on, long from, long to, long bytes) {
        final VkCommandBuffer cmd = on.commands().outsideRendering();
        BarrierBatch.beforeCopies(cmd);
        VkRig.copy(on.commands(), from, 0L, to, 0L, bytes);
        BarrierBatch.afterCopies(cmd);
    }

    private byte[] drawn(VkRig.Buf out) {
        final int[] words = rig.words(out);
        final ByteBuffer bytes = ByteBuffer.allocate(words.length * 4).order(ByteOrder.nativeOrder());
        bytes.asIntBuffer().put(words);
        return bytes.array();
    }

    private void idle() {
        recorders.finish();
        r.serveRequests();
    }

    private BufferObject updated() {
        final BufferObject b = buffer(STATIC);
        idle();
        draw(b);
        subData(b, 0, OURS);
        return b;
    }

    private void assertBothUpdates(int usage, BufferObject b) {
        assertArrayEquals(patched(patched(CONTENT, 0, OURS), AT, THEIRS), contents(b), "usage " + usage);
    }

    private interface GlCalls {
        void run(Recorder own, BufferRecorder ownRecord) throws Exception;
    }

    private TestThreads.Worker startOther(CountDownLatch done, GlCalls calls) {
        return TestThreads.start("other", () -> {
            try {
                final Recorder own = rig.recorder();
                calls.run(own, recordOn(own));
                recorders.releaseCurrent();
            } finally {
                done.countDown();
            }
        });
    }

    private TestThreads.Worker startOther(GlCalls calls) {
        return startOther(new CountDownLatch(1), calls);
    }

    private final class Other implements AutoCloseable {
        private final CountDownLatch called = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);
        private final TestThreads.Worker worker;

        Other(GlCalls calls) throws InterruptedException {
            worker = startOther((own, ownRecord) -> {
                calls.run(own, ownRecord);
                called.countDown();
                BufferGpuTest.await(released);
            });
            BufferGpuTest.await(called);
        }

        @Override
        public void close() throws InterruptedException {
            released.countDown();
            worker.join();
        }
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertTrue(latch.await(10, TimeUnit.SECONDS));
    }

    private static VulkanException outOfMemory() {
        return new VulkanException("test", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
    }

    private static final class HookedMemory implements Memory {
        private final Memory source;
        private final int hiddenFlags;
        private final AtomicInteger frees = new AtomicInteger();
        private final Map<Long, Long> viewOffsets = new LinkedHashMap<>();
        private Runnable beforeAllocation = () -> {};

        HookedMemory(Memory source, int hiddenFlags) {
            this.source = source;
            this.hiddenFlags = hiddenFlags;
        }

        @Override
        public Allocations.Buffer allocate(long size, MemoryClass memClass) {
            beforeAllocation.run();
            final Allocations.Buffer b = source.allocate(size, memClass);
            return new Allocations.Buffer(b.handle(), b.allocation(), b.mapped(), size, memClass, memClass == MemoryClass.READBACK ? b.propertyFlags() : b.propertyFlags() & ~hiddenFlags);
        }

        @Override
        public void free(Allocations.Buffer buffer) {
            frees.incrementAndGet();
            source.free(buffer);
        }

        @Override
        public long createTexelView(long buffer, int format, int usage, long offset, long range) {
            final long view = source.createTexelView(buffer, format, usage, offset, range);
            viewOffsets.put(view, offset);
            return view;
        }

        @Override
        public void destroyTexelView(long view) {
            viewOffsets.remove(view);
            source.destroyTexelView(view);
        }
    }

    private HookedMemory uncached() {
        return new HookedMemory(rig.allocations(), VK10.VK_MEMORY_PROPERTY_HOST_CACHED_BIT);
    }

    private void duringTheNextWait(Runnable action) {
        final LongConsumer waits = Reflect.get(recorders, "gpuWait");
        final LongConsumer once = _ -> {
            Reflect.set(recorders, "gpuWait", waits);
            action.run();
        };
        Reflect.set(recorders, "gpuWait", once);
        rig.keepTheGpuBusy(r);
    }

    @Test
    void anUpdateBesideAMappedRangeKeepsTheMappingLive() {
        for (int usage : USAGES) {
            final BufferObject b = buffer(usage);
            assertEquals(OK, b.mapRange(record, 0, 64, UNSYNCHRONIZED));
            draw(b);
            subData(b, AT, THEIRS);
            recorders.finish();
            MemoryUtil.memByteBuffer(b.mapPointer(), 64).put(OURS);
            assertEquals(OK, b.unmap(record));
            assertBothUpdates(usage, b);
        }
    }

    @Test
    void anUnsynchronizedMapAfterAnUpdateKeepsItsWrites() {
        final BufferObject b = updated();
        map(b, AT, UNSYNCHRONIZED, THEIRS);
        assertBothUpdates(STATIC, b);
    }

    @Test
    void aWriteMapOverAnEarlierOneWaitsForItsReader() {
        for (int usage : USAGES) {
            final BufferObject b = undefined(usage);
            for (int offset = 0; offset < BYTES; offset += BYTES / 4) {
                map(b, offset, WRITE, Arrays.copyOfRange(CONTENT, offset, offset + BYTES / 4));
            }
            final VkRig.Buf before = draw(b);
            map(b, BYTES / 4 - 1, WRITE, new byte[2]);
            assertArrayEquals(CONTENT, drawn(before), "usage " + usage);
            assertArrayEquals(patched(CONTENT, BYTES / 4 - 1, new byte[2]), contents(b), "usage " + usage);
        }
    }

    @ParameterizedTest(name = "a shader: {0}")
    @ValueSource(booleans = {false, true})
    void theCpuComesAfterACommandThatWroteAnUndefinedBuffer(boolean shader) {
        for (int usage : USAGES) {
            final BufferObject source = buffer(usage);
            for (int access : new int[] {0, READ, WRITE}) {
                final BufferObject b = undefined(usage);
                final long from = source.read(r).handle();
                copy(r, from, (shader ? b.shaderWrite(r) : b.copyWrite(r)).handle(), BYTES);
                final String what = "usage " + usage + " access " + access;
                if (access == READ) {
                    assertArrayEquals(CONTENT, mapped(record, b, READ), what);
                    continue;
                }
                if (access == WRITE) map(b, 128, WRITE, OURS);
                else subData(b, 128, OURS);
                assertArrayEquals(patched(CONTENT, 128, OURS), contents(b), what);
            }
        }
    }

    @Test
    void anUpdateKeepsWhatAnotherRecorderHasNotSubmitted() throws InterruptedException {
        for (int usage : USAGES) {
            final BufferObject b = buffer(usage);
            idle();
            draw(b);
            try (Other other = new Other((_, ownRecord) -> subData(ownRecord, b, AT, THEIRS))) {
                subData(b, 0, OURS);
                recorders.flush(r, "update");
            }
            assertBothUpdates(usage, b);
        }
    }

    @Test
    void theDriverIsDoneWithTheCommandsOfAnEndedThreadBeforeTheyAreDestroyed() throws InterruptedException {
        final BufferObject b = buffer(STATIC);
        final Recorder[] ended = new Recorder[1];
        for (int round = 0; round < 200; round++) {
            draw(b);
            try (Other other = new Other((own, ownRecord) -> {
                ended[0] = own;
                for (int i = 0; i < 8; i++) {
                    subData(ownRecord, b, AT + 64 * i, THEIRS);
                }
            })) {
                recorders.flush(r, "update");
            }
            idle();
        }
        recorders.waitFor(ended[0].lastSubmitted());
        idle();
        final boolean waited = Reflect.<Long>get(recorders.submitter(), "idlePoint") >= ended[0].lastSubmitted();
        assertEquals(rig.caps().device().driverId() == VK12.VK_DRIVER_ID_MOLTENVK, waited);
    }

    @Test
    void aReaderBehindAFenceSeesTheUpdateItOrders() throws InterruptedException {
        final GlSyncTable syncs = new GlSyncTable();
        final BufferObject b = updated();
        final long fence = syncs.fence(r);
        final VkRig.Buf[] seen = new VkRig.Buf[1];
        final CountDownLatch done = new CountDownLatch(1);
        final TestThreads.Worker other = startOther(done, (own, _) -> {
            assertTrue(syncs.waitSync(fence, own));
            seen[0] = draw(own, b);
        });
        while (done.getCount() != 0L) {
            r.serveRequests();
            Thread.onSpinWait();
        }
        other.join();
        assertArrayEquals(patched(CONTENT, 0, OURS), drawn(seen[0]));
    }

    @Test
    void aReplacedVersionLivesUntilItsLastReaderIsDone() throws InterruptedException {
        final BufferObject b = buffer(STATIC);
        final VkRig.Buf[] seen = new VkRig.Buf[1];
        try (Other other = new Other((own, _) -> seen[0] = draw(own, b))) {
            assertEquals(OK, b.data(record, BYTES, address(new byte[BYTES]), STATIC));
            recorders.finish();
            for (int i = 0; i < 4; i++) {
                buffer(rig.allocations(), STATIC, new byte[BYTES]);
            }
            recorders.finish();
        }
        assertArrayEquals(CONTENT, drawn(seen[0]));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aShaderWriteWaitsForEarlierReads(boolean anotherWroteFirst) throws InterruptedException {
        final BufferObject b = immutable();
        idle();
        draw(b);
        if (anotherWroteFirst) startOther((own, _) -> assertNotNull(b.shaderWrite(own))).join();
        assertTrue(r.commands().storage().wouldBarrier(b.shaderWrite(r), VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT, VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT, true, ResourceAccessTracker.NO_SCOPE));
    }

    @Test
    void readsMarkWhateverVersionIsCurrentWhileAnotherThreadOrphans() throws InterruptedException {
        final BufferObject b = buffer(STREAM);
        final long source = address(CONTENT);
        final CountDownLatch orphaned = new CountDownLatch(1);
        final TestThreads.Worker writer = startOther(orphaned, (own, ownRecord) -> {
            for (int i = 0; i < 200; i++) {
                assertEquals(OK, b.data(ownRecord, BYTES, source, STREAM));
                recorders.flush(own, "orphan");
            }
        });
        do {
            draw(b);
            recorders.flush(r, "draw");
        } while (orphaned.getCount() != 0L);
        writer.join();
        recorders.finish();
    }

    @Test
    void uncachedMemoryIsReadAndWrittenThroughACopy() {
        for (int usage : USAGES) {
            final BufferObject b = buffer(uncached(), usage, CONTENT);
            idle();
            assertArrayEquals(CONTENT, contents(b), "usage " + usage);
            assertArrayEquals(CONTENT, mapped(record, b, READ), "usage " + usage);
            map(b, 0, READ | WRITE, OURS);
            map(b, AT, WRITE, THEIRS);
            assertArrayEquals(patched(patched(CONTENT, 0, OURS), AT, THEIRS), mapped(record, b, READ | WRITE), "usage " + usage);
            assertBothUpdates(usage, b);
        }
    }

    @Test
    void aBufferReplacedDuringItsReadbackIsReadAgain() {
        final byte[] content = pattern(4, 32 << 20);
        final BufferObject b = buffer(uncached(), STATIC, pattern(5, content.length));
        idle();
        duringTheNextWait(() -> assertEquals(OK, b.data(record, content.length, address(content), STREAM)));
        assertArrayEquals(content, contents(b));
    }

    @Test
    void aFailedWaitDuringAReadbackFreesTheBufferOnce() {
        final HookedMemory memory = uncached();
        final byte[] content = new byte[32 << 20];
        final BufferObject b = buffer(memory, STATIC, content);
        idle();
        duringTheNextWait(() -> {
            throw outOfMemory();
        });
        assertEquals(GL11.GL_OUT_OF_MEMORY, b.getSubData(record, 0, address(content), content.length));
        b.delete(record);
        assertEquals(0, memory.frees.get());
        for (int i = 0; i < 3; i++) {
            recorders.finish();
        }
        assertEquals(1, memory.frees.get());
    }

    @Test
    void aThreadThatOnlyReadsBackStillRolls() {
        final BufferObject b = buffer(uncached(), STATIC, CONTENT);
        idle();
        final AtomicInteger rolls = new AtomicInteger();
        r.addLayer(new RecorderLayer() {
            @Override
            public void rolled(RecordingEpochs epochs) {
                rolls.incrementAndGet();
            }

            @Override
            public void destroy() {}
        });
        for (int i = 0; i < 5; i++) {
            contents(b);
        }
        r.serveRequests();
        assertEquals(5, rolls.get());
    }

    @Test
    void aThreadThatIdlesAfterAReadbackKeepsNothingAlive() throws InterruptedException {
        final HookedMemory memory = uncached();
        final BufferObject b = buffer(memory, STATIC, CONTENT);
        recorders.finish();
        try (Other other = new Other((_, ownRecord) -> contents(ownRecord, b))) {
            b.delete(record);
            recorders.rollFrame();
            assertEquals(1, memory.frees.get());
        }
    }

    @Test
    void aFullListOfTexelViewsIsRetiredAndStartsAgain() {
        final int uniform = VK10.VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT;
        final long step = 256L;
        final HookedMemory memory = new HookedMemory(rig.allocations(), 0);
        final List<Destroyable> retired = new ArrayList<>();
        final BufferVersion v = BufferVersion.create(memory, step * BufferVersion.MAX_TEXEL_VIEWS, MemoryClass.DEVICE);
        final BufferVersion.TexelView first = texelView(v, uniform, 0L, retired);
        assertNotEquals(first.handle(), texelView(v, VK10.VK_BUFFER_USAGE_STORAGE_TEXEL_BUFFER_BIT, 0L, retired).handle());
        for (int i = 2; i < BufferVersion.MAX_TEXEL_VIEWS; i++) {
            texelView(v, uniform, step * i, retired);
        }
        assertEquals(List.of(), retired);
        assertSame(first, texelView(v, uniform, 0L, retired));
        texelView(v, uniform, step, retired);
        assertEquals(1, retired.size());
        assertEquals(BufferVersion.MAX_TEXEL_VIEWS + 1, memory.viewOffsets.size(), "alive until the retirement runs");
        assertNotEquals(first.serial(), texelView(v, uniform, 0L, retired).serial());
        retired.get(0).destroy();
        assertEquals(List.of(step, 0L), List.copyOf(memory.viewOffsets.values()));
        v.destroy();
        assertEquals(Map.of(), memory.viewOffsets);
    }

    private static BufferVersion.TexelView texelView(BufferVersion v, int usage, long offset, List<Destroyable> retired) {
        return v.texelView(VK10.VK_FORMAT_R32_SFLOAT, usage, offset, 16L, retired::add);
    }

    @Test
    void retiredVersionsAreDestroyedBetweenFrames() {
        final byte[] content = new byte[4 << 20];
        final BufferObject b = buffer(rig.allocations(), STREAM, content);
        final long source = address(content);
        recorders.rollFrame();
        for (int i = 0; i < 100; i++) {
            draw(b);
            final long submits = recorders.submittedPoint();
            assertEquals(OK, b.subData(record, 0, source, content.length));
            if (recorders.submittedPoint() != submits) recorders.waitFor(recorders.submittedPoint());
        }
        final long left = rig.allocations().bytes(MemoryClass.HOST);
        assertTrue(left < 192L << 20, left + " bytes left of 400 MiB");
    }

    @Test
    void aWriteMapOfMemoryTheCpuCannotReachKeepsTheRest() {
        Reflect.set(rig.allocations(), "policy", new MemoryClassPolicy(false));
        final BufferObject b = buffer(STATIC);
        map(b, 16, WRITE, OURS);
        assertArrayEquals(patched(CONTENT, 16, OURS), contents(b));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aFullUpdateWithoutMemoryForARenameGoesInPlace(boolean submitted) {
        final HookedMemory limited = new HookedMemory(rig.allocations(), 0);
        final BufferObject b = buffer(limited, STREAM, CONTENT);
        limited.beforeAllocation = () -> {
            throw outOfMemory();
        };
        final BufferVersion version = b.current();
        final VkRig.Buf before = draw(b);
        if (submitted) recorders.flush(r, "read");
        final byte[] update = pattern(4, BYTES);
        subData(b, 0, update);
        assertSame(version, b.current());
        assertArrayEquals(CONTENT, drawn(before));
        assertArrayEquals(update, contents(b));
    }

    @Test
    void noMemoryForStagingIsAGlErrorAndLeavesTheBufferAsItWas() {
        final BufferObject inPlace = immutable();
        final BufferObject b = buffer(STATIC);
        final BufferObject fresh = buffer(rig.allocations(), STATIC, new byte[16]);
        final long source = address(CONTENT);
        idle();
        draw(inPlace);
        draw(b);
        final StreamingRing ring = r.staging();
        final StreamingRing.Slice slice = new StreamingRing.Slice();
        for (long i = rig.allocations().bytes(MemoryClass.STAGING); i >= 0L; i -= StreamingRing.CHUNK_BYTES) {
            ring.alloc(StreamingRing.CHUNK_BYTES, 16, slice);
        }
        final HookedMemory limited = new HookedMemory(rig.allocations(), 0);
        limited.beforeAllocation = () -> {
            throw outOfMemory();
        };
        Reflect.set(ring, "memory", limited);
        assertEquals(GL11.GL_OUT_OF_MEMORY, inPlace.subData(record, 1, source, 63));
        if (!rig.caps().rebar()) {
            assertEquals(GL11.GL_OUT_OF_MEMORY, b.subData(record, 0, source, 64));
            assertEquals(GL11.GL_OUT_OF_MEMORY, fresh.data(record, BYTES, source, STATIC));
        }
        Reflect.set(ring, "memory", rig.allocations());
        assertArrayEquals(CONTENT, contents(inPlace));
        assertArrayEquals(CONTENT, contents(b));
    }

    @Test
    void aLargeClearTakesLittleStaging() {
        final long size = 48L << 20;
        final BufferObject b = new BufferObject(rig.allocations());
        buffers.add(b);
        assertEquals(OK, b.data(record, size, 0L, STATIC));
        idle();
        final long before = rig.allocations().bytes(MemoryClass.STAGING);
        clear(b, 0L, size, pattern(5, 12));
        final long staged = rig.allocations().bytes(MemoryClass.STAGING) - before;
        assertTrue(staged <= StreamingRing.CHUNK_BYTES, staged + " bytes");
    }

    @Test
    void theTexelsOfALargeClearStayWhole() {
        final byte[] texel = pattern(5, 12);
        final byte[] expected = pattern(4, 4 << 20);
        final BufferObject b = buffer(rig.allocations(), STATIC, expected);
        final int offset = 5 * texel.length;
        final int bytes = 3 << 20;
        clear(b, offset, bytes, texel);
        for (int i = 0; i < bytes; i++) {
            expected[offset + i] = texel[i % texel.length];
        }
        assertArrayEquals(expected, contents(b));
    }

    @Test
    void noMemoryForAReadbackIsAGlError() {
        final byte[] content = pattern(4, 64 << 10);
        final BufferObject b = buffer(uncached(), STATIC, content);
        final long limit = Reflect.<Long>get(rig.allocations(), "maxBufferBytes");
        Reflect.set(rig.allocations(), "maxBufferBytes", 1L);
        assertEquals(GL11.GL_OUT_OF_MEMORY, b.getSubData(record, 0, address(content), content.length));
        assertEquals(GL11.GL_OUT_OF_MEMORY, b.mapRange(record, 0, content.length, READ));
        assertFalse(b.isMapped());
        Reflect.set(rig.allocations(), "maxBufferBytes", limit);
        assertArrayEquals(content, contents(b));
    }
}
