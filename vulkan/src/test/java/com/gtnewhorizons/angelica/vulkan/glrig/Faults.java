package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorAccess;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorAllocator;
import com.gtnewhorizons.angelica.vulkan.device.VulkanException;
import com.gtnewhorizons.angelica.vulkan.frame.FakeDriver;
import com.gtnewhorizons.angelica.vulkan.gl.GlRigAccess;
import com.gtnewhorizons.angelica.vulkan.memory.StreamingRing;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineCache;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineFixtures;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.lwjgl.vulkan.VK10;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;

final class Faults implements AutoCloseable {

    private final Object owner;
    private final String field;
    private final Object real;
    private FakeDriver driver;
    private int asked;

    interface Handler {
        Object call(String method, Object[] args, Callable<Object> real) throws Exception;
    }

    private Faults(Object owner, String field) {
        this.owner = owner;
        this.field = field;
        real = Reflect.get(owner, field);
    }

    int asked() {
        if (driver != null) asked += driver.take().size();
        return asked;
    }

    static Faults noDescriptorMemory() {
        final DescriptorAllocator descriptors = Reflect.get(GlRig.session().recorder(), "descriptors");
        DescriptorAccess.forgetSets(descriptors);
        final Faults faults = new Faults(descriptors, "device");
        faults.driver = new FakeDriver();
        faults.driver.fail("CreateDescriptorPool", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        faults.driver.fail("AllocateDescriptorSets", VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        Reflect.set(descriptors, "device", faults.driver.device());
        return faults;
    }

    static Faults intercept(Object owner, String field, Handler handler) {
        final Faults faults = new Faults(owner, field);
        final Class<?> type = Reflect.field(owner.getClass(), field).getType();
        Reflect.set(owner, field, Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (_, method, args) -> {
            method.setAccessible(true);
            return handler.call(method.getName(), args, () -> method.invoke(faults.real, args));
        }));
        return faults;
    }

    static Faults noTexelViews(int buffer) {
        final Faults[] faults = new Faults[1];
        return faults[0] = intercept(GlRigAccess.version(GlRig.session(), buffer), "memory", (method, _, real) -> {
            if (!method.equals("createTexelView")) return real.call();
            faults[0].asked++;
            throw new VulkanException(method, VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY);
        });
    }

    static Faults noImages(int refusals) {
        final Faults[] faults = new Faults[1];
        return faults[0] = intercept(Reflect.get(GlRig.session(), "images"), "backing", (method, _, real) -> method.equals("createImage") && faults[0].asked++ < refusals ? VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY : real.call());
    }

    static Faults noViews(LongSet images) {
        return intercept(Reflect.get(GlRig.session(), "images"), "backing", (method, args, real) -> {
            if (method.equals("createView")) return VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY;
            final Object result = real.call();
            if (method.equals("createImage")) images.add(((long[]) args[1])[0]);
            if (method.equals("destroyImage")) images.remove((long) args[0]);
            return result;
        });
    }

    static Faults noUniformMemory(int result) {
        final StreamingRing uniforms = GlRig.session().recorder().recorder.uniforms();
        Reflect.set(uniforms, "current", null);
        for (Object chunk : Reflect.<List<?>>get(uniforms, "chunks")) {
            Reflect.set(chunk, "inRecording", true);
        }
        return intercept(uniforms, "memory", (method, _, real) -> {
            if (!method.equals("allocate")) return real.call();
            throw new VulkanException(method, result);
        });
    }

    static Faults failedBuilds(FakeDriver fake, int result) throws InterruptedException {
        fake.fail("CreateGraphicsPipelines", result);
        fake.fail("CreateComputePipelines", result);
        awaitBuilds();
        final Faults faults = new Faults(Reflect.get(Reflect.get(GlRig.session(), "pipelines"), "factory"), "device");
        Reflect.set(faults.owner, "device", fake.device());
        return faults;
    }

    static void awaitBuilds() throws InterruptedException {
        while (Reflect.<AtomicInteger>getStatic(AngelicaWorkers.class, "inFlight").get() != 0) {
            Thread.sleep(1L);
        }
        final PipelineCache pipelines = Reflect.get(GlRig.session(), "pipelines");
        PipelineFixtures.drain(pipelines);
        final CountDownLatch linked = new CountDownLatch(1);
        Reflect.<ThreadPoolExecutor>get(pipelines, "optimizedLinks").execute(linked::countDown);
        linked.await();
    }

    @Override
    public void close() {
        Reflect.set(owner, field, real);
    }
}
