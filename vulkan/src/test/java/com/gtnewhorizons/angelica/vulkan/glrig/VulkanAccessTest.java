package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequest.Feature;
import com.gtnewhorizons.angelica.glsm.backend.DeviceRequests;
import com.gtnewhorizons.angelica.glsm.backend.NativeAccess;
import com.gtnewhorizons.angelica.glsm.suite.Draw;
import com.gtnewhorizons.angelica.glsm.suite.GlSuite;
import com.gtnewhorizons.angelica.glsm.suite.Tex;
import com.gtnewhorizons.angelica.vulkan.device.Vk;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.*;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.suite.Programs.location;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.vulkan.KHRAccelerationStructure.*;
import static org.lwjgl.vulkan.VK10.*;

@Tag("vk-gl-rig-access")
@ExtendWith({VulkanAccessTest.Requests.class, GlRigFrameExtension.class})
class VulkanAccessTest extends GlSuite {

    private static final DeviceRequest PLAIN = new DeviceRequest("plain");
    private static final DeviceRequest RAYS = new DeviceRequest("rays");
    private static final List<String> AT_SHUTDOWN = new ArrayList<>();

    static final class Requests implements BeforeAllCallback {
        @Override
        public void beforeAll(ExtensionContext context) {
            RAYS.extensions.addAll(List.of("VK_KHR_acceleration_structure", "VK_KHR_ray_query", "VK_KHR_deferred_host_operations"));
            RAYS.features.add(new Feature(VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR, VkPhysicalDeviceAccelerationStructureFeaturesKHR.SIZEOF, VkPhysicalDeviceAccelerationStructureFeaturesKHR.ACCELERATIONSTRUCTURE));
            RAYS.features.add(new Feature(KHRRayQuery.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR, VkPhysicalDeviceRayQueryFeaturesKHR.SIZEOF, VkPhysicalDeviceRayQueryFeaturesKHR.RAYQUERY));
            RAYS.features.add(new Feature(VK12.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, VkPhysicalDeviceVulkan12Features.SIZEOF, VkPhysicalDeviceVulkan12Features.BUFFERDEVICEADDRESS));
            RAYS.features.add(new Feature(VK11.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, VkPhysicalDeviceFeatures2.SIZEOF, VkPhysicalDeviceFeatures2.FEATURES + VkPhysicalDeviceFeatures.SHADERINT64));
            RAYS.shaderCapabilities.add(4472);
            RAYS.shaderCapabilities.add(5347);
            DeviceRequests.submit(PLAIN);
            DeviceRequests.submit(RAYS);
        }
    }

    @AfterAll
    static void whatWaitsRunsBeforeTheShutdownTasks() {
        GlRig.close();
        assertEquals(AT_SHUTDOWN.isEmpty() ? List.of() : List.of("registered", "finished", "shutdown"), AT_SHUTDOWN);
    }

    @Test
    void whenFinishedWaitsForTheGpuAndRunsOnTheRenderThread() {
        final NativeAccess access = PLAIN.access;
        assertNotNull(access, PLAIN.problem);
        final List<Thread> ran = new ArrayList<>();
        SyncRig.longCopies(buf);
        access.whenFinished(() -> ran.add(Thread.currentThread()));
        GlRig.nextFrame();
        assertEquals(List.of(), ran, "the GPU is not done");
        GlRig.settle();
        GlRig.nextFrame();
        assertEquals(List.of(Thread.currentThread()), ran);
        AT_SHUTDOWN.add("registered");
        access.beforeShutdown(() -> AT_SHUTDOWN.add("shutdown"));
        SyncRig.longCopies(buf);
        access.whenFinished(() -> AT_SHUTDOWN.add("finished"));
    }

