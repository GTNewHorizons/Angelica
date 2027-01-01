package com.gtnewhorizons.angelica.sdlgpu.rt;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.device.Submits;
import org.lwjgl.PointerBuffer;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferCreateInfo;
import org.lwjgl.sdl.SDL_GPUBufferRegion;
import org.lwjgl.sdl.SDL_GPUComputePipelineCreateInfo;
import org.lwjgl.sdl.SDL_GPUStorageBufferReadWriteBinding;
import org.lwjgl.sdl.SDL_GPUTransferBufferCreateInfo;
import org.lwjgl.sdl.SDL_GPUTransferBufferLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.vulkan.VkAccelerationStructureBuildGeometryInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildRangeInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureBuildSizesInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureCreateInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureDeviceAddressInfoKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryInstancesDataKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryKHR;
import org.lwjgl.vulkan.VkAccelerationStructureGeometryTrianglesDataKHR;
import org.lwjgl.vulkan.VkAccelerationStructureInstanceKHR;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferDeviceAddressInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkMemoryAllocateFlagsInfo;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkPhysicalDeviceAccelerationStructurePropertiesKHR;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;
import org.lwjgl.vulkan.VkSubmitInfo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.system.MemoryUtil.memFloatBuffer;
import static org.lwjgl.system.MemoryUtil.memFree;
import static org.lwjgl.system.MemoryUtil.memSet;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceProperties2;
import static org.lwjgl.vulkan.VK12.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT;
import static org.lwjgl.vulkan.VK12.VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT;
import static org.lwjgl.vulkan.VK12.vkGetBufferDeviceAddress;

final class VkRtSelfTest {
    private static final String SHADER = "/assets/angelica/shaders/sdlgpu/rt/selftest.csh";
    // With the relaxed rules glslang drops the constructor of the TLAS, which only some drivers accept
    static final SpirvCompiler.Options OPTIONS = new SpirvCompiler.Options(Shaderc.shaderc_target_env_vulkan,
        Shaderc.shaderc_env_version_vulkan_1_2, false, false, false, false, 0, 0);
    private static final long BUILD_TIMEOUT_NANOS = 5_000_000_000L;

    private VkRtSelfTest() {}

    static String run(long sdlDevice, VkRtContext ctx) throws IOException {
        final Scene scene = new Scene(ctx);
        try {
            final long start = System.nanoTime();
            final long tlasAddress = scene.build();
            final double buildMs = (System.nanoTime() - start) / 1e6;

            final String verdict = verdict(sdlDevice, tlasAddress);
            if (verdict.startsWith("PASS")) {
                VkRt.LOG.info(String.format(Locale.ROOT, "self-test %s | BLAS %d B, TLAS %d B, built in %.1f ms on %s", verdict, scene.blasSize, scene.tlasSize, buildMs, ctx.ownQueue ? "queue 1" : "SDL's queue"));
            } else {
                VkRt.LOG.error("self-test {}", verdict);
            }
            return verdict;
        } finally {
            SDL_WaitForGPUIdle(sdlDevice);
            scene.destroy();
        }
    }

    static String verdict(long sdlDevice, long tlasAddress) throws IOException {
        final String source = new String(resource(SHADER), StandardCharsets.UTF_8);
        final SpirvCompiler.Result compiled = SpirvCompiler.compile(source, Shaderc.shaderc_compute_shader, "vkrt_selftest", OPTIONS, false);
        if (compiled.spirv() == null) return "FAIL: shaderc rejected the ray query shader: " + compiled.error();
        try {
            return verdict(trace(sdlDevice, tlasAddress, compiled.spirv()));
        } finally {
            memFree(compiled.spirv());
        }
    }

    private static String verdict(float[] f) {
        final boolean ran = f[12] == 1234f;
        final boolean near = Math.abs(f[0] - 1f) < 1e-3f && Math.abs(f[1] - 0.25f) < 1e-3f && Math.abs(f[2] - 0.25f) < 1e-3f && f[3] == 0f;
        final boolean far = Math.abs(f[4] - 3f) < 1e-3f && f[7] == 0f;
        final boolean miss = f[8] == -1f;
        final String values = String.format(Locale.ROOT, "ray0 t=%.3f bary=(%.3f, %.3f) prim=%.0f, ray1 t=%.3f, ray2 t=%.1f (miss), marker=%.0f", f[0], f[1], f[2], f[3], f[4], f[8], f[12]);
        return (ran && near && far && miss ? "PASS: " : "FAIL (want t=1, t=3, miss): ") + values;
    }

