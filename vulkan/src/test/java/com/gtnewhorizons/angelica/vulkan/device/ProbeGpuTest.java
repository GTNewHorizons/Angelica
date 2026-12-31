package com.gtnewhorizons.angelica.vulkan.device;

import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.rig.VkRig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.vulkan.VK10;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("vk-rig")
class ProbeGpuTest {

    @RegisterExtension
    final VkRig rig = new VkRig();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void synchronizationValidationReportsAHazard(boolean acrossSubmits) {
        VkRig.requireValidation();
        final VkRig.Buf buffer = rig.buffer(256);
        final Recorder r = rig.recorder();
        assertTrue(r.uses().write(buffer));
        VK10.vkCmdFillBuffer(r.commands().outsideRendering(), buffer.handle(), 0L, VK10.VK_WHOLE_SIZE, 1);
        if (acrossSubmits) rig.recorders().flush(r, "first write");
        VkRig.assertNoErrors();
        assertTrue(r.uses().write(buffer));
        VK10.vkCmdFillBuffer(r.commands().outsideRendering(), buffer.handle(), 0L, VK10.VK_WHOLE_SIZE, 2);
        rig.recorders().finish();
        final List<String> errors = VkRig.drainErrors();
        assertFalse(errors.isEmpty(), "synchronization validation is off");
        assertEquals(List.of(), errors.stream().filter(message -> !message.matches("(?s).*WRITE.AFTER.WRITE.*")).toList());
    }
}
