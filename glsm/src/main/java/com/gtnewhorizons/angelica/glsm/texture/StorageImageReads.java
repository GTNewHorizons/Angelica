package com.gtnewhorizons.angelica.glsm.texture;

import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.texture.InternalTextureFormat.*;

public final class StorageImageReads {

    private static final Set<InternalTextureFormat> FORMATS = EnumSet.of(
        RGBA32F, RGBA16F, RG32F, RG16F, R11F_G11F_B10F, R32F, R16F,
        RGBA16, RGB10_A2, RGBA8, RG16, RG8, R16, R8,
        RGBA16_SNORM, RGBA8_SNORM, RG16_SNORM, RG8_SNORM, R16_SNORM, R8_SNORM,
        RGBA32I, RGBA16I, RGBA8I, RG32I, RG16I, RG8I, R32I, R16I, R8I,
        RGBA32UI, RGBA16UI, RGB10_A2UI, RGBA8UI, RG32UI, RG16UI, RG8UI, R32UI, R16UI, R8UI);

    private static final Set<String> NAMES = new HashSet<>();
    static {
        for (InternalTextureFormat format : FORMATS) NAMES.add(format.name().toLowerCase(Locale.ROOT));
    }

    private StorageImageReads() {}

    public static boolean isFormatQualifier(String layoutId) {
        return NAMES.contains(layoutId);
    }

    public static @Nullable String formatQualifier(int glInternalFormat) {
        for (InternalTextureFormat format : FORMATS) {
            if (format.getGlFormat() == glInternalFormat) return format.name().toLowerCase(Locale.ROOT);
        }
        return null;
    }

    public static @Nullable String formatQualifier(@Nullable GLSLParser.Type_qualifierContext qualifier) {
        if (qualifier == null) return null;
        for (GLSLParser.Single_type_qualifierContext q : qualifier.single_type_qualifier()) {
            if (q.layout_qualifier() == null || q.layout_qualifier().layout_qualifier_id_list() == null) continue;
            for (GLSLParser.Layout_qualifier_idContext id : q.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                if (id.IDENTIFIER() != null && isFormatQualifier(id.IDENTIFIER().getText())) return id.IDENTIFIER().getText();
            }
        }
        return null;
    }

    public static boolean isLevelZeroRead(String callee, List<GLSLParser.Assignment_expressionContext> args) {
        return switch (callee) {
            case "texelFetch" -> args.size() == 3 && "0".equals(args.get(2).getText());
            case "textureSize" -> args.size() == 2 && "0".equals(args.get(1).getText());
            default -> false;
        };
    }
}
