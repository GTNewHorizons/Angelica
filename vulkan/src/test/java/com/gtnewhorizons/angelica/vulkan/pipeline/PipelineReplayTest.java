package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.testutil.TestThreads;
import com.gtnewhorizons.angelica.gpu.GpuDeviceLostError;
import com.gtnewhorizons.angelica.gpu.shader.LogicOpKey;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Pipeline;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache.Rank;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Attribute;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputLayout.Binding;
import com.gtnewhorizons.angelica.vulkan.shader.ProgramStages;
import com.gtnewhorizons.angelica.vulkan.shader.TestStages;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.vulkan.KHRLineRasterization;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(30)
public class PipelineReplayTest {

    private static final String PACK = "pack";
    private static final int BRESENHAM = KHRLineRasterization.VK_LINE_RASTERIZATION_MODE_BRESENHAM_KHR;
    private static final int RGBA8 = VK10.VK_FORMAT_R8G8B8A8_UNORM;
    private static final int D32_S8 = VK10.VK_FORMAT_D32_SFLOAT_S8_UINT;

    @TempDir Path disk;

    private final FakeDriver fake = new FakeDriver();
    private final PipelineLayout layout = new DescriptorLayoutCache(fake.device()).acquire(new LayoutSpec(SetSpec.EMPTY, SetSpec.EMPTY));
    private PipelineCache cache;

    @BeforeEach
    void open() throws Exception {
        ShaderDiskCache.configure(disk, "replay");
        session();
    }

    @AfterEach
    void close() {
        fake.release();
        cache.destroy();
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
    }

    private void session() throws Exception {
        if (cache != null) cache.destroy();
        cache = new PipelineCache(fake.device(), PipelineFixtures.withoutLibraries(), _ -> {});
        replay(PACK);
        fake.take();
    }

    private void replay(String pack, ProgramStages... linked) throws Exception {
        cache.replay(pack, List.of(linked), false).done.get(10L, TimeUnit.SECONDS);
    }

    private void draw(PipelineState... states) {
        for (PipelineState s : states) {
            cache.get(PipelineFixtures.key(s), s);
        }
    }

    private int created() {
        return (int) fake.take().stream().filter(call -> call.startsWith("Create") && call.contains("Pipelines ")).count();
    }

    private ProgramStages plain() {
        return TestStages.linked(layout, 11L, 14L);
    }

    private ProgramStages clipping() {
        return TestStages.clipping(layout, 31L, 34L, 8, 21L, 22L, 23L);
    }

    private List<ProgramStages> six() {
        return IntStream.range(0, 6).mapToObj(i -> TestStages.linked(layout, 100L + 2 * i, 101L + 2 * i)).toList();
    }

    private static PipelineState lines(ProgramStages stages) {
        final PipelineState s = PipelineFixtures.blending(stages);
        s.formats = Formats.of(new int[] {RGBA8, RGBA8}, VK10.VK_FORMAT_UNDEFINED, VK10.VK_FORMAT_S8_UINT);
        for (int slot = 0; slot < PipelineState.MAX_SLOTS; slot++) {
            final boolean attached = slot < 2;
            s.blend[slot] = attached ? PipelineState.blend(2 + 4 * slot, 3 + 4 * slot, 1 + 2 * slot, 4 + 4 * slot, 5 + 4 * slot, 2 + 2 * slot) : 0;
            s.writeMask[slot] = attached ? 5 + 4 * slot : 0;
        }
        s.logicOp = VK10.VK_LOGIC_OP_XOR;
        s.lineMode = BRESENHAM;
        s.polygonMode = VK10.VK_POLYGON_MODE_LINE;
        s.depthClamp = true;
        s.disabledClipPlanes = 0x21 & stages.clipDistanceMask();
        s.vertexInput = VertexInputLayout.of(List.of(new Binding(0, false), new Binding(2, true)), List.of(new Attribute(0, 0, VK10.VK_FORMAT_R32G32_SFLOAT, 8, 4),
            new Attribute(1, 2, RGBA8, 4, 0), new Attribute(5, 0, VK10.VK_FORMAT_R32_SFLOAT, 4, 0)), 1 << 5);
        return s;
    }

