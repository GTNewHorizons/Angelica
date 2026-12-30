package com.gtnewhorizons.angelica.vulkan.resource;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL30;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TexelFormatsTest {

    private static final int UNIFORM = VK10.VK_FORMAT_FEATURE_UNIFORM_TEXEL_BUFFER_BIT;
    private static final int STORAGE = VK10.VK_FORMAT_FEATURE_STORAGE_TEXEL_BUFFER_BIT;

    @ParameterizedTest(name = "views with one usage: {0}, uniform {1}, storage {2}")
    @CsvSource({"true, true, false, true, false", "false, true, false, false, false", "true, false, true, false, true",
        "false, false, true, false, false", "false, true, true, true, true"})
    void aFormatWithOneFeatureNeedsViewsWithOneUsage(boolean oneUsage, boolean uniform, boolean storage, boolean sampled, boolean stored) {
        final int features = (uniform ? UNIFORM : 0) | (storage ? STORAGE : 0);
        final TexelFormats.Texel texel = new TexelFormats(new FormatTable(_ -> 0), oneUsage, _ -> features).buffer(GL30.GL_RGB32F);
        assertEquals(sampled, texel.sampled(), "sampled");
        assertEquals(stored, texel.storage(), "storage");
    }
}
