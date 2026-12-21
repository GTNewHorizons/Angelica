package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import net.coderbot.iris.pipeline.transform.parameter.CeleritasTerrainParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.Transformer;

import java.util.HashMap;
import java.util.Map;

class CeleritasTransformer {
    public static void transform(Transformer transformer, Parameters parameters, int glslVersion) {
        // Always core profile — minimum GLSL version is 330 (see ShaderTransformer.getStageMinimumVersion)
        CommonTransformer.transform(transformer, parameters, true, glslVersion);

        switch (parameters.type) {
            case FRAGMENT:
            case GEOMETRY:
                transformFragment(transformer, parameters);
                break;
            case VERTEX:
                transformVertex(transformer, parameters);
                break;
            default:
                throw new IllegalStateException("Unexpected Celeritas terrain patching shader type: " + parameters.type);
        }
    }

    public static void transformVertex(Transformer transformer, Parameters parameters) {
        final boolean readsFade = transformer.containsCall("mc_chunkFade");
        final boolean fades = readsFade && ((CeleritasTerrainParameters) parameters).chunkFade;
        if (fades) {
            transformer.injectVariable("uniform vec4 iris_ChunkFade[64];");
            transformer.injectVariable("float mc_chunkFade;");
        } else if (readsFade) {
            transformer.injectVariable("const float mc_chunkFade = 1.0;");
        }
        transformer.injectVariable("uniform vec3 u_RegionOffset;");
        transformer.injectVariable("vec4 iris_LightTexCoord;");
        transformer.injectFunction("vec4 iris_ftransform() { return gl_ModelViewProjectionMatrix * _celeritas_getVertexPosition(); }");
        transformer.injectFunction(
            "vec4 _celeritas_getVertexPosition() { " +
            "return vec4(_vert_position + u_RegionOffset + _get_draw_translation(_draw_id), 1.0); }");
        transformer.injectFunction(
            "void _celeritas_init() { " +
            "_vert_init(); " +
            "_vert_color = _vert_color * iris_ColorModulator; " +
            "iris_LightTexCoord = vec4(vec2(_vert_tex_light_coord), 0.0, 1.0);" +
            (fades ? " mc_chunkFade = iris_ChunkFade[_draw_id >> 2u][_draw_id & 3u]; }" : " }"));
        transformer.prependMain("_celeritas_init();");
        transformShared(transformer, parameters);

        final Map<String, String> vertexReplacements = new HashMap<>();
        vertexReplacements.put("gl_Vertex", "_celeritas_getVertexPosition()");
        vertexReplacements.put("gl_MultiTexCoord0", "vec4(_vert_tex_diffuse_coord, 0.0, 1.0)");
        vertexReplacements.put("gl_MultiTexCoord1", "iris_LightTexCoord");
        vertexReplacements.put("gl_MultiTexCoord2", "iris_LightTexCoord");
        vertexReplacements.forEach(transformer::replaceExpression);
        GlslTransformUtils.replaceGlMultiTexCoordBounded(transformer, 4, 7);

        if (transformer.hasVariable("chunkOffset")) {
            transformer.removeVariable("chunkOffset");
        }

        final Map<String, String> vertexRenames = new HashMap<>();
        vertexRenames.put("gl_Color", "_vert_color");
        vertexRenames.put("ftransform", "iris_ftransform");
        vertexRenames.put("gl_Normal", "iris_Normal");
        vertexRenames.put("chunkOffset", "u_RegionOffset");
        transformer.rename(vertexRenames);

        transformer.injectVariable("in vec3 iris_Normal;");
    }

    public static void transformFragment(Transformer transformer, Parameters parameters) {
        transformShared(transformer, parameters);
    }

    private static void transformShared(Transformer transformer, Parameters parameters) {
        transformer.replaceExpression("gl_TextureMatrix[0]", "mat4(1.0)");
        CoreTransformHelper.injectMatrixUniforms(transformer);
        // Celeritas terrain: texture matrix is always identity, replace uniform with constant
        transformer.replaceExpression("iris_TextureMatrix", "mat4(1.0)");
    }
}