    private static PipelineState points(ProgramStages stages) {
        final PipelineState s = PipelineFixtures.state(stages);
        s.topologyClass = Topology.CLASS_POINT;
        s.pointSize = 3.0f;
        s.provokingLast = s.negativeOneToOne = true;
        return s;
    }

    private static PipelineState sampled(ProgramStages stages) {
        final PipelineState s = PipelineFixtures.state(stages);
        s.formats = Formats.of(new int[] {RGBA8}, D32_S8, D32_S8);
        s.vertexInput = VertexInputLayout.of(List.of(new Binding(0, false)), List.of(new Attribute(0, 0, VK10.VK_FORMAT_R32G32_SFLOAT, 8, 0)), 0);
        return s;
    }

    private static PipelineLog log() {
        return new PipelineLog(PipelineFixtures.withoutLibraries());
    }

    private static byte[] row(PipelineState s) {
        final PipelineLog log = log();
        log.record(s);
        return log.rowsFor("", LongSet.of(s.stages.contentHash)).getFirst();
    }

    @Test
    void whatAnEarlierSessionDrewIsBuiltBeforeTheDrawsOfItsPack() throws Exception {
        draw(lines(plain()), points(clipping()));
        cache.compute(TestStages.compute(layout, 51L), new PipelineKey());
        replay("other");
        draw(PipelineFixtures.state(plain()));
        session();
        final ProgramStages a = plain();
        final ProgramStages b = clipping();
        final ProgramStages c = TestStages.compute(layout, 51L);
        replay(PACK, a);
        assertEquals(1, created(), "the others are not linked yet");
        replay(PACK, a, b, c);
        assertEquals(2, created());
        draw(lines(a), points(b));
        cache.compute(c, new PipelineKey());
        assertEquals(0, created());
        replay("other", a, b, c);
        assertEquals(1, created());
        draw(PipelineFixtures.state(a));
        assertEquals(0, created());
    }

