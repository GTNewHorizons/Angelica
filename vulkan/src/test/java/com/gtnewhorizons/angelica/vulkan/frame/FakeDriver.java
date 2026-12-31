package com.gtnewhorizons.angelica.vulkan.frame;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.EXTDebugUtils;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VKCapabilitiesDevice;
import org.lwjgl.vulkan.VKCapabilitiesInstance;
import org.lwjgl.vulkan.VkDebugUtilsObjectNameInfoEXT;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

public final class FakeDriver {

    // An exception in here ends the JVM
    private interface Effect {
        Object of(FakeDriver driver, Object[] args);
    }

    private record Function(String name, String signature, Effect effect) {}

    private static final Function OTHER = new Function("Other", "", (_, _) -> null);
    private static final long CALL_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(10L);

    private static final Map<String, Function> FUNCTIONS = new HashMap<>();

    private static void function(String name, String signature, Effect effect) {
        FUNCTIONS.put("vk" + name, new Function(name, signature, effect));
    }

    static {
        for (String name : List.of("CommandPool", "ShaderModule")) {
            function("Create" + name, "ppp", FakeDriver::create);
        }
        for (String name : List.of("DescriptorSetLayout", "PipelineLayout", "DescriptorPool", "Sampler")) {
            function("Create" + name, "ppp", (driver, args) -> {
                final Object handle = driver.create(args);
                driver.live.put((Long) handle, name);
                if (name.equals("DescriptorPool")) driver.setsLeft.put((Long) handle, VkDescriptorPoolCreateInfo.nmaxSets((long) args[0]));
                return handle;
            });
            function("Destroy" + name, "pp", (driver, args) -> driver.live.remove((Long) args[0]) == null ? args[0] + " is not live" : null);
        }
        function("AllocateDescriptorSets", "pp", (driver, args) -> {
            final int left = driver.setsLeft.merge(VkDescriptorSetAllocateInfo.ndescriptorPool((long) args[0]), -1, Integer::sum);
            return left < 0 ? (Object) VK11.VK_ERROR_OUT_OF_POOL_MEMORY : driver.create(args);
        });
        for (String name : List.of("CreateGraphicsPipelines", "CreateComputePipelines")) {
            function(name, "pippp", FakeDriver::create);
        }
        function("AllocateCommandBuffers", "pp", FakeDriver::create);
        for (String name : List.of("Pipeline", "ShaderModule")) {
            function("Destroy" + name, "pp", (_, args) -> args[0]);
        }
        function("CreatePipelineCache", "ppp", (driver, args) -> {
            driver.create(args);
            return VkPipelineCacheCreateInfo.ninitialDataSize((long) args[0]);
        });
        function("GetPipelineCacheData", "ppp", (driver, args) -> {
            if ((long) args[2] == 0L) MemoryUtil.memPutAddress((long) args[1], driver.pipelineCacheData.length);
            else MemoryUtil.memByteBuffer((long) args[2], driver.pipelineCacheData.length).put(driver.pipelineCacheData);
            return null;
        });
        function("GetPhysicalDeviceProperties", "p", (_, args) -> {
            MemoryUtil.memSet((long) args[0], 0, VkPhysicalDeviceProperties.SIZEOF);
            return null;
        });
        function("QueueSubmit2", "ipp", (_, _) -> "called");
        function("QueuePresentKHR", "p", (_, _) -> "called");
        function("DestroySwapchainKHR", "pp", (_, args) -> args[0] + " on " + Thread.currentThread().getName());
        for (String name : List.of("QueueWaitIdle", "DeviceWaitIdle")) {
            function(name, "", (_, _) -> "called");
        }
        function("SetDebugUtilsObjectNameEXT", "p", (_, args) -> {
            final long info = (long) args[0];
            return VkDebugUtilsObjectNameInfoEXT.nobjectType(info) + " " + VkDebugUtilsObjectNameInfoEXT.nobjectHandle(info) + " " + VkDebugUtilsObjectNameInfoEXT.npObjectNameString(info);
        });
        function("CmdWriteTimestamp2", "ppi", (_, args) -> args[0] + " " + args[1] + " " + args[2]);
        function("CmdFillBuffer", "pppi", (_, args) -> args[0] + " " + args[1] + " " + args[2]);
        function("CmdPipelineBarrier2", "p", (_, args) -> {
            final VkMemoryBarrier2.Buffer memory = VkDependencyInfo.create((long) args[0]).pMemoryBarriers();
            return memory == null || !memory.hasRemaining() ? null : memory.srcStageMask() + "/" + memory.srcAccessMask() + " to " + memory.dstStageMask() + "/" + memory.dstAccessMask();
        });
    }

    private final Arena arena = Arena.ofAuto();
    private final Map<Function, Long> stubs = new HashMap<>();
    private final List<String> calls = new ArrayList<>();
    private final Map<String, Integer> failures = new HashMap<>();
    private final Map<Long, String> live = new HashMap<>();
    private final Map<Long, Integer> setsLeft = new HashMap<>();
    private byte[] pipelineCacheData = {};
    private String held;
    private int holding;
    private long handles;
    private final VkDevice device = Reflect.allocate(VkDevice.class);
    private final RecordingEpochs epochs = new RecordingEpochs();
    private final SubmitBatch batch = new SubmitBatch();
    private final CommandRecorder commands;
    private long submitted;

