package net.coderbot.iris.screenshot;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

public final class SteganographyCodec {
    private static final byte[] MAGIC = {'E', 'U', 'P', 'H'};
    private static final int HEADER_SIZE_BYTES = 12;
    private static final int HEADER_SIZE_BITS = HEADER_SIZE_BYTES * 8;
    static final int TEXT_START_BIT = HEADER_SIZE_BITS + 1;
    static final int MAX_TEXT_BYTES = 1 << 20;

    private SteganographyCodec() {
    }

    static byte[] compress(String text) {
        final byte[] input = text.getBytes(StandardCharsets.UTF_8);
        final Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
        try {
            deflater.setInput(input);
            deflater.finish();

            final ByteArrayOutputStream output = new ByteArrayOutputStream(Math.max(32, input.length / 2));
            final byte[] buffer = new byte[1024];
            while (!deflater.finished()) {
                final int count = deflater.deflate(buffer);
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        } finally {
            deflater.end();
        }
    }

    static long requiredBits(byte[] compressed) {
        return (long) TEXT_START_BIT + ((long) compressed.length * 8);
    }

    static void encode(byte[] channel, byte[] compressed) {
        final int bitIndex = writeBitsFromBytes(channel, 0, buildHeader(compressed));
        channel[bitIndex] = (byte) (channel[bitIndex] & 0xFE);
        writeBitsFromBytes(channel, bitIndex + 1, compressed);
    }

    static long requiredBitsFromHeader(byte[] channel) {
        if (channel.length < TEXT_START_BIT) {
            return -1;
        }
        final byte[] header = extractBytes(channel, 0, HEADER_SIZE_BYTES);
        for (int i = 0; i < MAGIC.length; i++) {
            if (header[i] != MAGIC[i]) {
                return -1;
            }
        }
        final int length = readInt(header, 8);
        if (length <= 0 || length > MAX_TEXT_BYTES) {
            return -1;
        }
        return (long) TEXT_START_BIT + ((long) length * 8);
    }

    @Nullable
    static String decode(byte[] channel) {
        final long totalBits = requiredBitsFromHeader(channel);
        if (totalBits < 0 || totalBits > channel.length) {
            return null;
        }
        final byte[] header = extractBytes(channel, 0, HEADER_SIZE_BYTES);
        final int length = readInt(header, 8);
        final byte[] compressed = extractBytes(channel, TEXT_START_BIT, length);

        final CRC32 crc32 = new CRC32();
        crc32.update(compressed, 0, compressed.length);
        if ((int) crc32.getValue() != readInt(header, 4)) {
            return null;
        }

        try {
            return new String(decompress(compressed), StandardCharsets.UTF_8);
        } catch (DataFormatException e) {
            return null;
        }
    }

    private static int writeBitsFromBytes(byte[] channel, int startBit, byte[] source) {
        int bitIndex = startBit;
        for (final byte sourceByte : source) {
            for (int bit = 7; bit >= 0; bit--) {
                final int value = (sourceByte >> bit) & 1;
                channel[bitIndex] = (byte) ((channel[bitIndex] & 0xFE) | value);
                bitIndex++;
            }
        }
        return bitIndex;
    }

    private static byte[] buildHeader(byte[] compressed) {
        final CRC32 crc32 = new CRC32();
        crc32.update(compressed, 0, compressed.length);

        final byte[] header = new byte[HEADER_SIZE_BYTES];
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        writeInt(header, 4, (int) crc32.getValue());
        writeInt(header, 8, compressed.length);
        return header;
    }

    private static byte[] decompress(byte[] input) throws DataFormatException {
        final Inflater inflater = new Inflater(true);
        try {
            inflater.setInput(input);

            final ByteArrayOutputStream output = new ByteArrayOutputStream(Math.max(32, input.length * 2));
            final byte[] buffer = new byte[1024];
            while (!inflater.finished()) {
                final int count = inflater.inflate(buffer);
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        throw new DataFormatException("Truncated or corrupt compressed data");
                    }
                    break;
                }
                if (output.size() + count > MAX_TEXT_BYTES) {
                    throw new DataFormatException("Decompressed text exceeds " + MAX_TEXT_BYTES + " bytes");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        } finally {
            inflater.end();
        }
    }

    private static byte[] extractBytes(byte[] channel, int startBit, int byteCount) {
        final byte[] result = new byte[byteCount];
        for (int i = 0; i < byteCount; i++) {
            int value = 0;
            for (int bit = 0; bit < 8; bit++) {
                value = (value << 1) | (channel[startBit + i * 8 + bit] & 1);
            }
            result[i] = (byte) value;
        }
        return result;
    }

    private static void writeInt(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    private static int readInt(byte[] source, int offset) {
        return ((source[offset] & 0xFF) << 24)
                | ((source[offset + 1] & 0xFF) << 16)
                | ((source[offset + 2] & 0xFF) << 8)
                | (source[offset + 3] & 0xFF);
    }
}
