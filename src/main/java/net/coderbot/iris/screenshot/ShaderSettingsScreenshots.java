package net.coderbot.iris.screenshot;

import net.coderbot.iris.Iris;
import net.coderbot.iris.shaderpack.option.OptionSet;
import org.jetbrains.annotations.Nullable;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Locale;
import java.util.Properties;

public final class ShaderSettingsScreenshots {
    public static final String FAILED_IMPORT_KEY = "options.iris.shaderPackOptions.failedImport";

    private ShaderSettingsScreenshots() {
    }

    @Nullable
    public static Properties readImport(Path file, @Nullable String embedded, @Nullable OptionSet options) {
        if (options == null) {
            return null;
        }
        if (embedded == null && isPng(file)) {
            return null;
        }
        try (InputStream in = embedded != null
            ? new ByteArrayInputStream(embedded.getBytes(StandardCharsets.ISO_8859_1))
            : Files.newInputStream(file)) {
            final Properties properties = new Properties();
            properties.load(in);
            return matches(properties, options) ? properties : null;
        } catch (IOException | RuntimeException e) {
            Iris.logger.error("Error importing shader settings file \"" + file + "\"", e);
            return null;
        }
    }

    @Nullable
    public static String decodeEmbedded(Path file) {
        return isPng(file) ? decode(file) : null;
    }

    private static boolean isPng(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png");
    }

    private static boolean matches(Properties properties, OptionSet options) {
        for (final String key : properties.stringPropertyNames()) {
            if (options.getStringOptions().containsKey(key) || options.getBooleanOptions().containsKey(key)) {
                return true;
            }
        }
        return false;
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
