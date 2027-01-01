package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Attribute;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.ImageType;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Kind;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Resource;
import com.gtnewhorizons.angelica.vulkan.shader.StageLayout.Varying;
import it.unimi.dsi.fastutil.ints.IntList;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VulkanStageStoreTest {

    private static final ImageType IMAGE = new ImageType(Spv.SpvDim2D, true, false, true, Spvc.SPVC_BASETYPE_UINT32, Spv.SpvImageFormatR32ui);

    private static final StageLayout LAYOUT = new StageLayout(ShaderType.GEOMETRY, List.of(
        new Resource(7, Kind.STORAGE_IMAGE, "img", 1, 3, 0, 0, IMAGE, 2, true, false, true),
        new Resource(9, Kind.UNIFORM_BLOCK, "Block", 0, 1, 64, -5, null, StageLayout.NO_BINDING, false, true, false)),
        List.of(new Varying("in", true, 1, 0, true, false, 7, 0L)), List.of(new Varying("out", false, 0, 1, false, true, 0, 1L << 40)), Map.of("u", 3, "v", 9), List.of(new Attribute("offsets", Spvc.SPVC_BASETYPE_FP32, 2, 1, 3, true)), Set.of("read"),
        EnumSet.of(DeviceFeature.GEOMETRY_SHADER, DeviceFeature.SHADER_CLIP_DISTANCE), IntList.of(54, 4472), StageLayout.WRITES_POINT_SIZE, 1L << 40 | 1L);

    @ParameterizedTest
    @MethodSource("layouts")
    void aLayoutRoundTrips(StageLayout layout) throws IOException {
        final VulkanStageStore store = new VulkanStageStore(VulkanBindingPolicy.transformOptions(TestCaps.without()));
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        store.writeBindings(new DataOutputStream(bytes), layout);
        final StageLayout read = store.readBindings(ByteBuffer.wrap(bytes.toByteArray()));
        assertEquals(layout, read);
        assertEquals(List.of(DeviceFeature.values()).stream().filter(layout.features()::contains).toList(), List.copyOf(read.features()));
    }

    static List<StageLayout> layouts() {
        return List.of(LAYOUT, StageLayout.EMPTY);
    }
}
