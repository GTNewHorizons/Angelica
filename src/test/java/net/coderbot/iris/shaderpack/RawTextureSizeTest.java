package net.coderbot.iris.shaderpack;

import com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelFormat;
import com.gtnewhorizons.angelica.glsm.texture.PixelType;
import com.gtnewhorizons.angelica.glsm.texture.TextureType;
import net.coderbot.iris.gl.texture.TextureDefinition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RawTextureSizeTest {
    @ParameterizedTest
    @CsvSource({
        "TEXTURE_1D, 5, 0, 0, HALF_FLOAT, 30",
        "TEXTURE_3D, 2, 3, 4, HALF_FLOAT, 144",
        "TEXTURE_2D, 5, 3, 0, UNSIGNED_INT_10F_11F_11F_REV, 60",
    })
    void acceptsTheExactSizeAndRejectsOneByteLess(TextureType target, int sizeX, int sizeY, int sizeZ, String pixelType, int needed) {
        final TextureDefinition.RawDefinition definition = new TextureDefinition.RawDefinition("lut.dat", target, InternalTextureFormat.RGB16F, sizeX, sizeY, sizeZ, PixelFormat.RGB, PixelType.fromString(pixelType).orElseThrow());

        assertDoesNotThrow(() -> ShaderPack.requireRawTextureSize(definition, needed));
        final String message = assertThrows(IOException.class, () -> ShaderPack.requireRawTextureSize(definition, needed - 1)).getMessage();
        assertTrue(message.contains("lut.dat") && message.contains(String.valueOf(needed)) && message.contains(String.valueOf(needed - 1)), message);
    }
}