    @Test
    void everyFieldOfAStateSurvivesTheLog() throws Exception {
        final PipelineState fresh = new PipelineState();
        final Set<String> changed = new HashSet<>();
        final Set<String> all = new HashSet<>();
        for (PipelineState state : List.of(lines(clipping()), points(clipping()))) {
            final PipelineState back = PipelineLog.decode(row(state), state.stages);
            for (java.lang.reflect.Field field : PipelineState.class.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getName().equals("stages")) continue;
                all.add(field.getName());
                assertTrue(Objects.deepEquals(field.get(state), field.get(back)), field.getName());
                if (!Objects.deepEquals(field.get(state), field.get(fresh))) changed.add(field.getName());
            }
        }
        assertEquals(all, changed, "give each new field a value in one of these states");
    }

    private static final List<String> PROGRAMS = List.of("plain", "same", "tint", "packed");
    private static final long XOR = LogicOpKey.withClass(LogicOpKey.mesaOp(GL11.GL_XOR), 0, LogicOpKey.CLASS_RGBA8);

    private static List<String> rows(List<String> order) {
        final Map<String, ProgramStages> linked = TestStages.linkedPrograms(new FakeDriver().device(), order);
        final List<String> lines = new ArrayList<>();
        for (String name : PROGRAMS) {
            final ProgramStages stages = linked.get(name);
            final ProgramStages variant = stages.fragmentVariant(XOR);
            assertEquals(name.equals("packed"), variant == stages, "no logic op changes the packed one");
            final byte[] row = row(sampled(variant));
            assertSame(variant, PipelineLog.decode(row, stages).stages);
            lines.add("row " + name + ' ' + Long.toHexString(stages.contentHash) + ' ' + HexFormat.of().formatHex(row));
        }
        return lines;
    }

    public static void main(String[] args) {
        Formats.of(new int[3], VK10.VK_FORMAT_UNDEFINED, VK10.VK_FORMAT_UNDEFINED);
        VertexInputLayout.of(List.of(new Binding(1, false)), List.of(), 0);
        rows(Arrays.asList(args)).forEach(System.out::println);
    }

    @Test
    void contentHashesAndRowsAreTheSameInAnotherJvm() throws Exception {
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
        final List<String> here = rows(PROGRAMS);
        final List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        command.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), PipelineReplayTest.class.getName()));
        command.addAll(PROGRAMS.reversed());
        final Process child = new ProcessBuilder(command).redirectErrorStream(true).start();
        final String output = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, child.waitFor(), output);
        assertEquals(here, output.lines().filter(line -> line.startsWith("row ")).toList(), output);
        final List<String> hashes = here.stream().map(line -> line.split(" ")[2]).toList();
        assertEquals(hashes.get(0), hashes.get(1));
        assertEquals(3, new HashSet<>(hashes).size(), hashes.toString());
    }

    @Test
    void anotherDriverOrFeatureHasItsOwnLog() {
        final PipelineLog log = new PipelineLog(TestCaps.without());
        log.record(PipelineFixtures.state(plain()));
        log.save();
        final LongSet programs = LongSet.of(plain().contentHash);
        assertEquals(1, new PipelineLog(TestCaps.without()).rowsFor("", programs).size());
        assertEquals(List.of(), new PipelineLog(TestCaps.driver(VK12.VK_DRIVER_ID_MESA_LLVMPIPE)).rowsFor("", programs));
        assertEquals(List.of(), new PipelineLog(TestCaps.without(DeviceFeature.LOGIC_OP)).rowsFor("", programs));
    }

    @Test
    void theRowsOfLinkedProgramsAreDroppedLast() {
        final PipelineLog log = log();
        final PipelineState linked = PipelineFixtures.state(plain());
        final PipelineState other = PipelineFixtures.state(clipping());
        log.record(linked);
        for (int size = 1; size <= 4095; size++) {
            other.pointSize = size;
            log.record(other);
        }
        log.save();
        final LongSet programs = LongSet.of(linked.stages.contentHash);
        assertEquals(1, log.rowsFor("", programs).size());
        assertFalse(log.isDirty(), "a link alone writes no file");
        other.pointSize = 4096;
        log.record(other);
        assertEquals(1, log.rowsFor("", programs).size());
        assertEquals(4095, log.rowsFor("", LongSet.of(other.stages.contentHash)).size());
    }

    private ThreadPoolExecutor pool() {
        return Reflect.get(cache, "shaderBuilds");
    }

    private void drawSixAndHoldTheNextBuilds() throws Exception {
        for (ProgramStages stages : six()) {
            draw(PipelineFixtures.state(stages));
        }
        session();
        fake.hold("CreateGraphicsPipelines");
    }

    private static void await(BooleanSupplier begun) throws InterruptedException {
        for (final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10L); !begun.getAsBoolean(); Thread.sleep(1L)) {
            assertTrue(System.nanoTime() < end, "not begun");
        }
    }

    @Test
    void stoppingDropsWaitingLinksBeforeItWaitsForBuilds() throws Exception {
        drawSixAndHoldTheNextBuilds();
        cache.replay(PACK, six(), false);
        assertTrue(fake.awaitHeld(1));
        final ThreadPoolExecutor links = Reflect.get(cache, "optimizedLinks");
        final CountDownLatch linking = new CountDownLatch(1);
        try {
            links.execute(() -> assertDoesNotThrow(() -> linking.await()));
            links.execute(() -> {});
            final TestThreads.Worker stopping = TestThreads.start("stop", cache::stopBackground);
            await(() -> links.isShutdown() && links.getQueue().isEmpty());
            linking.countDown();
            fake.release();
            stopping.join();
        } finally {
            linking.countDown();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"the shutdown", "another pack", "the delete of its programs"})
    void aReplayIsEndedBy(String what) throws Exception {
        drawSixAndHoldTheNextBuilds();
        final List<ProgramStages> programs = six();
        final CompletableFuture<Void> replayed = cache.replay(PACK, programs, false).done;
        final int workers = pool().getCorePoolSize();
        assertTrue(fake.awaitHeld(workers));
        final boolean deleted = what.equals("the delete of its programs");
        final TestThreads.Worker ending = TestThreads.start("ends the replay", () -> {
            if (deleted) programs.forEach(cache::evict);
            else if (what.equals("another pack")) cache.replay("other", List.of(), false);
            else cache.stopBackground();
        });
        final BooleanSupplier begun;
        if (deleted) begun = () -> Reflect.<Integer>get(Reflect.get(cache, "table"), "settling") > 0;
        else if (what.equals("another pack")) begun = replayed::isDone;
        else begun = () -> pool().isShutdown() && pool().getQueue().isEmpty();
        await(begun);
        fake.release();
        ending.join();
        if (deleted) replayed.get(10L, TimeUnit.SECONDS);
        else assertEquals(what.equals("another pack"), replayed.isCancelled());
        if (!pool().isShutdown()) PipelineFixtures.drain(cache);
        assertEquals(workers, created(), "only the builds that had begun");
    }

    @Test
    void aLostDeviceEndsTheReplayWithItsError() throws Exception {
        drawSixAndHoldTheNextBuilds();
        final CompletableFuture<Void> replayed = cache.replay(PACK, six(), false).done;
        assertTrue(fake.awaitHeld(1));
        fake.fail("CreateGraphicsPipelines", VK10.VK_ERROR_DEVICE_LOST);
        fake.release();
        assertInstanceOf(GpuDeviceLostError.class, assertThrows(ExecutionException.class, () -> replayed.get(10L, TimeUnit.SECONDS)).getCause());
    }

    private Pipeline ask(PipelineState s) {
        return cache.getOrStart(PipelineFixtures.key(s), s);
    }

    @Test
    void aMissingPipelineIsBuiltOnceByAWorkerWhileTheDrawsGoOn() throws Exception {
        final ProgramStages program = plain();
        final PipelineState drawn = lines(program);
        fake.hold("CreateGraphicsPipelines");
        assertNull(ask(drawn));
        drawn.polygonMode = VK10.VK_POLYGON_MODE_FILL;
        assertTrue(fake.awaitHeld(1));
        assertNull(ask(lines(program)), "while the worker builds it");
        fake.release();
        PipelineFixtures.drain(cache);
        assertEquals(1, created());
        assertNotNull(ask(lines(program)));
        assertEquals(0, created());
        session();
        final ProgramStages again = plain();
        replay(PACK, again);
        assertEquals(1, created());
        draw(lines(again));
        assertEquals(0, created(), "the row holds the state of the first draw");
    }

    @ParameterizedTest
    @ValueSource(ints = {VK10.VK_ERROR_INITIALIZATION_FAILED, VK10.VK_ERROR_DEVICE_LOST})
    void aBuildThatFailedOnTheWorkerIsRepeatedByTheDraw(int result) throws Exception {
        final PipelineState drawn = lines(plain());
        fake.fail("CreateGraphicsPipelines", result);
        assertNull(ask(drawn));
        PipelineFixtures.drain(cache);
        assertEquals(1, created());
        assertEquals(result == VK10.VK_ERROR_DEVICE_LOST ? GpuDeviceLostError.class : VulkanException.class, assertThrows(Throwable.class, () -> ask(drawn)).getClass());
        assertEquals(1, created(), "on the thread of the draw alone");
    }

    @Test
    void aProgramThatIsDeletedWhileItsBuildWaitsIsNotBuilt() throws Exception {
        fake.hold("CreateGraphicsPipelines");
        final int workers = pool().getCorePoolSize();
        final List<ProgramStages> programs = six();
        for (int i = 0; i < workers; i++) {
            assertNull(ask(PipelineFixtures.state(programs.get(i))));
        }
        assertTrue(fake.awaitHeld(workers));
        final PipelineState deleted = PipelineFixtures.state(programs.get(workers));
        assertNull(ask(deleted));
        cache.evict(deleted.stages);
        fake.release();
        PipelineFixtures.drain(cache);
        assertEquals(workers, created());
        assertThrows(IllegalStateException.class, () -> ask(deleted));
        assertEquals(Map.of(), Reflect.get(cache, "started"));
    }

    @Test
    void whatADrawNeedsIsBuiltBeforeTheRowsOfTheLog() throws Exception {
        drawSixAndHoldTheNextBuilds();
        final CompletableFuture<Void> replayed = cache.replay(PACK, six(), false).done;
        assertTrue(fake.awaitHeld(pool().getCorePoolSize()));
        assertNull(ask(lines(plain())));
        assertEquals(Rank.DRAW, Reflect.get(pool().getQueue().peek(), "rank"));
        fake.release();
        replayed.get(10L, TimeUnit.SECONDS);
    }

    @Test
    void aDeviceWithPipelineLibrariesLeavesNothingOut() {
        cache.destroy();
        cache = new PipelineCache(fake.device(), TestCaps.without(), _ -> {});
        assertNotNull(ask(lines(plain())));
    }
}
