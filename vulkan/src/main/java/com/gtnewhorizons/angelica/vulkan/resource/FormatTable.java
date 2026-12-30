package com.gtnewhorizons.angelica.vulkan.resource;

import com.gtnewhorizons.angelica.gpu.texture.PixelCodec;
import com.gtnewhorizons.angelica.gpu.texture.TexelLayout;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.GlSizes;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.NumericType;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo.Storage;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.ARBTextureCompressionBPTC;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.EXTTextureSRGB;
import org.lwjgl.opengl.EXTTextureSRGBR8;
import org.lwjgl.opengl.EXTTextureSRGBRG8;
import org.lwjgl.opengl.EXTTextureSnorm;
import org.lwjgl.opengl.EXTTextureStorage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;

import java.util.Arrays;
import java.util.function.IntUnaryOperator;

public final class FormatTable {

    private static final int FILTER = VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
    private static final int ATTACHMENT = VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT;
    private static final int BLEND = VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT;
    private static final int DEPTH_STENCIL = VK10.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT;
    private static final int STORAGE = VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;

    private record Candidate(Storage storage, boolean lossy) {}

    private record Family(Candidate[] one, Candidate[] two, Candidate[] four) {}

    private record Entry(int wanted, Storage first, FormatInfo[] candidates, FormatInfo[] storing, FormatInfo[] otherViews) {}

    private record Mapping(int held, int swizzle) {}

    private final Int2ObjectOpenHashMap<Entry> entries = new Int2ObjectOpenHashMap<>();
    private final IntUnaryOperator optimalFeatures;

    public FormatTable(IntUnaryOperator optimalFeatures) {
        this.optimalFeatures = optimalFeatures;
        color();
        blocks();
        depthStencil();
    }

    public static FormatTable of(VkPhysicalDevice device) {
        return new FormatTable(format -> optimalFeatures(device, format));
    }