    private static byte[] resource(String path) throws IOException {
        try (InputStream in = VkRtSelfTest.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException(path + " is not in the jar");
            final ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
            final byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    static float[] trace(long dev, long tlasAddress, ByteBuffer spirv) {
        long pipeline = 0, results = 0, download = 0, cb = 0;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            pipeline = SDL_CreateGPUComputePipeline(dev, SDL_GPUComputePipelineCreateInfo.calloc(stack)
                .code(spirv).entrypoint(stack.ASCII("main")).format(SDL_GPU_SHADERFORMAT_SPIRV)
                .num_readwrite_storage_buffers(1).num_uniform_buffers(1)
                .threadcount_x(1).threadcount_y(1).threadcount_z(1));
            if (pipeline == 0) throw sdlFailure("SDL_CreateGPUComputePipeline");
            results = SDL_CreateGPUBuffer(dev, SDL_GPUBufferCreateInfo.calloc(stack).usage(SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE).size(64));
            download = SDL_CreateGPUTransferBuffer(dev, SDL_GPUTransferBufferCreateInfo.calloc(stack).usage(SDL_GPU_TRANSFERBUFFERUSAGE_DOWNLOAD).size(64));
            if (results == 0 || download == 0) throw sdlFailure("SDL buffer creation");

            cb = SDL_AcquireGPUCommandBuffer(dev);
            if (cb == 0) throw sdlFailure("SDL_AcquireGPUCommandBuffer");
            final SDL_GPUStorageBufferReadWriteBinding.Buffer binding = SDL_GPUStorageBufferReadWriteBinding.calloc(1, stack);
            binding.get(0).buffer(results).cycle(false);
            final long pass = SDL_BeginGPUComputePass(cb, null, binding);
            if (pass == 0) throw sdlFailure("SDL_BeginGPUComputePass");
            SDL_BindGPUComputePipeline(pass, pipeline);
            SDL_PushGPUComputeUniformData(cb, 0, stack.ints((int) tlasAddress, (int) (tlasAddress >>> 32), 0, 0));
            SDL_DispatchGPUCompute(pass, 1, 1, 1);
            SDL_EndGPUComputePass(pass);

            final long copy = SDL_BeginGPUCopyPass(cb);
            SDL_DownloadFromGPUBuffer(copy, SDL_GPUBufferRegion.calloc(stack).buffer(results).offset(0).size(64),
                SDL_GPUTransferBufferLocation.calloc(stack).transfer_buffer(download).offset(0));
            SDL_EndGPUCopyPass(copy);

            final long fence = Submits.submitAndAcquireFence(cb);
            cb = 0;
            if (fence == 0) throw sdlFailure("SDL_SubmitGPUCommandBufferAndAcquireFence");
            final boolean waited = SDL_WaitForGPUFences(dev, true, stack.pointers(fence));
            SDL_ReleaseGPUFence(dev, fence);
            if (!waited) throw sdlFailure("SDL_WaitForGPUFences");

            final long mapped = nSDL_MapGPUTransferBuffer(dev, download, false);
            if (mapped == 0) throw sdlFailure("SDL_MapGPUTransferBuffer");
            final float[] values = new float[16];
            memFloatBuffer(mapped, 16).get(values);
            SDL_UnmapGPUTransferBuffer(dev, download);
            return values;
        } finally {
            if (cb != 0) SDL_CancelGPUCommandBuffer(cb);
            if (download != 0) SDL_ReleaseGPUTransferBuffer(dev, download);
            if (results != 0) SDL_ReleaseGPUBuffer(dev, results);
            if (pipeline != 0) SDL_ReleaseGPUComputePipeline(dev, pipeline);
        }
    }

    private static IllegalStateException sdlFailure(String what) {
        return new IllegalStateException(what + " failed: " + SDLError.SDL_GetError());
    }

    private static final class Scene {
        private final VkRtContext ctx;
        private final VkDevice vk;
        private final long[] buffers = new long[8];
        private final long[] memories = new long[8];
        private int bufferCount;
        private long commandPool;
        private long blas;
        private long tlas;
        long blasSize;
        long tlasSize;

        Scene(VkRtContext ctx) {
            this.ctx = ctx;
            this.vk = ctx.device;
        }

        long build() {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final LongBuffer pPool = stack.mallocLong(1);
                check(vkCreateCommandPool(vk, VkCommandPoolCreateInfo.calloc(stack).sType$Default().queueFamilyIndex(ctx.queueFamily), null, pPool), "vkCreateCommandPool");
                commandPool = pPool.get(0);

                final VkPhysicalDeviceAccelerationStructurePropertiesKHR asProps = VkPhysicalDeviceAccelerationStructurePropertiesKHR.calloc(stack).sType$Default();
                vkGetPhysicalDeviceProperties2(ctx.physicalDevice, VkPhysicalDeviceProperties2.calloc(stack).sType$Default().pNext(asProps.address()));
                final int scratchAlign = Math.max(1, asProps.minAccelerationStructureScratchOffsetAlignment());

                final int inputUsage = VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT | VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR;
                final int hostVisible = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
                final PointerBuffer pMap = stack.mallocPointer(1);

                final int vertices = createBuffer(36, inputUsage, hostVisible);
                check(vkMapMemory(vk, memories[vertices], 0, 36, 0, pMap), "vkMapMemory");
                memFloatBuffer(pMap.get(0), 9).put(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 });
                vkUnmapMemory(vk, memories[vertices]);

                final VkAccelerationStructureGeometryKHR.Buffer triangles = VkAccelerationStructureGeometryKHR.calloc(1, stack);
                triangles.get(0).sType$Default().geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR).flags(VK_GEOMETRY_OPAQUE_BIT_KHR);
                final VkAccelerationStructureGeometryTrianglesDataKHR data = triangles.get(0).geometry().triangles();
                data.sType$Default().vertexFormat(VK_FORMAT_R32G32B32_SFLOAT).vertexStride(12).maxVertex(2).indexType(VK_INDEX_TYPE_NONE_KHR);
                data.vertexData().deviceAddress(address(vertices));
                blas = buildStructure(stack, VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR, triangles, scratchAlign);

                final int instanceBytes = VkAccelerationStructureInstanceKHR.SIZEOF;
                final int instance = createBuffer(instanceBytes, inputUsage, hostVisible);
                check(vkMapMemory(vk, memories[instance], 0, instanceBytes, 0, pMap), "vkMapMemory");
                memSet(pMap.get(0), 0, instanceBytes);
                final VkAccelerationStructureInstanceKHR entry = VkAccelerationStructureInstanceKHR.create(pMap.get(0));
                entry.transform().matrix(0, 1f).matrix(5, 1f).matrix(10, 1f);
                entry.instanceCustomIndex(0).mask(0xFF).instanceShaderBindingTableRecordOffset(0)
                    .flags(VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR).accelerationStructureReference(structureAddress(stack, blas));
                vkUnmapMemory(vk, memories[instance]);

                final VkAccelerationStructureGeometryKHR.Buffer instances = VkAccelerationStructureGeometryKHR.calloc(1, stack);
                instances.get(0).sType$Default().geometryType(VK_GEOMETRY_TYPE_INSTANCES_KHR).flags(VK_GEOMETRY_OPAQUE_BIT_KHR);
                final VkAccelerationStructureGeometryInstancesDataKHR instanceData = instances.get(0).geometry().instances();
                instanceData.sType$Default().arrayOfPointers(false);
                instanceData.data().deviceAddress(address(instance));
                tlas = buildStructure(stack, VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR, instances, scratchAlign);
                return structureAddress(stack, tlas);
            }
        }

        private long buildStructure(MemoryStack stack, int type, VkAccelerationStructureGeometryKHR.Buffer geometry, int scratchAlign) {
            final VkAccelerationStructureBuildGeometryInfoKHR.Buffer info = VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack);
            info.get(0).sType$Default().type(type).flags(VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR)
                .mode(VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR).pGeometries(geometry).geometryCount(1);

            final VkAccelerationStructureBuildSizesInfoKHR sizes = VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
            vkGetAccelerationStructureBuildSizesKHR(vk, VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, info.get(0), stack.ints(1), sizes);
            if (type == VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR) blasSize = sizes.accelerationStructureSize();
            else tlasSize = sizes.accelerationStructureSize();

            final int storage = createBuffer(sizes.accelerationStructureSize(),
                VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR | VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            final LongBuffer pStructure = stack.mallocLong(1);
            check(vkCreateAccelerationStructureKHR(vk, VkAccelerationStructureCreateInfoKHR.calloc(stack).sType$Default()
                .buffer(buffers[storage]).size(sizes.accelerationStructureSize()).type(type), null, pStructure), "vkCreateAccelerationStructureKHR");
            final long structure = pStructure.get(0);
            if (type == VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR) blas = structure;
            else tlas = structure;

            final int scratch = createBuffer(sizes.buildScratchSize() + scratchAlign,
                VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
            info.get(0).dstAccelerationStructure(structure);
            info.get(0).scratchData().deviceAddress((address(scratch) + scratchAlign - 1) / scratchAlign * scratchAlign);

            final VkAccelerationStructureBuildRangeInfoKHR.Buffer range = VkAccelerationStructureBuildRangeInfoKHR.calloc(1, stack);
            range.get(0).primitiveCount(1);

            final PointerBuffer pCommands = stack.mallocPointer(1);
            check(vkAllocateCommandBuffers(vk, VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                .commandPool(commandPool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1), pCommands), "vkAllocateCommandBuffers");
            final VkCommandBuffer commands = new VkCommandBuffer(pCommands.get(0), vk);
            check(vkBeginCommandBuffer(commands, VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
            vkCmdBuildAccelerationStructuresKHR(commands, info, stack.pointers(range.address()));
            VkRtContext.barrier(commands, stack);
            check(vkEndCommandBuffer(commands), "vkEndCommandBuffer");

            final LongBuffer pFence = stack.mallocLong(1);
            check(vkCreateFence(vk, VkFenceCreateInfo.calloc(stack).sType$Default(), null, pFence), "vkCreateFence");
            try {
                check(ctx.submit(VkSubmitInfo.calloc(stack).sType$Default().pCommandBuffers(pCommands), pFence.get(0)), "vkQueueSubmit");
                check(vkWaitForFences(vk, pFence, true, BUILD_TIMEOUT_NANOS), "vkWaitForFences");
            } finally {
                vkDestroyFence(vk, pFence.get(0), null);
            }
            vkFreeCommandBuffers(vk, commandPool, pCommands);
            return structure;
        }

        private long structureAddress(MemoryStack stack, long structure) {
            return vkGetAccelerationStructureDeviceAddressKHR(vk, VkAccelerationStructureDeviceAddressInfoKHR.calloc(stack).sType$Default().accelerationStructure(structure));
        }

        private long address(int buffer) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                return vkGetBufferDeviceAddress(vk, VkBufferDeviceAddressInfo.calloc(stack).sType$Default().buffer(buffers[buffer]));
            }
        }

        private int createBuffer(long size, int usage, int memoryFlags) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final LongBuffer pBuffer = stack.mallocLong(1);
                check(vkCreateBuffer(vk, VkBufferCreateInfo.calloc(stack).sType$Default().size(size).usage(usage).sharingMode(VK_SHARING_MODE_EXCLUSIVE), null, pBuffer), "vkCreateBuffer");
                final int index = bufferCount++;
                buffers[index] = pBuffer.get(0);

                final VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
                vkGetBufferMemoryRequirements(vk, buffers[index], requirements);
                final VkPhysicalDeviceMemoryProperties memory = VkPhysicalDeviceMemoryProperties.calloc(stack);
                vkGetPhysicalDeviceMemoryProperties(ctx.physicalDevice, memory);
                int type = -1;
                for (int i = 0; i < memory.memoryTypeCount() && type < 0; i++) {
                    if ((requirements.memoryTypeBits() & (1 << i)) != 0 && (memory.memoryTypes(i).propertyFlags() & memoryFlags) == memoryFlags) type = i;
                }
                if (type < 0) throw new IllegalStateException("no Vulkan memory type for flags 0x" + Integer.toHexString(memoryFlags));

                final VkMemoryAllocateFlagsInfo flags = VkMemoryAllocateFlagsInfo.calloc(stack).sType$Default().flags(VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT);
                final LongBuffer pMemory = stack.mallocLong(1);
                check(vkAllocateMemory(vk, VkMemoryAllocateInfo.calloc(stack).sType$Default().allocationSize(requirements.size()).memoryTypeIndex(type).pNext(flags.address()), null, pMemory), "vkAllocateMemory");
                memories[index] = pMemory.get(0);
                check(vkBindBufferMemory(vk, buffers[index], memories[index], 0), "vkBindBufferMemory");
                return index;
            }
        }

        void destroy() {
            if (tlas != 0) vkDestroyAccelerationStructureKHR(vk, tlas, null);
            if (blas != 0) vkDestroyAccelerationStructureKHR(vk, blas, null);
            for (int i = 0; i < bufferCount; i++) {
                if (buffers[i] != 0) vkDestroyBuffer(vk, buffers[i], null);
                if (memories[i] != 0) vkFreeMemory(vk, memories[i], null);
            }
            if (commandPool != 0) vkDestroyCommandPool(vk, commandPool, null);
            tlas = blas = commandPool = 0;
            bufferCount = 0;
        }

        private static void check(int result, String what) {
            if (result != VK_SUCCESS) throw new IllegalStateException(what + " returned " + result);
        }
    }
}
