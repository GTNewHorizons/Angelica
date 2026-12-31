package com.gtnewhorizons.angelica.gpu.texture;

import com.gtnewhorizons.angelica.glsm.GLTypes;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.lang.reflect.Field;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TexelLayoutTest {

    private static final Pattern SIZED = Pattern.compile("GL_(S?)(R|RG|RGB|RGBA)(8|16|32)(F|I|UI|_SNORM)?(_ALPHA8)?");

    private static int kind(String suffix) {
        if (suffix == null) return PixelCodec.K_UNORM;
        return switch (suffix) {
            case "F" -> PixelCodec.K_FLOAT;
            case "I" -> PixelCodec.K_SINT;
            case "UI" -> PixelCodec.K_UINT;
            default -> PixelCodec.K_SNORM;
        };
    }

    @Test
    void theNameOfASizedFormatTellsItsLayout() throws IllegalAccessException {
        int rows = 0;
        for (Class<?> gl : new Class<?>[] {GL11.class, GL21.class, GL30.class, GL31.class}) {
            for (Field f : gl.getDeclaredFields()) {
                final Matcher m = SIZED.matcher(f.getName());
                if (!m.matches()) continue;
                final TexelLayout layout = TexelLayout.ofSized(f.getInt(null));
                final int bits = Integer.parseInt(m.group(3));
                final int channels = m.group(5) != null ? 4 : m.group(2).length();
                final int kind = kind(m.group(4));
                assertEquals(List.of(kind, bits * channels / 8, bits, channels, bits * channels / 8),
                    List.of(layout.kind(), layout.texelBytes(), layout.bits(channels - 1), GLTypes.formatComponents(layout.glFormat()), GLTypes.pixelBytes(layout.glFormat(), layout.glType())), f.getName());
                final boolean buffer = m.group(1).isEmpty() && kind != PixelCodec.K_SNORM && (channels != 3 || bits == 32);
                assertEquals(buffer ? layout : null, TexelLayout.ofTexelBuffer(f.getInt(null)), f.getName());
                rows++;
            }
        }
        assertTrue(rows >= 50, "only " + rows + " formats");
        assertNull(TexelLayout.ofSized(GL11.GL_RGBA));
    }
}