    static int optimalFeatures(VkPhysicalDevice device, int vkFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return properties(stack, device, vkFormat).optimalTilingFeatures();
        }
    }

    static int bufferFeatures(VkPhysicalDevice device, int vkFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return properties(stack, device, vkFormat).bufferFeatures();
        }
    }

    private static VkFormatProperties properties(MemoryStack stack, VkPhysicalDevice device, int vkFormat) {
        final VkFormatProperties properties = VkFormatProperties.calloc(stack);
        VK10.vkGetPhysicalDeviceFormatProperties(device, vkFormat, properties);
        return properties;
    }

    public boolean isKnown(int glInternalFormat) {
        return entries.containsKey(glInternalFormat);
    }

    public @Nullable FormatInfo resolve(int glInternalFormat) {
        return resolve(glInternalFormat, 0);
    }

    public @Nullable FormatInfo resolve(int glInternalFormat, int requiredFeatures) {
        final Entry entry = entries.get(glInternalFormat);
        if (entry == null) return null;
        final int required = FormatInfo.BASE_FEATURES | requiredFeatures;
        FormatInfo best = null;
        int bestScore = -1;
        final FormatInfo[] infos;
        if ((requiredFeatures & FormatInfo.VIEWED_AS_OTHER_FORMAT) != 0) infos = entry.otherViews;
        else if ((requiredFeatures & STORAGE) != 0) infos = entry.storing;
        else infos = entry.candidates;
        for (FormatInfo info : infos) {
            if (info == null || (info.features() & required) != required) continue;
            final int score = score(info.features() & entry.wanted, info.losesPrecision());
            if (score > bestScore) {
                best = info;
                bestScore = score;
            }
        }
        return best;
    }

    Int2IntOpenHashMap bitExactFormats() {
        final Int2IntOpenHashMap found = new Int2IntOpenHashMap();
        for (Int2ObjectMap.Entry<Entry> entry : entries.int2ObjectEntrySet()) {
            final Storage first = entry.getValue().first;
            final boolean linear = FormatInfo.linearVkFormat(first.vkFormat()) == first.vkFormat();
            if (linear && first.texels() != null && first.texels() == TexelLayout.ofSized(entry.getIntKey())) found.put(entry.getIntKey(), first.vkFormat());
        }
        return found;
    }

    public @Nullable FormatInfo resolveUpload(int glInternalFormat, int glType) {
        return resolve(sizedByType(glInternalFormat, glType));
    }

    private static int sizedByType(int format, int type) {
        return switch (type) {
            case GL12.GL_UNSIGNED_INT_2_10_10_10_REV, GL12.GL_UNSIGNED_INT_10_10_10_2 -> switch (format) {
                case GL11.GL_RGB -> GL11.GL_RGB10;
                case GL11.GL_RGBA -> GL11.GL_RGB10_A2;
                default -> format;
            };
            case GL12.GL_UNSIGNED_SHORT_5_5_5_1 -> switch (format) {
                case GL11.GL_RGB -> GL11.GL_RGB5;
                case GL11.GL_RGBA -> GL11.GL_RGB5_A1;
                default -> format;
            };
            case GL12.GL_UNSIGNED_SHORT_1_5_5_5_REV -> format == GL11.GL_RGBA ? GL11.GL_RGB5_A1 : format;
            case GL12.GL_UNSIGNED_SHORT_4_4_4_4, GL12.GL_UNSIGNED_SHORT_4_4_4_4_REV -> format == GL11.GL_RGBA ? GL11.GL_RGBA4 : format;
            case GL12.GL_UNSIGNED_SHORT_5_6_5, GL12.GL_UNSIGNED_SHORT_5_6_5_REV -> format == GL11.GL_RGB ? GL41.GL_RGB565 : format;
            case GL11.GL_UNSIGNED_SHORT -> switch (format) {
                case GL11.GL_RED -> GL30.GL_R16;
                case GL30.GL_RG -> GL30.GL_RG16;
                case GL11.GL_RGBA -> GL11.GL_RGBA16;
                case GL11.GL_ALPHA -> GL11.GL_ALPHA16;
                case GL11.GL_LUMINANCE -> GL11.GL_LUMINANCE16;
                case GL11.GL_LUMINANCE_ALPHA -> GL11.GL_LUMINANCE16_ALPHA16;
                case GL11.GL_DEPTH_COMPONENT -> GL14.GL_DEPTH_COMPONENT16;
                default -> format;
            };
            default -> format;
        };
    }

    private static int score(int present, boolean lossy) {
        return ((present & DEPTH_STENCIL) != 0 ? 16 : 0) | (lossy ? 0 : 8) | ((present & FILTER) != 0 ? 4 : 0) | ((present & ATTACHMENT) != 0 ? 2 : 0) | ((present & BLEND) != 0 ? 1 : 0);
    }

    private void color() {
        final Candidate rgba8 = unorm(VK10.VK_FORMAT_R8G8B8A8_UNORM, 4, TexelLayout.RGBA8_UNORM);
        final Candidate bgra8 = unorm(VK10.VK_FORMAT_B8G8R8A8_UNORM, 4, TexelLayout.BGRA8_UNORM);
        final Family unorm8 = family(unorm(VK10.VK_FORMAT_R8_UNORM, 1, TexelLayout.R8_UNORM), unorm(VK10.VK_FORMAT_R8G8_UNORM, 2, TexelLayout.RG8_UNORM), rgba8);

        final Candidate float16x1 = sfloat(VK10.VK_FORMAT_R16_SFLOAT, 1, TexelLayout.R16_FLOAT);
        final Candidate float16x2 = sfloat(VK10.VK_FORMAT_R16G16_SFLOAT, 2, TexelLayout.RG16_FLOAT);
        final Candidate float16x4 = sfloat(VK10.VK_FORMAT_R16G16B16A16_SFLOAT, 4, TexelLayout.RGBA16_FLOAT);
        final Candidate float32x1 = sfloat(VK10.VK_FORMAT_R32_SFLOAT, 1, TexelLayout.R32_FLOAT);
        final Candidate float32x2 = sfloat(VK10.VK_FORMAT_R32G32_SFLOAT, 2, TexelLayout.RG32_FLOAT);
        final Candidate float32x4 = sfloat(VK10.VK_FORMAT_R32G32B32A32_SFLOAT, 4, TexelLayout.RGBA32_FLOAT);

        final Candidate unorm16x4 = unorm(VK10.VK_FORMAT_R16G16B16A16_UNORM, 4, TexelLayout.RGBA16_UNORM);
        final Family unorm16 = new Family(
            list(unorm(VK10.VK_FORMAT_R16_UNORM, 1, TexelLayout.R16_UNORM), float32x1, lossy(float16x1)),
            list(unorm(VK10.VK_FORMAT_R16G16_UNORM, 2, TexelLayout.RG16_UNORM), float32x2, lossy(float16x2)),
            list(unorm16x4, float32x4, lossy(float16x4)));
        final Family snorm8 = new Family(
            list(snorm(VK10.VK_FORMAT_R8_SNORM, 1, TexelLayout.R8_SNORM), float16x1),
            list(snorm(VK10.VK_FORMAT_R8G8_SNORM, 2, TexelLayout.RG8_SNORM), float16x2),
            list(snorm(VK10.VK_FORMAT_R8G8B8A8_SNORM, 4, TexelLayout.RGBA8_SNORM), float16x4));
        final Family snorm16 = new Family(
            list(snorm(VK10.VK_FORMAT_R16_SNORM, 1, TexelLayout.R16_SNORM), float32x1, lossy(float16x1)),
            list(snorm(VK10.VK_FORMAT_R16G16_SNORM, 2, TexelLayout.RG16_SNORM), float32x2, lossy(float16x2)),
            list(snorm(VK10.VK_FORMAT_R16G16B16A16_SNORM, 4, TexelLayout.RGBA16_SNORM), float32x4, lossy(float16x4)));

        family(unorm8, 8, GL30.GL_R8, GL30.GL_RG8, GL11.GL_RGB8, GL11.GL_RGBA8, GL11.GL_ALPHA8, GL11.GL_LUMINANCE8, GL11.GL_LUMINANCE8_ALPHA8, GL11.GL_INTENSITY8);
        family(unorm16, 16, GL30.GL_R16, GL30.GL_RG16, GL11.GL_RGB16, GL11.GL_RGBA16, GL11.GL_ALPHA16, GL11.GL_LUMINANCE16, GL11.GL_LUMINANCE16_ALPHA16, GL11.GL_INTENSITY16);
        family(snorm8, 8, GL31.GL_R8_SNORM, GL31.GL_RG8_SNORM, GL31.GL_RGB8_SNORM, GL31.GL_RGBA8_SNORM);
        family(snorm16, 16, GL31.GL_R16_SNORM, GL31.GL_RG16_SNORM, GL31.GL_RGB16_SNORM, GL31.GL_RGBA16_SNORM);
        family(new Family(list(float16x1, float32x1), list(float16x2, float32x2), list(float16x4, float32x4)), 16, GL30.GL_R16F, GL30.GL_RG16F, GL30.GL_RGB16F, GL30.GL_RGBA16F);
        family(new Family(list(float32x1), list(float32x2), list(float32x4)), 32, GL30.GL_R32F, GL30.GL_RG32F, GL30.GL_RGB32F, GL30.GL_RGBA32F);

        family(integers(VK10.VK_FORMAT_R8_SINT, TexelLayout.R8_SINT, VK10.VK_FORMAT_R8G8_SINT, TexelLayout.RG8_SINT,
                VK10.VK_FORMAT_R8G8B8A8_SINT, TexelLayout.RGBA8_SINT, NumericType.SINT), 8,
            GL30.GL_R8I, GL30.GL_RG8I, GL30.GL_RGB8I, GL30.GL_RGBA8I);
        family(integers(VK10.VK_FORMAT_R8_UINT, TexelLayout.R8_UINT, VK10.VK_FORMAT_R8G8_UINT, TexelLayout.RG8_UINT,
                VK10.VK_FORMAT_R8G8B8A8_UINT, TexelLayout.RGBA8_UINT, NumericType.UINT), 8,
            GL30.GL_R8UI, GL30.GL_RG8UI, GL30.GL_RGB8UI, GL30.GL_RGBA8UI);
        family(integers(VK10.VK_FORMAT_R16_SINT, TexelLayout.R16_SINT, VK10.VK_FORMAT_R16G16_SINT, TexelLayout.RG16_SINT,
                VK10.VK_FORMAT_R16G16B16A16_SINT, TexelLayout.RGBA16_SINT, NumericType.SINT), 16,
            GL30.GL_R16I, GL30.GL_RG16I, GL30.GL_RGB16I, GL30.GL_RGBA16I);
        final Family uint16 = integers(VK10.VK_FORMAT_R16_UINT, TexelLayout.R16_UINT, VK10.VK_FORMAT_R16G16_UINT, TexelLayout.RG16_UINT, VK10.VK_FORMAT_R16G16B16A16_UINT, TexelLayout.RGBA16_UINT, NumericType.UINT);
        family(uint16, 16, GL30.GL_R16UI, GL30.GL_RG16UI, GL30.GL_RGB16UI, GL30.GL_RGBA16UI);
        family(integers(VK10.VK_FORMAT_R32_SINT, TexelLayout.R32_SINT, VK10.VK_FORMAT_R32G32_SINT, TexelLayout.RG32_SINT,
                VK10.VK_FORMAT_R32G32B32A32_SINT, TexelLayout.RGBA32_SINT, NumericType.SINT), 32,
            GL30.GL_R32I, GL30.GL_RG32I, GL30.GL_RGB32I, GL30.GL_RGBA32I);
        family(integers(VK10.VK_FORMAT_R32_UINT, TexelLayout.R32_UINT, VK10.VK_FORMAT_R32G32_UINT, TexelLayout.RG32_UINT,
                VK10.VK_FORMAT_R32G32B32A32_UINT, TexelLayout.RGBA32_UINT, NumericType.UINT), 32,
            GL30.GL_R32UI, GL30.GL_RG32UI, GL30.GL_RGB32UI, GL30.GL_RGBA32UI);

        alias(GL30.GL_R8, GL11.GL_RED, GL30.GL_COMPRESSED_RED);
        alias(GL30.GL_RG8, GL30.GL_RG, GL30.GL_COMPRESSED_RG);
        alias(GL11.GL_RGB8, GL11.GL_RGB, 3, GL13.GL_COMPRESSED_RGB);
        add(GL11.GL_RGBA8, uniform(GL11.GL_RGBA, 8), list(rgba8, bgra8));
        alias(GL11.GL_RGBA8, GL11.GL_RGBA, 4, GL13.GL_COMPRESSED_RGBA);
        add(EXTTextureStorage.GL_BGRA8_EXT, uniform(GL11.GL_RGBA, 8), list(bgra8, rgba8));
        alias(EXTTextureStorage.GL_BGRA8_EXT, GL12.GL_BGRA);
        alias(GL31.GL_R8_SNORM, EXTTextureSnorm.GL_RED_SNORM);
        alias(GL31.GL_RG8_SNORM, EXTTextureSnorm.GL_RG_SNORM);
        alias(GL31.GL_RGB8_SNORM, EXTTextureSnorm.GL_RGB_SNORM);
        alias(GL31.GL_RGBA8_SNORM, EXTTextureSnorm.GL_RGBA_SNORM);

        add(GL11.GL_R3_G3_B2, rgba(3, 3, 2, 0), list(rgba8));
        add(GL11.GL_RGB4, rgba(4, 4, 4, 0), list(rgba8));
        add(GL11.GL_RGB5, rgba(5, 5, 5, 0), list(rgba8));
        add(GL11.GL_RGBA2, rgba(2, 2, 2, 2), list(rgba8));
        add(GL11.GL_RGBA4, rgba(4, 4, 4, 4), list(rgba8));
        add(GL11.GL_RGB5_A1, rgba(5, 5, 5, 1), list(rgba8));
        add(GL41.GL_RGB565, rgba(5, 6, 5, 0), list(unorm(VK10.VK_FORMAT_R5G6B5_UNORM_PACK16, 3, TexelLayout.B5G6R5_UNORM), rgba8));
        add(GL11.GL_RGB12, rgba(12, 12, 12, 0), unorm16.four);
        add(GL11.GL_RGBA12, rgba(12, 12, 12, 12), unorm16.four);

        final Candidate rgb10a2 = unorm(VK10.VK_FORMAT_A2B10G10R10_UNORM_PACK32, 4, TexelLayout.R10G10B10A2_UNORM);
        add(GL11.GL_RGB10, rgba(10, 10, 10, 0), list(rgb10a2, unorm16x4));
        add(GL11.GL_RGB10_A2, rgba(10, 10, 10, 2), list(rgb10a2, unorm16x4));
        add(GL33.GL_RGB10_A2UI, rgba(10, 10, 10, 2), list(candidate(VK10.VK_FORMAT_A2B10G10R10_UINT_PACK32, 4, TexelLayout.R10G10B10A2_UINT, NumericType.UINT), uint16.four[0]));
        add(GL30.GL_R11F_G11F_B10F, rgba(11, 11, 10, 0), list(sfloat(VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32, 3, TexelLayout.R11G11B10_UFLOAT), float16x4));
        add(GL30.GL_RGB9_E5, new GlSizes(9, 9, 9, 0, 0, 0, 0, 0, 5), list(new Candidate(new Storage(VK10.VK_FORMAT_E5B9G9R9_UFLOAT_PACK32, 3, null, 4, NumericType.FLOAT, VK10.VK_IMAGE_ASPECT_COLOR_BIT), false), float16x4));

        srgb();
        legacy();
    }

    private void srgb() {
        final Candidate r = unorm(VK10.VK_FORMAT_R8_SRGB, 1, TexelLayout.R8_UNORM);
        final Candidate rg = unorm(VK10.VK_FORMAT_R8G8_SRGB, 2, TexelLayout.RG8_UNORM);
        final Candidate rgba = unorm(VK10.VK_FORMAT_R8G8B8A8_SRGB, 4, TexelLayout.RGBA8_UNORM);
        add(EXTTextureSRGBR8.GL_SR8_EXT, uniform(GL11.GL_RED, 8), list(r, rgba));
        add(EXTTextureSRGBRG8.GL_SRG8_EXT, uniform(GL30.GL_RG, 8), list(rg, rgba));
        add(GL21.GL_SRGB8, uniform(GL11.GL_RGB, 8), list(rgba));
        add(GL21.GL_SRGB8_ALPHA8, uniform(GL11.GL_RGBA, 8), list(rgba));
        alias(GL21.GL_SRGB8, GL21.GL_SRGB, GL21.GL_COMPRESSED_SRGB);
        alias(GL21.GL_SRGB8_ALPHA8, GL21.GL_SRGB_ALPHA, GL21.GL_COMPRESSED_SRGB_ALPHA);
    }

    private void legacy() {
        alias(GL11.GL_ALPHA8, GL11.GL_ALPHA, GL11.GL_ALPHA4, GL13.GL_COMPRESSED_ALPHA);
        alias(GL11.GL_LUMINANCE8, GL11.GL_LUMINANCE, 1, GL11.GL_LUMINANCE4, GL13.GL_COMPRESSED_LUMINANCE);
        alias(GL11.GL_LUMINANCE8_ALPHA8, GL11.GL_LUMINANCE_ALPHA, 2, GL11.GL_LUMINANCE4_ALPHA4, GL11.GL_LUMINANCE6_ALPHA2, GL13.GL_COMPRESSED_LUMINANCE_ALPHA);
        alias(GL11.GL_INTENSITY8, GL11.GL_INTENSITY, GL11.GL_INTENSITY4, GL13.GL_COMPRESSED_INTENSITY);
        alias(GL11.GL_ALPHA16, GL11.GL_ALPHA12);
        alias(GL11.GL_LUMINANCE16, GL11.GL_LUMINANCE12);
        alias(GL11.GL_LUMINANCE16_ALPHA16, GL11.GL_LUMINANCE12_ALPHA4, GL11.GL_LUMINANCE12_ALPHA12);
        alias(GL11.GL_INTENSITY16, GL11.GL_INTENSITY12);
    }

    private void blocks() {
        alias(GL30.GL_R8, GL30.GL_COMPRESSED_RED_RGTC1);
        alias(GL31.GL_R8_SNORM, GL30.GL_COMPRESSED_SIGNED_RED_RGTC1);
        alias(GL30.GL_RG8, GL30.GL_COMPRESSED_RG_RGTC2);
        alias(GL31.GL_RG8_SNORM, GL30.GL_COMPRESSED_SIGNED_RG_RGTC2);
        alias(GL11.GL_RGB8, EXTTextureCompressionS3TC.GL_COMPRESSED_RGB_S3TC_DXT1_EXT);
        alias(GL11.GL_RGBA8, EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT1_EXT, EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT3_EXT,
            EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT, ARBTextureCompressionBPTC.GL_COMPRESSED_RGBA_BPTC_UNORM_ARB);
        alias(GL21.GL_SRGB8, EXTTextureSRGB.GL_COMPRESSED_SRGB_S3TC_DXT1_EXT);
        alias(GL21.GL_SRGB8_ALPHA8, EXTTextureSRGB.GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT1_EXT, EXTTextureSRGB.GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT3_EXT,
            EXTTextureSRGB.GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT5_EXT, ARBTextureCompressionBPTC.GL_COMPRESSED_SRGB_ALPHA_BPTC_UNORM_ARB);
        alias(GL30.GL_RGB16F, ARBTextureCompressionBPTC.GL_COMPRESSED_RGB_BPTC_SIGNED_FLOAT_ARB, ARBTextureCompressionBPTC.GL_COMPRESSED_RGB_BPTC_UNSIGNED_FLOAT_ARB);
    }

    private void depthStencil() {
        final Candidate d16 = depthStorage(VK10.VK_FORMAT_D16_UNORM, 2, NumericType.UNORM, VK10.VK_IMAGE_ASPECT_DEPTH_BIT);
        final Candidate d24 = depthStorage(VK10.VK_FORMAT_X8_D24_UNORM_PACK32, 4, NumericType.UNORM, VK10.VK_IMAGE_ASPECT_DEPTH_BIT);
        final Candidate d32f = depthStorage(VK10.VK_FORMAT_D32_SFLOAT, 4, NumericType.FLOAT, VK10.VK_IMAGE_ASPECT_DEPTH_BIT);
        final int both = VK10.VK_IMAGE_ASPECT_DEPTH_BIT | VK10.VK_IMAGE_ASPECT_STENCIL_BIT;
        final Candidate d24s8 = depthStorage(VK10.VK_FORMAT_D24_UNORM_S8_UINT, 4, NumericType.UNORM, both);
        final Candidate d32fs8 = depthStorage(VK10.VK_FORMAT_D32_SFLOAT_S8_UINT, 5, NumericType.FLOAT, both);
        final Candidate s8 = depthStorage(VK10.VK_FORMAT_S8_UINT, 1, NumericType.UINT, VK10.VK_IMAGE_ASPECT_STENCIL_BIT);

        add(GL14.GL_DEPTH_COMPONENT16, depthSizes(16, 0), list(d16, d32f), NumericType.UNORM);
        add(GL14.GL_DEPTH_COMPONENT24, depthSizes(24, 0), list(d24, d32f), NumericType.UNORM);
        add(GL14.GL_DEPTH_COMPONENT32, depthSizes(32, 0), list(lossy(d32f)), NumericType.UNORM);
        add(GL30.GL_DEPTH_COMPONENT32F, depthSizes(32, 0), list(d32f, lossy(d24)), NumericType.FLOAT);
        add(GL30.GL_DEPTH24_STENCIL8, depthSizes(24, 8), list(d24s8, d32fs8), NumericType.UNORM);
        add(GL30.GL_DEPTH32F_STENCIL8, depthSizes(32, 8), list(d32fs8, lossy(d24s8)), NumericType.FLOAT);
        add(GL30.GL_STENCIL_INDEX8, depthSizes(0, 8), list(s8, d24s8, d32fs8), NumericType.UINT);
        add(GL30.GL_STENCIL_INDEX16, depthSizes(0, 16), list(lossy(s8), lossy(d24s8), lossy(d32fs8)), NumericType.UINT);
        alias(GL14.GL_DEPTH_COMPONENT24, GL11.GL_DEPTH_COMPONENT);
        alias(GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL);
        alias(GL30.GL_STENCIL_INDEX8, GL11.GL_STENCIL_INDEX, GL30.GL_STENCIL_INDEX1, GL30.GL_STENCIL_INDEX4);
    }

    private static Candidate candidate(int vkFormat, int channels, TexelLayout texels, NumericType numeric) {
        return new Candidate(new Storage(vkFormat, channels, texels, texels.texelBytes(), numeric, VK10.VK_IMAGE_ASPECT_COLOR_BIT), false);
    }

    private static Candidate unorm(int vkFormat, int channels, TexelLayout texels) {
        return candidate(vkFormat, channels, texels, NumericType.UNORM);
    }

    private static Candidate snorm(int vkFormat, int channels, TexelLayout texels) {
        return candidate(vkFormat, channels, texels, NumericType.SNORM);
    }

    private static Candidate sfloat(int vkFormat, int channels, TexelLayout texels) {
        return candidate(vkFormat, channels, texels, NumericType.FLOAT);
    }

    private static Candidate depthStorage(int vkFormat, int texelBytes, NumericType numeric, int aspects) {
        return new Candidate(new Storage(vkFormat, 1, null, texelBytes, numeric, aspects), false);
    }

    private static Candidate lossy(Candidate candidate) {
        return new Candidate(candidate.storage, true);
    }

    private static Candidate[] list(Candidate... candidates) {
        return candidates;
    }

    private static Family family(Candidate one, Candidate two, Candidate four) {
        return new Family(list(one), list(two), list(four));
    }

    private static Family integers(int vk1, TexelLayout one, int vk2, TexelLayout two, int vk4, TexelLayout four, NumericType numeric) {
        return family(candidate(vk1, 1, one, numeric), candidate(vk2, 2, two, numeric), candidate(vk4, 4, four, numeric));
    }

    private void family(Family family, int bits, int... formats) {
        for (int gl : formats) {
            add(gl, uniform(PixelCodec.glBaseFormat(gl), bits), family);
        }
    }

    private void add(int gl, GlSizes sizes, Family family) {
        final int base = PixelCodec.glBaseFormat(gl);
        final Candidate[] candidates = switch (base) {
            case GL11.GL_RED, GL11.GL_LUMINANCE, GL11.GL_INTENSITY -> family.one;
            case GL30.GL_RG -> family.two;
            case GL11.GL_ALPHA -> concat(family.one, family.four);
            case GL11.GL_LUMINANCE_ALPHA -> concat(family.two, family.four);
            default -> family.four;
        };
        add(gl, sizes, candidates);
    }

    private static Candidate[] concat(Candidate[] first, Candidate[] second) {
        final Candidate[] all = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, all, first.length, second.length);
        return all;
    }

    private void add(int gl, GlSizes sizes, Candidate[] candidates) {
        add(gl, PixelCodec.glBaseFormat(gl), sizes, candidates, candidates[0].storage.numeric());
    }

    private void add(int gl, GlSizes sizes, Candidate[] candidates, NumericType glNumeric) {
        add(gl, PixelCodec.glBaseFormat(gl), sizes, candidates, glNumeric);
    }

    private void add(int gl, int base, GlSizes sizes, Candidate[] candidates, NumericType glNumeric) {
        final boolean depth = sizes.depth() != 0;
        final boolean stencil = sizes.stencil() != 0;
        final boolean alphaOrLuminanceAlpha = base == GL11.GL_ALPHA || base == GL11.GL_LUMINANCE_ALPHA;
        final int wanted;
        if (depth) wanted = DEPTH_STENCIL | FILTER;
        else if (stencil) wanted = DEPTH_STENCIL;
        else if (glNumeric.isInteger()) wanted = ATTACHMENT;
        else if (gl == GL30.GL_RGB9_E5 || alphaOrLuminanceAlpha) wanted = FILTER;
        else wanted = FILTER | ATTACHMENT | BLEND;

        final FormatInfo[] infos = new FormatInfo[candidates.length];
        final FormatInfo[] storing = new FormatInfo[candidates.length];
        final FormatInfo[] otherViews = new FormatInfo[candidates.length];
        for (int i = 0; i < candidates.length; i++) {
            final Storage storage = candidates[i].storage;
            int available = features(storage.vkFormat());
            if ((available & FormatInfo.BASE_FEATURES) != FormatInfo.BASE_FEATURES) continue;
            if (alphaOrLuminanceAlpha && storage.channels() < 4) available &= ~(ATTACHMENT | BLEND);
            final Mapping mapping = mapping(base, storage.channels() == 4);
            infos[i] = new FormatInfo(gl, base, storage, texels(base, storage), mapping.held, mapping.swizzle, available & ~STORAGE, i != 0, candidates[i].lossy, sizes(sizes, base, storage), glNumeric);
            if ((available & STORAGE) == 0 || infos[i].isSrgb()) continue;
            storing[i] = infos[i].with(STORAGE);
            otherViews[i] = infos[i].with(STORAGE | FormatInfo.VIEWED_AS_OTHER_FORMAT);
        }
        entries.put(gl, new Entry(wanted, candidates[0].storage, infos, storing, otherViews));
    }

    private static GlSizes sizes(GlSizes gl, int base, Storage storage) {
        if (gl.depth() != 0 || gl.stencil() != 0) {
            final int depth = switch (gl.depth()) {
                case 0 -> 0;
                case 24 -> 24;
                default -> depthBits(storage.vkFormat());
            };
            return depthSizes(depth, gl.stencil() == 0 ? 0 : 8);
        }
        final TexelLayout texels = storage.texels();
        if (texels == null) return gl;
        final int alphaChannel;
        if (storage.channels() == 4) alphaChannel = 3;
        else alphaChannel = base == GL11.GL_LUMINANCE_ALPHA ? 1 : 0;
        return new GlSizes(gl.red() == 0 ? 0 : texels.bits(0), gl.green() == 0 ? 0 : texels.bits(1), gl.blue() == 0 ? 0 : texels.bits(2),
            gl.alpha() == 0 ? 0 : texels.bits(alphaChannel), gl.luminance() == 0 ? 0 : texels.bits(0), gl.intensity() == 0 ? 0 : texels.bits(0),
            0, 0, 0);
    }

    private static int depthBits(int vkFormat) {
        return switch (vkFormat) {
            case VK10.VK_FORMAT_D16_UNORM -> 16;
            case VK10.VK_FORMAT_X8_D24_UNORM_PACK32, VK10.VK_FORMAT_D24_UNORM_S8_UINT -> 24;
            default -> 32;
        };
    }

    private void alias(int gl, int... aliases) {
        final Entry entry = entries.get(gl);
        for (int alias : aliases) {
            entries.put(alias, entry);
        }
    }

    private int features(int vkFormat) {
        return optimalFeatures.applyAsInt(vkFormat) & ~FormatInfo.VIEWED_AS_OTHER_FORMAT;
    }

    private static TexelLayout texels(int base, Storage storage) {
        if (base == GL11.GL_ALPHA && storage.channels() == 1) return storage.texels().asAlpha();
        if (base == GL11.GL_LUMINANCE_ALPHA && storage.channels() == 2) return storage.texels().asLuminanceAlpha();
        return storage.texels();
    }

    private static int nibbles(int a, int b, int c, int d) {
        return a | b << 4 | c << 8 | d << 12;
    }

    private static Mapping mapping(int base, boolean four) {
        final int zero0 = FormatInfo.HELD_ZERO;
        final int one1 = FormatInfo.HELD_ONE;
        final int r = VK10.VK_COMPONENT_SWIZZLE_R;
        final int g = VK10.VK_COMPONENT_SWIZZLE_G;
        final int b = VK10.VK_COMPONENT_SWIZZLE_B;
        final int a = VK10.VK_COMPONENT_SWIZZLE_A;
        final int zero = VK10.VK_COMPONENT_SWIZZLE_ZERO;
        final int one = VK10.VK_COMPONENT_SWIZZLE_ONE;
        final int replicated = four ? nibbles(0, 0, 0, one1) : nibbles(0, zero0, zero0, one1);
        return switch (base) {
            case GL11.GL_ALPHA -> new Mapping(four ? nibbles(one1, one1, one1, 3) : nibbles(3, zero0, zero0, one1), Swizzle.pack(one, one, one, four ? a : r));
            case GL11.GL_LUMINANCE -> new Mapping(replicated, Swizzle.pack(r, r, r, one));
            case GL11.GL_INTENSITY -> new Mapping(replicated, Swizzle.pack(r, r, r, r));
            case GL11.GL_LUMINANCE_ALPHA -> new Mapping(four ? nibbles(0, 0, 0, 3) : nibbles(0, 3, zero0, one1), Swizzle.pack(r, r, r, four ? a : g));
            case GL11.GL_RED -> new Mapping(nibbles(0, zero0, zero0, one1), four ? Swizzle.pack(r, zero, zero, one) : Swizzle.IDENTITY);
            case GL30.GL_RG -> new Mapping(nibbles(0, 1, zero0, one1), four ? Swizzle.pack(r, g, zero, one) : Swizzle.IDENTITY);
            case GL11.GL_RGB -> new Mapping(nibbles(0, 1, 2, one1), four ? Swizzle.pack(r, g, b, one) : Swizzle.IDENTITY);
            default -> new Mapping(nibbles(0, 1, 2, 3), Swizzle.IDENTITY);
        };
    }

    private static GlSizes uniform(int base, int bits) {
        return switch (base) {
            case GL11.GL_ALPHA -> rgba(0, 0, 0, bits);
            case GL11.GL_LUMINANCE -> luminanceAlpha(bits, 0);
            case GL11.GL_LUMINANCE_ALPHA -> luminanceAlpha(bits, bits);
            case GL11.GL_INTENSITY -> new GlSizes(0, 0, 0, 0, 0, bits, 0, 0, 0);
            case GL11.GL_RED -> rgba(bits, 0, 0, 0);
            case GL30.GL_RG -> rgba(bits, bits, 0, 0);
            case GL11.GL_RGB -> rgba(bits, bits, bits, 0);
            default -> rgba(bits, bits, bits, bits);
        };
    }

    private static GlSizes rgba(int r, int g, int b, int a) {
        return new GlSizes(r, g, b, a, 0, 0, 0, 0, 0);
    }

    private static GlSizes luminanceAlpha(int l, int a) {
        return new GlSizes(0, 0, 0, a, l, 0, 0, 0, 0);
    }

    private static GlSizes depthSizes(int depth, int stencil) {
        return new GlSizes(0, 0, 0, 0, 0, 0, depth, stencil, 0);
    }
}
