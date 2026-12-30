package com.gtnewhorizons.angelica.vulkan.pipeline;

import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.LayoutSpec;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.PipelineLayout;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorLayoutCache.SetSpec;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.shader.TestStages;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.vulkan.VK10;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

@Timeout(30)
class PipelineCacheDiskTest {

    private static final int OK = VK10.VK_SUCCESS;
    private static final int NO_MEMORY = VK10.VK_ERROR_OUT_OF_HOST_MEMORY;
    private static final int SAVED = 100;
    private static final int GROWN = 200;
    private static final int TOO_LARGE = (64 << 20) + 1;

    @TempDir Path disk;

    private final FakeDriver fake = new FakeDriver();
    private final PipelineLayout layout = new DescriptorLayoutCache(fake.device()).acquire(new LayoutSpec(SetSpec.EMPTY, SetSpec.EMPTY));
    private PipelineCache cache;

    @AfterEach
    void close() {
        cache.destroy();
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
    }

    private void session(int size) {
        session(PipelineFixtures.withoutLibraries(), size);
    }

    private void session(VkCaps caps, int size) {
        Reflect.setStatic(ShaderDiskCache.class, "root", null);
        cache = new PipelineCache(fake.device(), caps, _ -> {});
        fake.pipelineCacheData(new byte[size]);
        fake.take();
    }

    private void draw(int mask) {
        final PipelineState s = PipelineFixtures.state(TestStages.linked(layout, 11L, 14L));
        s.writeMask[0] = mask;
        cache.get(PipelineFixtures.key(s), s);
    }

    private void configure() {
        ShaderDiskCache.configure(disk, "disk");
    }

    private void saveInAnEarlierSession() {
        session(SAVED);
        draw(1);
        configure();
        cache.destroy();
    }

    private void replay() throws Exception {
        cache.replay("pack", List.of(), false).done.get(10L, TimeUnit.SECONDS);
    }

    private int bytesGivenToTheDriver() {
        return fake.take().stream().filter(call -> call.matches("CreatePipelineCache \\d+")).mapToInt(call -> Integer.parseInt(call.split(" ")[1])).sum();
    }

    private Path file() throws IOException {
        try (Stream<Path> files = Files.walk(disk.resolve("vk-pipeline"))) {
            return files.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
    }

    static Stream<Arguments> sessions() {
        final int refused = VK10.VK_ERROR_INITIALIZATION_FAILED;
        return Stream.of(
            arguments("no file", false, false, OK, OK, GROWN, 0, GROWN),
            arguments("a file", true, false, OK, OK, GROWN, SAVED, GROWN),
            arguments("a damaged file", true, true, OK, OK, GROWN, 0, GROWN),
            arguments("a file that the driver refuses", true, false, refused, OK, GROWN, 0, GROWN),
            arguments("a save that finds no memory", true, false, OK, NO_MEMORY, GROWN, SAVED, SAVED),
            arguments("a cache above the limit", true, false, OK, OK, TOO_LARGE, SAVED, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("sessions")
    void aSessionLoadsTheFileAndLeavesOneForTheNext(String name, boolean file, boolean damaged, int load, int save, int size, int given, int afterwards) throws Exception {
        for (boolean replayed : new boolean[] {true, false}) {
            ShaderDiskCache.configure(disk, "disk");
            ShaderDiskCache.deleteLayer("vk-pipeline");
            if (file) saveInAnEarlierSession();
            if (damaged) {
                final byte[] bytes = Files.readAllBytes(file());
                bytes[bytes.length - 1] ^= 1;
                Files.write(file(), bytes);
            }
            session(size);
            draw(2);
            configure();
            fake.fail("CreatePipelineCache", load);
            fake.fail("GetPipelineCacheData", save);
            if (replayed) replay();
            else cache.save();
            assertEquals(given, bytesGivenToTheDriver());
            assertEquals(Reflect.<Long>get(cache, "vkCache"), Reflect.get(Reflect.get(cache, "factory"), "cache"), "the factory still builds into the old cache");
            cache.destroy();
            for (String call : List.of("CreatePipelineCache", "GetPipelineCacheData")) {
                fake.fail(call, OK);
            }
            session(size);
            configure();
            replay();
            assertEquals(afterwards, bytesGivenToTheDriver(), "in the next session");
            cache.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void whatIsBuiltAheadUsesTheFile(boolean atLink) throws Exception {
        saveInAnEarlierSession();
        session(TestCaps.without(), SAVED);
        configure();
        final PipelineState s = PipelineFixtures.state(TestStages.linked(layout, 11L, 14L));
        if (atLink) cache.prebuild(s);
        else cache.buildAhead(s);
        PipelineFixtures.drain(cache);
        assertEquals("CreatePipelineCache " + SAVED, fake.take().getFirst());
    }

    @Test
    void theCacheIsSavedInAPauseBetweenBuilds() throws Exception {
        session(SAVED);
        configure();
        draw(1);
        cache.saveLogWhenDue();
        PipelineFixtures.drain(cache);
        assertFalse(Files.exists(disk.resolve("vk-pipeline")), "saved right after a build, without a pause");
        Reflect.set(cache, "lastBuild", System.nanoTime() - TimeUnit.SECONDS.toNanos(11L));
        cache.saveLogWhenDue();
        PipelineFixtures.drain(cache);
        assertTrue(Files.exists(file()));
    }
}