    @Test
    void raysHitWhatAModBuiltAndGlDrawsAsBefore() throws InterruptedException {
        final String problem = RAYS.problem;
        assumeTrue(problem == null || !problem.startsWith("The graphics driver has no VK_KHR_"), problem);
        assertNull(problem);
        final NativeAccess access = RAYS.access;
        final Draw.Target target = draw.target();
        final int white = programs.link(Draw.POSITION_VS, Draw.WHITE_FS);
        draw.array(2, -1f, -1f, 1f, -1f, -1f, 1f);
        GLSMPrograms.glUseProgram(white);
        final Runnable triangle = () -> {
            Tex.clear(0f, 0f, 0f, 0f);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        };
        triangle.run();
        final int[] before = target.read();
        try (Scene scene = new Scene(access.queueFamily())) {
            Worker.run("builds", scene::record);
            triangle.run();
            access.record(commands -> vkCmdExecuteCommands(new VkCommandBuffer(commands, scene.vk), scene.commands));
            triangle.run();
            assertArrayEquals(before, target.read());

            final int program = programs.link(Draw.COVER_VS, """
                #extension GL_EXT_ray_query : require
                #extension GL_ARB_gpu_shader_int64 : require
                uniform ivec2 tlas;
                uniform sampler2D aSampler;
                out vec4 color;
                void main() {
                    int i = int(gl_FragCoord.x);
                    rayQueryEXT rq;
                    rayQueryInitializeEXT(rq, accelerationStructureEXT(packUint2x32(uvec2(tlas)) + uint64_t(textureSize(aSampler, 0).x & 0)), gl_RayFlagsOpaqueEXT, 0xFFu, vec3(i == 2 ? 2.0 : 0.25, 0.25, i == 1 ? -3.0 : -1.0), 0.0, vec3(0.0, 0.0, 1.0), 10.0);
                    while (rayQueryProceedEXT(rq)) {}
                    bool hit = rayQueryGetIntersectionTypeEXT(rq, true) != gl_RayQueryCommittedIntersectionNoneEXT;
                    color = vec4(hit ? rayQueryGetIntersectionTEXT(rq, true) : -1.0);
                }
                """);
            draw.target(GL30.GL_RGBA32F, 3, 1);
            GLSMPrograms.glUseProgram(program);
            GLSMPrograms.glUniform2i(location(program, "tlas"), (int) scene.address, (int) (scene.address >>> 32));
            draw.cover(program);
            final float[] t = Tex.readFloats(0, 0, 3, 1);
            assertArrayEquals(new float[] {1f, 3f, -1f}, new float[] {t[0], t[4], t[8]}, 1e-3f);
            GlRig.settle();
        }
    }

    private static final class Scene implements AutoCloseable {
        private static final int INSTANCE = 256, PART = 256 << 10, BLAS = PART, TLAS = 2 * PART, SCRATCH = 3 * PART, BYTES = 5 * PART;

        private final VulkanDevice device = GlRig.device();
        final VkDevice vk = device.handle();
        private final int family;
        private long buffer, allocation, pool, blas, tlas;
        long address;
        VkCommandBuffer commands;

        Scene(int family) {
            this.family = family;
        }

        void record() {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final LongBuffer handle = stack.mallocLong(1);
                final PointerBuffer pointer = stack.mallocPointer(1);
                final VkBufferCreateInfo info = VkBufferCreateInfo.calloc(stack).sType$Default().size(BYTES).usage(VK12.VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT
                    | VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR | VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR);
                Vk.check(vkCreateBuffer(vk, info, null, handle), "vkCreateBuffer");
                buffer = handle.get(0);
                final VkMemoryRequirements needs = VkMemoryRequirements.calloc(stack);
                vkGetBufferMemoryRequirements(vk, buffer, needs);
                final VmaAllocationCreateInfo how = VmaAllocationCreateInfo.calloc(stack).requiredFlags(VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT).flags(Vma.VMA_ALLOCATION_CREATE_MAPPED_BIT);
                final VkMemoryAllocateFlagsInfo flags = VkMemoryAllocateFlagsInfo.calloc(stack).sType$Default().flags(VK12.VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT);
                final VmaAllocationInfo allocated = VmaAllocationInfo.calloc(stack);
                Vk.check(Vma.vmaAllocateDedicatedMemory(device.allocator(), needs, how, flags.address(), pointer, allocated), "vmaAllocateDedicatedMemory");
                allocation = pointer.get(0);
                Vk.check(Vma.vmaBindBufferMemory(device.allocator(), allocation, buffer), "vmaBindBufferMemory");
                final long mapped = allocated.pMappedData();
                final long base = VK12.vkGetBufferDeviceAddress(vk, VkBufferDeviceAddressInfo.calloc(stack).sType$Default().buffer(buffer));

                Vk.check(vkCreateCommandPool(vk, VkCommandPoolCreateInfo.calloc(stack).sType$Default().queueFamilyIndex(family), null, handle), "vkCreateCommandPool");
                pool = handle.get(0);
                Vk.check(vkAllocateCommandBuffers(vk, VkCommandBufferAllocateInfo.calloc(stack).sType$Default().commandPool(pool).level(VK_COMMAND_BUFFER_LEVEL_SECONDARY).commandBufferCount(1), pointer), "vkAllocateCommandBuffers");
                commands = new VkCommandBuffer(pointer.get(0), vk);
                Vk.check(vkBeginCommandBuffer(commands, VkCommandBufferBeginInfo.calloc(stack).sType$Default().pInheritanceInfo(VkCommandBufferInheritanceInfo.calloc(stack).sType$Default())), "vkBeginCommandBuffer");
                MemoryUtil.memSet(mapped, 0, BYTES);
                MemoryUtil.memFloatBuffer(mapped, 9).put(new float[] {0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f});

                final VkAccelerationStructureGeometryKHR.Buffer geometry = VkAccelerationStructureGeometryKHR.calloc(1, stack).sType$Default().geometryType(VK_GEOMETRY_TYPE_TRIANGLES_KHR);
                geometry.geometry().triangles().sType$Default().vertexFormat(VK_FORMAT_R32G32B32_SFLOAT).vertexStride(12L).maxVertex(2).indexType(VK_INDEX_TYPE_NONE_KHR).vertexData().deviceAddress(base);
                blas = build(stack, VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR, geometry, BLAS, base + SCRATCH);
                vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR, VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR, 0,
                    VkMemoryBarrier.calloc(1, stack).sType$Default().srcAccessMask(VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR).dstAccessMask(VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR), null, null);

