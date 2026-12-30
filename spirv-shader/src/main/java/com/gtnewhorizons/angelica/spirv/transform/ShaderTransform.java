package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.hooks.PerFrameUniformBlock;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ShaderTransform {

    private static final Logger LOG = LogManager.getLogger("Angelica-SPIRV");

    private ShaderTransform() {}

    public static int shaderKindFor(int glShaderType) {
        return switch (shaderTypeFor(glShaderType)) {
            case VERTEX -> Shaderc.shaderc_vertex_shader;
            case TESSELATION_CONTROL -> Shaderc.shaderc_tess_control_shader;
            case TESSELATION_EVAL -> Shaderc.shaderc_tess_evaluation_shader;
            case GEOMETRY -> Shaderc.shaderc_geometry_shader;
            case FRAGMENT -> Shaderc.shaderc_fragment_shader;
            case COMPUTE -> Shaderc.shaderc_compute_shader;
        };
    }

    public static ShaderType shaderTypeFor(int glShaderType) {
        return switch (glShaderType) {
            case GL20.GL_VERTEX_SHADER -> ShaderType.VERTEX;
            case GL40.GL_TESS_CONTROL_SHADER -> ShaderType.TESSELATION_CONTROL;
            case GL40.GL_TESS_EVALUATION_SHADER -> ShaderType.TESSELATION_EVAL;
            case GL32.GL_GEOMETRY_SHADER -> ShaderType.GEOMETRY;
            case GL20.GL_FRAGMENT_SHADER -> ShaderType.FRAGMENT;
            case GL43.GL_COMPUTE_SHADER -> ShaderType.COMPUTE;
            default -> throw new IllegalArgumentException("Unknown GL shader type " + glShaderType);
        };
    }

    public record Transformed(String source, Set<String> boolUniforms, Map<String, int[]> uniformDefaults) {}

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String transformedSource, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final Transformed r = transformOrNull(options, transformedSource, glShaderType, "prewarm", perFrame, perPass);
        return r != null ? r : new Transformed(transformedSource, Set.of(), Map.of());
    }

    public static Transformed transformOrNull(TransformOptions options, String transformedSource, int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String source = preprocessed(options, transformedSource, glShaderType);
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            LOG.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }
        return transform(options, source, 0, root, glShaderType, debugName, perFrame, perPass);
    }

    static String preprocessed(TransformOptions options, String source, int glShaderType) {
        final String preprocessed = SpirvCompiler.preprocess(source, shaderKindFor(glShaderType), "transform", options.compileOptions());
        return preprocessed != null ? preprocessed : source;
    }

    public static Transformed applyPrewarmTransformsFull(TransformOptions options, String finalSource, GLSLParser.Translation_unitContext bodyTree, int headerLen, int glShaderType, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        return transform(options, finalSource, headerLen, bodyTree, glShaderType, "prewarm", perFrame, perPass);
    }

    private static Transformed transform(TransformOptions options, String source, int headerLen, GLSLParser.Translation_unitContext tree, int glShaderType, String debugName, PerFrameUniformBlock perFrame, PerFrameUniformBlock perPass) {
        final String body = source.substring(headerLen);
        final ShaderIndex index = new ShaderIndex(tree, body);
        final List<Edit> edits = new ArrayList<>();
        final ShaderType stage = shaderTypeFor(glShaderType);
        final boolean injected = options.injectedStages().contains(stage);
        if (injected) {
            PerFrameBlockInjector.collectEdits(index, perFrame, perPass, edits);
        }
        final GlslVulkanPreprocess.Metadata meta = GlslVulkanPreprocess.collectEdits(index, glShaderType, debugName, options.samplerlessReadonlyImages(), options.numberVertexInputs(),
            options.instanceIdFromZero() ? GlslVulkanPreprocess.INSTANCE_INDEX_FROM_ZERO : GlslVulkanPreprocess.INSTANCE_INDEX, edits);
        final boolean clipZStage = stage == options.clipZStage();
        if (clipZStage && options.clipDistanceBlock()) {
            // Before ClipZRemap: `precise gl_Position;` must follow the gl_PerVertex redeclaration at the same offset.
            ClipDistanceDeclaration.collectEdits(index, edits);
        }
        if (clipZStage && options.clipZRemap() && !ClipZRemap.collectEdits(index, stage, edits)) {
            LOG.warn("No {} found in {} shader '{}'; its clip-space depth stays in OpenGL's -1..1 range", stage == ShaderType.GEOMETRY ? "EmitVertex()" : "main()", stage, debugName);
        }
        final List<TextureDeclarations.Declaration> textureDeclarations = TextureDeclarations.collect(index);
        final Set<String> strippedSamplers = options.stripUnusedSamplers() ? SamplerStripper.collectEdits(index, textureDeclarations, edits) : Set.of();
        final boolean movedSamplers = injected && SamplerOverflow.collectEdits(index, textureDeclarations, strippedSamplers, debugName, options.samplerSlots(), options.textureSlots(), edits);
        if (stage == ShaderType.FRAGMENT && options.hoistDerivatives()) {
            DerivativeHoisting.collectEdits(index, edits);
        }
        final boolean needsSamplerless = meta.needsSamplerless() || movedSamplers;
        if (headerLen == 0) {
            if (movedSamplers && !meta.needsSamplerless()) GlslVulkanPreprocess.addSamplerlessExtension(index, edits);
            return new Transformed(GlslVulkanPreprocess.applyEdits(source, edits), meta.boolUniforms(), meta.uniformDefaults());
        }
        if (edits.isEmpty() && !needsSamplerless) {
            return new Transformed(source, meta.boolUniforms(), meta.uniformDefaults());
        }
        String header = source.substring(0, headerLen);
        if (needsSamplerless) {
            final int nl = header.indexOf('\n');
            header = header.substring(0, nl) + "\n" + GlslVulkanPreprocess.SAMPLERLESS_EXTENSION + header.substring(nl);
        }
        return new Transformed(header + GlslVulkanPreprocess.applyEdits(body, edits), meta.boolUniforms(), meta.uniformDefaults());
    }
}
