package net.coderbot.iris.screenshot;

import net.coderbot.iris.Iris;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Iterator;

public final class ShaderSettingsScreenshots {
    private ShaderSettingsScreenshots() {
    }

    @Nullable
    public static String readEmbeddableText() {
        final String packName = Iris.getCurrentPackName();
        if (packName == null) {
            return null;
        }
        try {
            final String text = new String(Files.readAllBytes(Iris.getShaderpacksDirectory().resolve(packName + ".txt")), StandardCharsets.ISO_8859_1);
            return text.isBlank() ? null : text;
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | RuntimeException e) {
            Iris.logger.warn("Could not read shader settings for " + packName + " to embed in the screenshot", e);
            return null;
        }
    }

    public static boolean embed(BufferedImage image, String text) {
        final byte[] compressed = SteganographyCodec.compress(text);
        final long requiredBits = SteganographyCodec.requiredBits(compressed);
        final int width = image.getWidth();
        if (requiredBits > (long) width * image.getHeight()) {
            return false;
        }
        final int bits = (int) requiredBits;
        final int[] pixels = new int[bits];
        final byte[] channel = new byte[bits];
        for (int i = 0; i < bits; i++) {
            pixels[i] = image.getRGB(i % width, i / width);
            channel[i] = (byte) pixels[i];
        }
        SteganographyCodec.encode(channel, compressed);
        for (int i = 0; i < bits; i++) {
            image.setRGB(i % width, i / width, (pixels[i] & ~0xFF) | (channel[i] & 0xFF));
        }
        return true;
    }

    @Nullable
    public static String decode(Path png) {
        try (ImageInputStream in = ImageIO.createImageInputStream(png.toFile())) {
            if (in == null) {
                return null;
            }
            final Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return null;
            }
            final ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                final int width = reader.getWidth(0);
                final int height = reader.getHeight(0);
                final byte[] header = readBlueChannel(reader, width, ceilDiv(SteganographyCodec.TEXT_START_BIT, width));
                final long total = SteganographyCodec.requiredBitsFromHeader(header);
                if (total < 0 || total > (long) width * height) {
                    return null;
                }
                return SteganographyCodec.decode(readBlueChannel(reader, width, ceilDiv(total, width)));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            Iris.logger.debug("Could not decode embedded settings from " + png, e);
            return null;
        }
    }

    private static int ceilDiv(long bits, int width) {
        return (int) ((bits + width - 1) / width);
    }

    private static byte[] readBlueChannel(ImageReader reader, int width, int rows) throws IOException {
        final ImageReadParam param = reader.getDefaultReadParam();
        param.setSourceRegion(new Rectangle(0, 0, width, Math.min(rows, reader.getHeight(0))));
        final BufferedImage image = reader.read(0, param);
        final int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        final byte[] channel = new byte[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            channel[i] = (byte) pixels[i];
        }
        return channel;
    }
}