    public FakeDriver() {
        final FunctionProvider functions = name -> stub(MemoryUtil.memASCII(MemoryUtil.memAddress(name)));
        final VkPhysicalDevice physicalDevice = Reflect.allocate(VkPhysicalDevice.class);
        Reflect.set(physicalDevice, "address", ++handles);
        Reflect.set(physicalDevice, "capabilities", capabilities(VKCapabilitiesInstance.class, functions, VK13.VK_API_VERSION_1_3, Set.of("Vulkan10", EXTDebugUtils.VK_EXT_DEBUG_UTILS_EXTENSION_NAME), Set.of()));
        Reflect.set(device, "address", ++handles);
        Reflect.set(device, "capabilities", capabilities(VKCapabilitiesDevice.class, functions, null, VK13.VK_API_VERSION_1_3, Set.of("Vulkan10", "Vulkan11", "Vulkan12", "Vulkan13", KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME)));
        Reflect.set(device, "physicalDevice", physicalDevice);
        commands = new CommandRecorder(new CommandPools(device, 0, 1), epochs, new RecorderCounters(), batch);
        calls.clear();
    }

    private static Object capabilities(Class<?> type, Object... arguments) {
        final Constructor<?> constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        try {
            return constructor.newInstance(arguments);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private long stub(String name) {
        return stubs.computeIfAbsent(FUNCTIONS.getOrDefault(name, OTHER), function -> {
            final MemoryLayout[] arguments = new MemoryLayout[function.signature.length() + 1];
            arguments[0] = ValueLayout.JAVA_LONG;
            for (int i = 1; i < arguments.length; i++) {
                arguments[i] = function.signature.charAt(i - 1) == 'i' ? ValueLayout.JAVA_INT : ValueLayout.JAVA_LONG;
            }
            final FunctionDescriptor type = FunctionDescriptor.of(ValueLayout.JAVA_INT, arguments);
            try {
                final MethodHandle called = MethodHandles.lookup().findVirtual(FakeDriver.class, "called", MethodType.methodType(int.class, Function.class, long.class, Object[].class));
                return Linker.nativeLinker().upcallStub(MethodHandles.insertArguments(called, 0, this, function).asCollector(Object[].class, arguments.length - 1).asType(type.toMethodType()), type, arena).address();
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
    }

    private synchronized int called(Function function, long dispatchable, Object[] args) {
        if (function.name.equals(held)) awaitRelease();
        final Integer failure = failures.get(function.name);
        final Object shown = failure != null ? "failed" : function.effect.of(this, args);
        if (shown != null) calls.add(function.name + " " + shown);
        notifyAll();
        if (failure != null) return failure;
        return shown instanceof Integer result ? result : VK10.VK_SUCCESS;
    }

    private void awaitRelease() {
        final String name = held;
        holding++;
        notifyAll();
        boolean interrupted = false;
        while (name.equals(held)) {
            try {
                wait();
            } catch (InterruptedException _) {
                interrupted = true;
            }
        }
        holding--;
        if (interrupted) Thread.currentThread().interrupt();
    }

    private Object create(Object[] args) {
        MemoryUtil.memPutLong((long) args[args.length - 1], ++handles);
        return handles;
    }

    public synchronized void fail(String name, int result) {
        if (result == VK10.VK_SUCCESS) failures.remove(name);
        else failures.put(name, result);
    }

    public synchronized Set<Long> live(String type) {
        return live.keySet().stream().filter(handle -> live.get(handle).equals(type)).collect(Collectors.toSet());
    }

    public synchronized void hold(String name) {
        held = name;
    }

    public synchronized void release() {
        held = null;
        notifyAll();
    }

    public synchronized boolean awaitHeld(int calls) throws InterruptedException {
        for (long end = System.nanoTime() + CALL_TIMEOUT_NANOS, left; holding < calls; TimeUnit.NANOSECONDS.timedWait(this, left)) {
            if ((left = end - System.nanoTime()) <= 0L) return false;
        }
        return true;
    }

    public synchronized void pipelineCacheData(byte[] data) {
        pipelineCacheData = data;
    }

    public synchronized List<String> take() {
        final List<String> out = List.copyOf(calls);
        calls.clear();
        return out;
    }

    public synchronized List<String> awaitCalls(int count) throws InterruptedException {
        for (long end = System.nanoTime() + CALL_TIMEOUT_NANOS, left; calls.size() < count; TimeUnit.NANOSECONDS.timedWait(this, left)) {
            if ((left = end - System.nanoTime()) <= 0L) throw new AssertionError(count + " calls expected, got " + calls);
        }
        return take();
    }

    public VkDevice device() {
        return device;
    }

    public CommandRecorder commands() {
        return commands;
    }

    public RecordingUses uses() {
        return new RecordingUses(epochs);
    }

    public void submit() {
        commands.end();
        batch.clear();
        epochs.submitted(++submitted);
    }
}