                final VkAccelerationStructureInstanceKHR instance = VkAccelerationStructureInstanceKHR.create(mapped + INSTANCE).mask(0xFF).accelerationStructureReference(addressOf(stack, blas));
                instance.transform().matrix(0, 1f).matrix(5, 1f).matrix(10, 1f);
                final VkAccelerationStructureGeometryKHR.Buffer instances = VkAccelerationStructureGeometryKHR.calloc(1, stack).sType$Default().geometryType(VK_GEOMETRY_TYPE_INSTANCES_KHR);
                instances.geometry().instances().sType$Default().data().deviceAddress(base + INSTANCE);
                tlas = build(stack, VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR, instances, TLAS, base + SCRATCH + PART);
                address = addressOf(stack, tlas);
                Vk.check(vkEndCommandBuffer(commands), "vkEndCommandBuffer");
            }
        }

        private long build(MemoryStack stack, int type, VkAccelerationStructureGeometryKHR.Buffer geometry, int offset, long scratch) {
            final VkAccelerationStructureBuildGeometryInfoKHR.Buffer info = VkAccelerationStructureBuildGeometryInfoKHR.calloc(1, stack).sType$Default().type(type).pGeometries(geometry).geometryCount(1);
            final VkAccelerationStructureBuildSizesInfoKHR sizes = VkAccelerationStructureBuildSizesInfoKHR.calloc(stack).sType$Default();
            vkGetAccelerationStructureBuildSizesKHR(vk, VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, info.get(0), stack.ints(1), sizes);
            assertTrue(sizes.accelerationStructureSize() <= PART && sizes.buildScratchSize() <= PART, "the buffer is laid out too small");
            final LongBuffer handle = stack.mallocLong(1);
            Vk.check(vkCreateAccelerationStructureKHR(vk, VkAccelerationStructureCreateInfoKHR.calloc(stack).sType$Default().buffer(buffer).offset(offset).size(sizes.accelerationStructureSize()).type(type), null, handle), "vkCreateAccelerationStructureKHR");
            info.dstAccelerationStructure(handle.get(0)).scratchData().deviceAddress(scratch);
            vkCmdBuildAccelerationStructuresKHR(commands, info, stack.pointers(VkAccelerationStructureBuildRangeInfoKHR.calloc(1, stack).primitiveCount(1)));
            return handle.get(0);
        }

        private long addressOf(MemoryStack stack, long structure) {
            return vkGetAccelerationStructureDeviceAddressKHR(vk, VkAccelerationStructureDeviceAddressInfoKHR.calloc(stack).sType$Default().accelerationStructure(structure));
        }

        @Override
        public void close() {
            vkDestroyAccelerationStructureKHR(vk, tlas, null);
            vkDestroyAccelerationStructureKHR(vk, blas, null);
            vkDestroyCommandPool(vk, pool, null);
            Vma.vmaDestroyBuffer(device.allocator(), buffer, allocation);
        }
    }
}
