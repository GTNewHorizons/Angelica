package com.gtnewhorizons.angelica.vulkan.rig;

import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequests;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.gpu.debug.DebugMessageRelay;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanInstance;
import com.gtnewhorizons.angelica.vulkan.device.VulkanProbe;
import com.gtnewhorizons.angelica.vulkan.frame.Commands;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.frame.TrackedVersion;
import com.gtnewhorizons.angelica.vulkan.memory.Allocations;
import com.gtnewhorizons.angelica.vulkan.memory.Destroyable;
import com.gtnewhorizons.angelica.vulkan.memory.MemoryClass;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.sync.BarrierBatch;
import com.gtnewhorizons.angelica.vulkan.sync.TrackedImage;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.KHRDebug;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLInit;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public final class VkRig implements BeforeEachCallback, AfterEachCallback {

    private static final boolean VALIDATION = !"false".equals(System.getProperty("angelica.vulkan.rig.validation"));
    private static final List<String> ERRORS = Collections.synchronizedList(new ArrayList<>());
    private static Shared shared;
    private static boolean driverPrinted;

    private record Shared(VulkanInstance.Loader loader, VulkanInstance instance, VkPhysicalDevice physicalDevice, VulkanDevice device) {}

    public static final class Buf extends TrackedVersion implements Destroyable {
        private final Allocations allocations;
        private final Allocations.Buffer buffer;
        private final AtomicInteger destroys = new AtomicInteger();

        private Buf(Allocations allocations, long size) {
            this.allocations = allocations;
            this.buffer = allocations.allocate(size, MemoryClass.DEVICE);
        }

        public long handle() {
            return buffer.handle();
        }

        public long size() {
            return buffer.size();
        }

        public int destroys() {
            return destroys.get();
        }

        @Override
        public void destroy() {
            if (destroys.getAndIncrement() == 0) allocations.free(buffer);
        }

        private void destroyLeftover() {
            if (destroys.get() == 0) destroy();
        }
    }

    public record Image(long handle, long allocation, int width, int height, TrackedImage tracked) {}

    private final VulkanInstance.Loader loader;
    private final List<Buf> buffers = Collections.synchronizedList(new ArrayList<>());
    private final List<Image> images = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger gpuWaits = new AtomicInteger();
    private Allocations allocations;
    private Recorders recorders;

    public VkRig() {
        this(VulkanInstance.Loader.SYSTEM);
    }

    private VkRig(VulkanInstance.Loader loader) {
        this.loader = loader;
    }

    public static <T> T onWindowsThread(Callable<T> task) {
        final FutureTask<T> running = new FutureTask<>(task);
        final Thread window = new Thread(() -> {
            running.run();
            while (true) {
                LockSupport.park();
            }
        }, "window");
        window.setDaemon(true);
        window.start();
        try {
            return running.get(60, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException cause) throw cause;
            throw new AssertionError(e.getCause());
        } catch (InterruptedException | TimeoutException e) {
            throw new AssertionError(e);
        }
    }

    public static void initVideo() {
        SDLHints.SDL_SetHint(SDLHints.SDL_HINT_MAC_BACKGROUND_APP, "1");
        assertTrue(SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO), () -> "SDL_Init failed: " + SDLError.SDL_GetError());
    }

    public static VkRig sdl() {
        return new VkRig(VulkanInstance.Loader.SDL);
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        context.getRoot().getStore(ExtensionContext.Namespace.create(VkRig.class)).getOrComputeIfAbsent("close", _ -> (AutoCloseable) VkRig::closeShared);
        open(loader);
        allocations = new Allocations(shared.device);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        if (allocations == null) return;
        try {
            shutdownRecorders();
        } finally {
            try {
                destroyLeftovers();
            } finally {
                assertNoErrors();
            }
        }
    }

    private synchronized void destroyLeftovers() {
        for (Buf b : buffers) {
            b.destroyLeftover();
        }
        for (Image i : images) {
            Vma.vmaDestroyImage(shared.device.allocator(), i.handle, i.allocation);
        }
        buffers.clear();
        images.clear();
        allocations = null;
    }

    private static void open(VulkanInstance.Loader loader) {
        if (shared != null && shared.loader == loader) return;
        closeShared();
        final VulkanProbe.Result probe = probe(loader);
        VulkanDevice device = null;
        try {
            device = VulkanDevice.create(probe.instance(), probe.physicalDevice(), probe.caps());
        } finally {
            if (device == null) probe.instance().destroy();
        }
        shared = new Shared(loader, probe.instance(), probe.physicalDevice(), device);
    }

    public static void requireValidation() {
        assumeTrue(VALIDATION, "runs without the validation layer");
    }

    public static VulkanProbe.Result probe(VulkanInstance.Loader loader) {
        return probe(loader, DeviceRequests.close());
    }

    public static VulkanProbe.Result probe(VulkanInstance.Loader loader, List<DeviceRequest> requests) {
        listen();
        final VulkanProbe.Result probe = VulkanProbe.run(loader, requests);
        boolean validated = false;
        try {
            assertTrue(SystemProperties.VULKAN_DEBUG, "run through a rig task: validation is off");
            assertTrue(!VALIDATION || probe.instance().validationActive(), "the validation layer is missing");
            validated = true;
        } finally {
            if (!validated) probe.instance().destroy();
        }
        printDriver(probe.caps());
        return probe;
    }

    private static void printDriver(VkCaps caps) {
        if (driverPrinted) return;
        driverPrinted = true;
        System.out.println("vk-rig driver: " + caps.device().describe());
    }

    public static void closeShared() {
        if (shared == null) return;
        final Shared closing = shared;
        shared = null;
        closing.device.destroy();
        closing.instance.destroy();
        assertNoErrors();
    }

    public static void listen() {
        DebugMessageRelay.setListener((_, type, _, _, _, message, _) -> {
            if (type == KHRDebug.GL_DEBUG_TYPE_ERROR) ERRORS.add(MemoryUtil.memUTF8(message));
        }, 0L);
    }

    public static List<String> drainErrors() {
        synchronized (ERRORS) {
            final List<String> out = List.copyOf(ERRORS);
            ERRORS.clear();
            return out;
        }
    }

    public static void assertNoErrors() {
        assertEquals(List.of(), drainErrors(), "validation errors");
    }

    public VulkanInstance instance() {
        return shared.instance;
    }

    public VkPhysicalDevice physicalDevice() {
        return shared.physicalDevice;
    }

    public VulkanDevice device() {
        return shared.device;
    }

    public VkCaps caps() {
        return shared.device.caps();
    }

    public Allocations allocations() {
        return allocations;
    }

    public int gpuWaits() {
        return gpuWaits.get();
    }

    public synchronized Recorders recorders() {
        if (allocations == null) throw new IllegalStateException("the test has ended");
        if (recorders == null) recorders = new Recorders(shared.device, allocations, RenderBackend.MAX_FRAMES_IN_FLIGHT, _ -> gpuWaits.incrementAndGet());
        return recorders;
    }

    public Recorder recorder() {
        return recorders().current();
    }

    public synchronized boolean shutdownRecorders() {
        if (recorders == null) return true;
        final Recorders closing = recorders;
        recorders = null;
        return closing.shutdown();
    }

    public Buf buffer(long size) {
        final Buf b = new Buf(allocations, size);
        buffers.add(b);
        return b;
    }

    public static int[] ramp(int first, long bytes) {
        final int[] words = new int[(int) (bytes >> 2)];
        for (int i = 0; i < words.length; i++) {
            words[i] = first + i;
        }
        return words;
    }

    public static void copy(Commands c, long src, long srcOffset, long dst, long dstOffset, long size) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack);
            region.get(0).srcOffset(srcOffset).dstOffset(dstOffset).size(size);
            VK10.vkCmdCopyBuffer(c.cmd(), src, dst, region);
        }
    }

    public static StreamingRing.Slice slice(Recorder r, int[] words) {
        final StreamingRing.Slice slice = new StreamingRing.Slice();
        r.staging().alloc(words.length * 4L, 16, slice);
        MemoryUtil.memIntBuffer(slice.address(), words.length).put(words);
        return slice;
    }

    public void upload(Recorder r, Buf target, int first) {
        upload(r, target, 0L, ramp(first, target.size()));
    }

    public void upload(Recorder r, Buf target, long offset, int[] words) {
        final StreamingRing.Slice slice = slice(r, words);
        final long bytes = words.length * 4L;
        final Commands c = r.uploads().begin(null, target, true);
        copy(c, slice.buffer().handle(), slice.offset(), target.handle(), offset, bytes);
    }

    public void copy(Recorder r, Buf from, Buf to) {
        assertTrue(r.uses().read(from));
        assertTrue(r.uses().write(to));
        r.commands().outsideRendering();
        BarrierBatch.beforeCopies(r.commands().cmd());
        copy(r.commands(), from.handle(), 0L, to.handle(), 0L, from.size());
        BarrierBatch.afterCopies(r.commands().cmd());
    }

    public void fill(Recorder r, Buf target, int word) {
        assertTrue(r.uses().write(target));
        r.commands().outsideRendering();
        BarrierBatch.beforeCopies(r.commands().cmd());
        VK10.vkCmdFillBuffer(r.commands().cmd(), target.handle(), 0L, VK10.VK_WHOLE_SIZE, word);
        BarrierBatch.afterCopies(r.commands().cmd());
    }

    public void keepTheGpuBusy(Recorder r) {
        final Buf buffer = buffer(64L << 20);
        for (int i = 0; i < 32; i++) {
            fill(r, buffer, i);
        }
    }

    public int[] words(Buf b) {
        final Recorder r = recorder();
        recorders.flush(r, "readback");
        final Allocations.Buffer to = recorders.acquireReadback(b.size());
        assertTrue(r.uses().read(b));
        copy(r.commands(), b.handle(), 0L, to.handle(), 0L, b.size());
        BarrierBatch.afterCopies(r.commands().cmd());
        recorders.waitFor(recorders.flush(r, "readback"));
        final int[] words = new int[(int) (b.size() >> 2)];
        MemoryUtil.memIntBuffer(to.mapped(), words.length).get(words);
        recorders.releaseReadback(to);
        return words;
    }

    public Image image(int width, int height, int format, int usage) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final VkImageCreateInfo info = VkImageCreateInfo.calloc(stack).sType$Default().imageType(VK10.VK_IMAGE_TYPE_2D).format(format)
                .mipLevels(1).arrayLayers(1).samples(VK10.VK_SAMPLE_COUNT_1_BIT).tiling(VK10.VK_IMAGE_TILING_OPTIMAL)
                .usage(usage | VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT);
            info.extent().set(width, height, 1);
            final LongBuffer pImage = stack.mallocLong(1);
            final PointerBuffer pAllocation = stack.mallocPointer(1);
            final VmaAllocationCreateInfo allocation = VmaAllocationCreateInfo.calloc(stack).usage(Vma.VMA_MEMORY_USAGE_AUTO);
            assertEquals(VK10.VK_SUCCESS, Vma.vmaCreateImage(shared.device.allocator(), info, allocation, pImage, pAllocation, null));
            final Image image = new Image(pImage.get(0), pAllocation.get(0), width, height, new TrackedImage(pImage.get(0), VK10.VK_IMAGE_ASPECT_COLOR_BIT, "rig image"));
            images.add(image);
            return image;
        }
    }
}
