package net.coderbot.iris.screenshot;

import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.coderbot.iris.shaderpack.option.BooleanOption;
import net.coderbot.iris.shaderpack.option.OptionLocation;
import net.coderbot.iris.shaderpack.option.OptionSet;
import net.coderbot.iris.shaderpack.option.OptionType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.Arrays;
import java.util.Properties;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SteganographyCodecTest {
    private static final String SETTINGS_TEXT = "# Euphoria Patches settings\nSHADOW_QUALITY=2\nCLOUD_STYLE=3\nWAVING_LEAVES=true\n"
            + "sliders: 0.25 0.5 0.75 1.0 \u00e9\u00e8\u20ac \u65e5\u672c\u8a9e";

    private static byte[] encoded(byte[] channel, String text) {
        SteganographyCodec.encode(channel, SteganographyCodec.compress(text));
        return channel;
    }

    private static OptionSet packOptions() {
        final OptionSet.Builder builder = OptionSet.builder();
        builder.addBooleanOption(new OptionLocation(AbsolutePackPath.fromAbsolutePath("/final.fsh"), 0), new BooleanOption(OptionType.DEFINE, "WAVING_LEAVES", null, true));
        return builder.build();
    }

    private static int requiredBits(String text) {
        return (int) SteganographyCodec.requiredBits(SteganographyCodec.compress(text));
    }

    private static byte[] noise(int length) {
        byte[] data = new byte[length];
        new Random(67).nextBytes(data);
        return data;
    }

    @Test
    void bytesAfterThePayloadAreLeftAlone() {
        byte[] original = noise(5000);
        byte[] channel = original.clone();
        long used = requiredBits(SETTINGS_TEXT);

        encoded(channel, SETTINGS_TEXT);

        for (int i = (int) used; i < channel.length; i++) {
            assertEquals(original[i], channel[i], "byte after the payload changed at index " + i);
        }
    }

    @Test
    void decodeFindsNothingInAnImageThatWasNeverTagged() {
        assertNull(SteganographyCodec.decode(noise(5000)));
        assertNull(SteganographyCodec.decode(new byte[5000]));
        byte[] allOnes = new byte[5000];
        Arrays.fill(allOnes, (byte) 0xFF);
        assertNull(SteganographyCodec.decode(allOnes));
    }

    @Test
    void decodeRejectsTruncatedData() {
        byte[] channel = noise(5000);
        encoded(channel, SETTINGS_TEXT);
        int required = requiredBits(SETTINGS_TEXT);

        assertNull(SteganographyCodec.decode(Arrays.copyOf(channel, required - 8)));
    }

    @Test
    void requiredBitsFromHeaderRejectsAnOversizedLength() {
        byte[] channel = encoded(noise(5000), SETTINGS_TEXT);
        int oversized = SteganographyCodec.MAX_TEXT_BYTES + 1;
        for (int i = 0; i < 32; i++) {
            int bit = (oversized >>> (31 - i)) & 1;
            channel[64 + i] = (byte) ((channel[64 + i] & 0xFE) | bit);
        }

        assertEquals(-1, SteganographyCodec.requiredBitsFromHeader(channel));
    }

    @Test
    void decodeRejectsCorruptedPayload() {
        byte[] channel = noise(5000);
        encoded(channel, SETTINGS_TEXT);
        channel[120] ^= 1;

        assertNull(SteganographyCodec.decode(channel));
    }

    @ParameterizedTest
    @CsvSource({ "1048576, true", "1048577, false" })
    void decodeBoundsTheInflatedTextSize(int textBytes, boolean roundTrips) {
        String text = "a".repeat(textBytes);
        byte[] channel = encoded(noise(requiredBits(text)), text);

        if (roundTrips) {
            assertEquals(text, SteganographyCodec.decode(channel));
        } else {
            assertNull(SteganographyCodec.decode(channel));
        }
    }

    @Test
    void pngRoundTripChangesOnlyBlueLowBits(@TempDir Path dir) throws IOException {
        BufferedImage image = new BufferedImage(64, 2048, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 2048; y++) {
            for (int x = 0; x < 64; x++) {
                image.setRGB(x, y, ((x * 4) << 16) | ((y * 4) << 8) | ((x * 7 + y * 13) & 0xFF));
            }
        }
        int[] original = image.getRGB(0, 0, 64, 2048, null, 0, 64);

        assertTrue(ShaderSettingsScreenshots.embed(image, SETTINGS_TEXT));
        Path png = dir.resolve("shot.png");
        assertTrue(ImageIO.write(image, "png", png.toFile()));

        assertEquals(SETTINGS_TEXT, ShaderSettingsScreenshots.decode(png));
        int[] after = ImageIO.read(png.toFile()).getRGB(0, 0, 64, 2048, null, 0, 64);
        for (int i = 0; i < original.length; i++) {
            assertEquals(original[i] & ~1, after[i] & ~1, "pixel " + i);
        }
    }

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = { "plain.png, -", "foreign.txt, -", "settings.txt, true", "embedded.png, true" })
    void readImportAcceptsOnlySettingsThatMatchThePack(String fileName, String wavingLeaves, @TempDir Path dir) throws IOException {
        Path file = dir.resolve(fileName);
        if (fileName.endsWith(".png")) {
            BufferedImage image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
            if (fileName.startsWith("embedded")) {
                assertTrue(ShaderSettingsScreenshots.embed(image, SETTINGS_TEXT));
            }
            assertTrue(ImageIO.write(image, "png", file.toFile()));
        } else {
            Files.writeString(file, fileName.startsWith("foreign") ? "OTHER_PACK_OPTION=1\n" : SETTINGS_TEXT);
        }

        Properties props = ShaderSettingsScreenshots.readImport(file, ShaderSettingsScreenshots.decodeEmbedded(file), packOptions());

        assertEquals(wavingLeaves, props == null ? null : props.getProperty("WAVING_LEAVES"));
    }
}
