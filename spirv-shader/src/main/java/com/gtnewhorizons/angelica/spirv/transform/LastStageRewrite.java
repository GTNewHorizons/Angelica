package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.antlr.v4.runtime.Token;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

public final class LastStageRewrite {

    public static final int POINT_SIZE_CONSTANT_ID = 1024;
    public static final int DISABLED_CLIP_PLANES_CONSTANT_ID = 1031;
    public static final String CONSTANT = "ANGELICA_POINT_SIZE";

    private static final String BODY = "angelica_last_stage_body";
    private static final String DECLARATION = "layout(constant_id = " + POINT_SIZE_CONSTANT_ID + ") const float " + CONSTANT + " = 1.0;\n";
    private static final String WRITE = "gl_PointSize = " + CONSTANT + ";\n";
    private static final String DISABLED_CLIP_PLANES = "ANGELICA_DISABLED_CLIP_PLANES";
    private static final String CLIP_DECLARATION = "layout(constant_id = " + DISABLED_CLIP_PLANES_CONSTANT_ID + ") const uint " + DISABLED_CLIP_PLANES + " = 0u;\n";

    private LastStageRewrite() {}

    public static @Nullable String apply(String transformedSource, int glShaderType, boolean pointSize, int clipDistances) {
        final String source = SpirvCompiler.preprocess(transformedSource, ShaderTransform.shaderKindFor(glShaderType), "laststage", SpirvCompiler.Options.vulkanForced460Core());
        if (source == null) throw new IllegalStateException("The point size and clip planes cannot be rewritten: preprocessing failed");
        final GLSLParser.Translation_unitContext root = GlslTransformUtils.parseFullQuiet(source);
        final ShaderIndex index = new ShaderIndex(root, source);
        final List<Edit> edits = new ArrayList<>();
        final int first = root.external_declaration(0).getStart().getStartIndex();
        edits.add(new Edit(first, first - 1, (pointSize ? DECLARATION : "") + (clipDistances > 0 ? CLIP_DECLARATION : "")));
        final String writes = (pointSize ? WRITE : "") + clipWrites(clipDistances);
        final boolean geometry = ShaderTransform.shaderTypeFor(glShaderType) == ShaderType.GEOMETRY;
        if (geometry) {
            if (!ClipZRemap.insertBeforeEmits(index, writes, edits)) return null;
        } else if (!MainWrapper.appendAfterMain(index, BODY, writes, edits)) {
            return null;
        }
        if (pointSize) redeclarePointSize(index, edits);
        return GlslVulkanPreprocess.applyEdits(source, edits);
    }

    private static String clipWrites(int clipDistances) {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < clipDistances; i++) {
            out.append("if ((").append(DISABLED_CLIP_PLANES).append(" & ").append(1 << i).append("u) != 0u) gl_ClipDistance[").append(i).append("] = 0.0;\n");
        }
        return out.toString();
    }

    private static void redeclarePointSize(ShaderIndex index, List<Edit> edits) {
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            if (declaration.LEFT_BRACE() == null || !"gl_PerVertex".equals(declaration.IDENTIFIER(0).getText()) || !ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "out"))
                continue;
            for (Token use : index.occurrences("gl_PointSize")) {
                if (use.getStartIndex() > startIdx(declaration) && use.getStopIndex() < stopIdx(declaration)) return;
            }
            final int brace = declaration.RIGHT_BRACE().getSymbol().getStartIndex();
            edits.add(new Edit(brace, brace - 1, "float gl_PointSize; "));
        }
    }
}
