package com.gtnewhorizons.angelica.glsm;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement.Usage;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvShaderTranslator;
import com.gtnewhorizons.angelica.glsm.shader.SpirvShaderTranslator.Translated;
import com.gtnewhorizons.angelica.glsm.shader.ZeroValues;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/**
 * Compat transformation for mod shaders running under core profile.
 *
 * <p>Handles:
 * <ul>
 *   <li>Matrix builtin replacement (gl_ModelViewMatrix, gl_ProjectionMatrix, etc.)</li>
 *   <li>Vertex attribute replacement (gl_Vertex, gl_Color, gl_MultiTexCoord0/1, gl_Normal)</li>
 *   <li>gl_TexCoord[N] varying array -> per-index in/out declarations</li>
 *   <li>Texture function renames (texture2D -> texture, etc.)</li>
 *   <li>Fragment output handling (gl_FragColor -> layout-qualified out declarations)</li>
 *   <li>Fog builtins (gl_Fog, gl_FogFragCoord)</li>
 *   <li>gl_FrontColor -> local variable in vertex shaders</li>
 *   <li>shadow2D/shadow2DLod -> texture/textureLod with vec4 wrapping</li>
 *   <li>Version upgrade to 330 core minimum</li>
 *   <li>Reserved word pre-parse renaming (texture-as-variable, sample, etc.)</li>
 * </ul>
 */
public class CompatShaderTransformer {

    private static final Logger LOGGER = LogManager.getLogger("CompatShaderTransformer");

    private static final String FRONT_COLOR = "angelica_FrontColor";
    private static final String FOG_FRAG_COORD = "angelica_FogFragCoord";
    private static final String TEX_COORD = "angelica_TexCoord";

    public static boolean isBuiltinVarying(String name) {
        return name.equals(FRONT_COLOR) || name.equals(FOG_FRAG_COORD)
            || name.startsWith(TEX_COORD) && name.length() > TEX_COORD.length() && Character.isDigit(name.charAt(TEX_COORD.length()));
    }

    private static final Pattern VERSION_PATTERN = Pattern.compile("#version[ \\t]+(\\d+)(?:[ \\t]+(\\w+))?");

    private static final Pattern DEFINE_PATTERN = Pattern.compile("^\\s*#\\s*define\\s+.+$", Pattern.MULTILINE);

    /** Compat builtins that trigger AST transformation. */
    private static final Set<String> COMPAT_BUILTINS = Set.of(
        "gl_ModelView", "gl_Projection", "gl_NormalMatrix", "gl_TextureMatrix",
        "gl_FragColor", "gl_Fog", "gl_FrontColor", "gl_Color",
        "gl_Vertex", "gl_MultiTexCoord", "gl_TexCoord", "gl_Normal", "ftransform",
        "texture2D", "texture3D", "texelFetch2D", "texelFetch3D", "textureSize2D",
        "shadow2D", "gl_FrontLightModelProduct",
        "gl_LightSource", "gl_FrontMaterial", "gl_FrontLightProduct"
    );

    private static final Pattern NEEDS_TRANSFORM_PATTERN = Pattern.compile(
        String.join("|", COMPAT_BUILTINS) + "|\\b(?:attribute|varying)\\b"
    );

    private static final Map<String, String> MATRIX_RENAMES = Map.of(
        "gl_ModelViewMatrix", "angelica_ModelViewMatrix",
        "gl_ModelViewMatrixInverse", "angelica_ModelViewMatrixInverse",
        "gl_ProjectionMatrix", "angelica_ProjectionMatrix",
        "gl_ProjectionMatrixInverse", "angelica_ProjectionMatrixInverse",
        "gl_NormalMatrix", "angelica_NormalMatrix"
    );

    private static final AtomicInteger dumpCounter = new AtomicInteger(0);

    private static final int CACHE_SIZE = 256;
    private record CacheKey(String source, boolean isFragment) {}

    private static final Map<CacheKey, String> cache = Collections.synchronizedMap(
        new LinkedHashMap<>(CACHE_SIZE, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<CacheKey, String> eldest) {
                return size() > CACHE_SIZE;
            }
    });

    private record EsCacheKey(String source, int glShaderType, boolean isFragment) {}
    private static final Map<EsCacheKey, Translated> esCache = Collections.synchronizedMap(
        new LinkedHashMap<>(CACHE_SIZE, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<EsCacheKey, Translated> eldest) {
                return size() > CACHE_SIZE;
            }
    });

    public static void clearCache() {
        cache.clear();
        esCache.clear();
    }

    public static void prewarm(String source, int glShaderType, boolean isFragment) {
        if (!RenderSystem.isGLES()) return;
        final EsCacheKey key = new EsCacheKey(source, glShaderType, isFragment);
        if (esCache.containsKey(key)) return;
        transform(source, glShaderType, isFragment);
    }

    /** Transform a mod shader for core profile; under GLES, also rewrites to ES 320. */
    public static String transform(String source, boolean isFragment) {
        return transform(source, isFragment ? GL20.GL_FRAGMENT_SHADER : GL20.GL_VERTEX_SHADER, isFragment).source();
    }

    /** Variant carrying the exact GL shader type so the GLES re-emit dispatches to the right shaderc kind (geometry/tess/compute). */
    public static Translated transform(String source, int glShaderType, boolean isFragment) {
        if (!source.isEmpty() && source.charAt(source.length() - 1) == '\0') {
            source = source.substring(0, source.length() - 1);
        }
        final boolean gles = RenderSystem.isGLES();

        if (gles) {
            final EsCacheKey esKey = new EsCacheKey(source, glShaderType, isFragment);
            final Translated esCached = esCache.get(esKey);
            if (esCached != null) {
                dumpShader(source, esCached.source(), isFragment, needsTransformation(source));
                return esCached;
            }
        }

        final boolean needsTransform = needsTransformation(source);
        String result;
        if (!needsTransform) {
            result = fixupVersion(source);
        } else {
            final CacheKey key = new CacheKey(source, isFragment);
            final String cached = cache.get(key);
            if (cached != null) {
                result = cached;
            } else {
                final ShaderDiskCache.Key dk = ShaderDiskCache.isEnabled() ? diskKey(source, isFragment) : null;
                final String disk = dk != null ? ShaderDiskCache.getString(dk) : null;
                if (disk != null) {
                    result = disk;
                    cache.put(key, result);
                } else {
                    try {
                        result = transformInternal(source, isFragment);
                        cache.put(key, result);
                        if (dk != null) ShaderDiskCache.putString(dk, result);
                    } catch (Exception e) {
                        GLStateManager.LOGGER.warn("CompatShaderTransformer: AST transformation failed, falling back to version fixup only", e);
                        result = fixupVersion(source);
                    }
                }
            }
        }

        if (gles) {
            final Translated translated;
            try {
                translated = translate(result, glShaderType);
            } catch (RuntimeException e) {
                dumpShader(source, result, isFragment, needsTransform);
                throw e;
            }
            esCache.put(new EsCacheKey(source, glShaderType, isFragment), translated);
            dumpShader(source, translated.source(), isFragment, needsTransform);
            return translated;
        }

        dumpShader(source, result, isFragment, needsTransform);
        return new Translated(result, Map.of());
    }

    private static int minGlslVersion() {
        return RENDER_BACKEND != null ? RENDER_BACKEND.getMinGLSLVersion() : 330;
    }

    static ShaderDiskCache.Key diskKey(String source, boolean isFragment) {
        return ShaderDiskCache.key("compat").str(source).b(isFragment).i(minGlslVersion());
    }

    public static boolean isCoreShader(String source) {
        final Matcher vm = VERSION_PATTERN.matcher(source);
        if (vm.find()) {
            final int version = Integer.parseInt(vm.group(1));
            return version >= 330 && "core".equals(vm.group(2));
        }
        return false;
    }

    private static boolean needsTransformation(String source) {
        if (isCoreShader(source)) return false;

        return NEEDS_TRANSFORM_PATTERN.matcher(source).find();
    }

    private static String transformInternal(String source, boolean isFragment) {
        final int declaredVersion = GlslTransformUtils.declaredVersion(source);
        final int targetVersion = Math.max(declaredVersion, minGlslVersion());

        // Pre-parse reserved word renaming - prevents ANTLR parse failures
        source = GlslTransformUtils.replaceTexture(source);
        source = GlslTransformUtils.renameReservedWords(source, targetVersion);

        final GlslTransformUtils.QuietParse parsed = GlslTransformUtils.parseBothQuiet(source);
        final Transformer transformer = new Transformer(parsed.full());

        injectMatrixUniforms(transformer, source);

        transformFog(transformer, isFragment, source);

        // gl_FrontLightModelProduct.sceneColor -> angelica_SceneColor uniform
        if (source.contains("gl_FrontLightModelProduct")) {
            transformer.injectVariable("uniform vec4 angelica_SceneColor;");
            transformer.replaceExpression("gl_FrontLightModelProduct.sceneColor", "angelica_SceneColor");
        }

        // gl_LightSource[i] -> struct + uniform array (both via injectFunction to keep struct before uniform)
        final boolean products = source.contains("gl_FrontLightProduct");
        if (products || source.contains("gl_LightSource")) {
            transformer.injectFunction("struct angelica_LightSourceParameters {"
                    + "vec4 ambient;vec4 diffuse;vec4 specular;vec4 position;vec4 halfVector;"
                    + "vec3 spotDirection;float spotExponent;float spotCutoff;float spotCosCutoff;"
                    + "float constantAttenuation;float linearAttenuation;float quadraticAttenuation;"
                    + "};");
            transformer.injectFunction("uniform angelica_LightSourceParameters angelica_LightSource[" + GLContextState.LIGHT_COUNT + "];");
            transformer.rename("gl_LightSource", "angelica_LightSource");
        }

        // gl_FrontMaterial -> struct + uniform (both via injectFunction to keep struct before uniform)
        if (products || source.contains("gl_FrontMaterial")) {
            transformer.injectFunction("struct angelica_MaterialParameters {"
                    + "vec4 emission;vec4 ambient;vec4 diffuse;vec4 specular;float shininess;"
                    + "};");
            transformer.injectFunction("uniform angelica_MaterialParameters angelica_FrontMaterial;");
            transformer.rename("gl_FrontMaterial", "angelica_FrontMaterial");
        }

        if (products) {
            transformer.injectFunction("struct angelica_LightProducts {vec4 ambient;vec4 diffuse;vec4 specular;};");
            transformer.injectFunction("angelica_LightProducts angelica_FrontLightProduct[" + GLContextState.LIGHT_COUNT + "];");
            transformer.rename("gl_FrontLightProduct", "angelica_FrontLightProduct");
            transformer.prependMain("for (int i = 0; i < " + GLContextState.LIGHT_COUNT + "; ++i) {"
                    + "angelica_FrontLightProduct[i] = angelica_LightProducts("
                    + "angelica_FrontMaterial.ambient * angelica_LightSource[i].ambient,"
                    + "angelica_FrontMaterial.diffuse * angelica_LightSource[i].diffuse,"
                    + "angelica_FrontMaterial.specular * angelica_LightSource[i].specular);}");
        }

        // gl_FrontColor (vertex) -> gl_Color (fragment) varying chain
        // Vertex side is unconditional: fragment may read gl_Color without vertex writing gl_FrontColor.
        // Uses angelica_ prefix to avoid colliding with user-declared varyings (e.g. "v_Color").
        if (!isFragment) {
            transformer.injectVariable("out vec4 " + FRONT_COLOR + ";");
            transformer.rename("gl_FrontColor", FRONT_COLOR);
            transformer.prependMain(FRONT_COLOR + " = vec4(1.0);");

            final FFPInputs ffp = FFPInputs.detect(source);
            assignVertexInputLocations(transformer, ffp);
            transformVertexAttributes(transformer, source, ffp);
        } else {
            if (source.contains("gl_Color")) {
                transformer.injectVariable("in vec4 " + FRONT_COLOR + ";");
                transformer.rename("gl_Color", FRONT_COLOR);
            }
        }

        // gl_TexCoord[N] varying array -> per-index in/out declarations
        final Set<Integer> texCoordIndices = new HashSet<>();
        transformer.renameArray("gl_TexCoord", TEX_COORD, texCoordIndices);
        for (Integer i : texCoordIndices) {
            final String qualifier = isFragment ? "in" : "out";
            transformer.injectVariable(qualifier + " vec4 " + TEX_COORD + i + ";");
        }

        // Fragment output handling + alpha test discard
        if (isFragment) {
            transformFragmentOutputs(transformer);
        }

        // texture-as-variable collision handling
        if (transformer.containsCall("texture") && transformer.hasVariable("texture")) {
            transformer.rename("texture", "gtexture");
        }
        if (transformer.hasVariable("angelica_renamed_texture")) {
            transformer.rename("angelica_renamed_texture", "gtexture");
        }

        transformer.renameFunctionCall(GlslTransformUtils.TEXTURE_RENAMES);

        transformer.renameAndWrapShadow("shadow2D", "texture");
        transformer.renameAndWrapShadow("shadow2DLod", "textureLod");

        final String versionDirective = "#version " + Math.max(declaredVersion, 330) + " core\n";
        final String extensions = VERSION_PATTERN.matcher(GlslTransformUtils.getFormattedShader(parsed.pre(), "")).replaceFirst("").trim();

        // Preserve #define directives
        final StringBuilder defines = new StringBuilder();
        final Matcher defineMatcher = DEFINE_PATTERN.matcher(source);
        while (defineMatcher.find()) {
            defines.append(defineMatcher.group().trim()).append('\n');
        }

        final String header = versionDirective + (extensions.isEmpty() ? "" : "\n" + extensions) + (defines.isEmpty() ? "" : "\n" + defines);
        final StringBuilder result = new StringBuilder();
        transformer.mutateTree(tree -> result.append(GlslTransformUtils.getFormattedShader(tree, header)));

        // Restore pre-parse renames
        String output = GlslTransformUtils.restoreReservedWords(result.toString());

        // Core profile: attribute -> in, varying -> out (vertex) / in (fragment)
        output = fixupQualifiers(output, isFragment);

        return output;
    }

    /**
     * Inject matrix uniforms and rename compat builtins.
     */
    private static void injectMatrixUniforms(Transformer transformer, String source) {
        transformer.injectVariable("uniform mat4 angelica_ModelViewMatrix;");
        transformer.injectVariable("uniform mat4 angelica_ModelViewMatrixInverse;");
        transformer.injectVariable("uniform mat4 angelica_ProjectionMatrix;");
        transformer.injectVariable("uniform mat4 angelica_ProjectionMatrixInverse;");
        transformer.injectVariable("uniform mat3 angelica_NormalMatrix;");
        transformer.injectVariable("uniform mat4 angelica_LightmapTextureMatrix;");
        if (source.contains("gl_TextureMatrix")) transformer.injectVariable("uniform mat4 iris_TextureMatrix;");

        transformer.rename(MATRIX_RENAMES);

        // Expression replacements
        transformer.replaceExpression("gl_ModelViewProjectionMatrix", "(angelica_ProjectionMatrix * angelica_ModelViewMatrix)");
        transformer.replaceExpression("gl_TextureMatrix[0]", "iris_TextureMatrix");
        transformer.replaceExpression("gl_TextureMatrix[1]", "angelica_LightmapTextureMatrix");
        transformer.replaceExpression(
                "gl_TextureMatrix",
                "mat4[8](iris_TextureMatrix, angelica_LightmapTextureMatrix, mat4(1.0), mat4(1.0), mat4(1.0), mat4(1.0), mat4(1.0), mat4(1.0))");
    }

    /**
     * Transform fragment outputs for core profile.
     */
    private static void transformFragmentOutputs(Transformer transformer) {
        if (transformer.containsCall("gl_FragColor")) {
            transformer.replaceExpression("gl_FragColor", "gl_FragData[0]");
        }

        final Set<Integer> found = new HashSet<>();
        transformer.renameArray("gl_FragData", "angelica_FragData", found);

        for (Integer i : found) {
            transformer.injectVariable("layout (location = " + i + ") out vec4 angelica_FragData" + i + ";");
        }

        // Core profile: GL_ALPHA_TEST is removed - inject runtime discard using GLSM-tracked alpha reference (uploaded by CompatUniformManager).
        if (found.contains(0)) {
            transformer.injectVariable("uniform float angelica_currentAlphaTest;");
            transformer.appendMain("if (angelica_FragData0.a <= angelica_currentAlphaTest) discard;");
        }
    }

    private static void transformFog(Transformer transformer, boolean isFragment, String source) {
        // Vertex side is unconditional: fragment may read gl_FogFragCoord without vertex writing it
        transformer.rename("gl_FogFragCoord", FOG_FRAG_COORD);
        if (!isFragment) {
            transformer.injectVariable("out float " + FOG_FRAG_COORD + ";");
            transformer.prependMain(FOG_FRAG_COORD + " = 0.0;");
        } else {
            if (source.contains("gl_FogFragCoord")) {
                transformer.injectVariable("in float " + FOG_FRAG_COORD + ";");
            }
        }

        transformer.rename("gl_Fog", "angelica_Fog");
        transformer.injectVariable("uniform float angelica_FogDensity;");
        transformer.injectVariable("uniform float angelica_FogStart;");
        transformer.injectVariable("uniform float angelica_FogEnd;");
        transformer.injectVariable("uniform vec4 angelica_FogColor;");
        transformer.injectFunction("struct angelica_FogParameters {vec4 color;float density;float start;float end;float scale;};");
        transformer.injectFunction("angelica_FogParameters angelica_Fog;");
        transformer.prependMain("angelica_Fog = angelica_FogParameters("
                + "angelica_FogColor, angelica_FogDensity, angelica_FogStart, angelica_FogEnd, "
                + "1.0 / (angelica_FogEnd - angelica_FogStart));");
    }

    /**
     * Replace removed FFP vertex attributes with explicit {@code in} declarations at core profile attribute locations.
     */
    private static void transformVertexAttributes(Transformer transformer, String source, FFPInputs ffp) {
        if (ffp.position()) {
            transformer.injectVariable("layout(location = 0) in vec4 angelica_Vertex;");
            transformer.rename("gl_Vertex", "angelica_Vertex");
        }
        // gl_Color in vertex shaders is the per-vertex color attribute, distinct from the fragment gl_Color (interpolated gl_FrontColor) handled above
        if (ffp.color()) {
            transformer.injectVariable("layout(location = 1) in vec4 angelica_Color;");
            transformer.rename("gl_Color", "angelica_Color");
        }
        if (ffp.uv0()) {
            transformer.injectVariable("layout(location = 2) in vec4 angelica_MultiTexCoord0;");
            transformer.rename("gl_MultiTexCoord0", "angelica_MultiTexCoord0");
        }
        if (ffp.uv1()) {
            transformer.injectVariable("layout(location = 3) in vec4 angelica_MultiTexCoord1;");
            transformer.rename("gl_MultiTexCoord1", "angelica_MultiTexCoord1");
        }
        for (int unit = 2; unit <= 3; unit++) {
            final String builtin = "gl_MultiTexCoord" + unit;
            if (!transformer.containsCall(builtin)) continue;
            transformer.injectVariable("uniform vec4 angelica_CurrentTexCoord" + unit + ";");
            transformer.rename(builtin, "angelica_CurrentTexCoord" + unit);
        }
        GlslTransformUtils.replaceGlMultiTexCoordBounded(transformer, 4, 7);
        if (ffp.normal()) {
            transformer.injectVariable("layout(location = 4) in vec3 angelica_Normal;");
            transformer.rename("gl_Normal", "angelica_Normal");
        }
        if (source.contains("ftransform")) {
            transformer.replaceExpression("ftransform()", "(angelica_ProjectionMatrix * angelica_ModelViewMatrix * angelica_Vertex)");
        }
    }

    private static final int MAX_VERTEX_ATTRIBS = 16;

    private record FFPInputs(boolean position, boolean color, boolean uv0, boolean uv1, boolean normal) {
        static FFPInputs detect(String source) {
            return new FFPInputs(
                source.contains("gl_Vertex") || source.contains("ftransform"),
                source.contains("gl_Color"),
                source.contains("gl_MultiTexCoord0"),
                source.contains("gl_MultiTexCoord1"),
                source.contains("gl_Normal"));
        }
    }

    /** Adaptation of Mesa's assign_attribute_or_color_locations */
    private static void assignVertexInputLocations(Transformer transformer, FFPInputs ffp) {
        int used = 0;
        if (ffp.position()) used |= 1 << Usage.POSITION.getAttributeLocation();
        if (ffp.color()) used |= 1 << Usage.COLOR.getAttributeLocation();
        if (ffp.uv0()) used |= 1 << Usage.PRIMARY_UV.getAttributeLocation();
        if (ffp.uv1()) used |= 1 << Usage.SECONDARY_UV.getAttributeLocation();
        if (ffp.normal()) used |= 1 << Usage.NORMAL.getAttributeLocation();

        record Input(String name, String baseType, String arraySuffix, int slots, int index) {}
        final List<Input> toAssign = new ArrayList<>();
        int index = 0;

        for (TerminalNode storage : transformer.collectStorage()) {
            final int tokenType = storage.getSymbol().getType();
            if (tokenType != GLSLLexer.ATTRIBUTE && tokenType != GLSLLexer.IN) continue;

            ParseTree node = storage.getParent();
            while (node != null && !(node instanceof GLSLParser.Single_declarationContext)) {
                node = node.getParent();
            }
            if (!(node instanceof GLSLParser.Single_declarationContext decl)) continue;
            if (decl.typeless_declaration() == null) continue;

            final GLSLParser.Type_specifierContext typeSpec = decl.fully_specified_type().type_specifier();
            final String baseType = GlslTransformUtils.getFormattedShader(typeSpec.type_specifier_nonarray(), "").trim();
            final int typeArraySlots = arraySlots(typeSpec.array_specifier());
            final String typeArray = arraySuffix(typeSpec.array_specifier());

            if (hasLayoutQualifier(decl)) {
                final int loc = explicitLocation(decl);
                final int slots = baseSlots(baseType) * typeArraySlots * arraySlots(decl.typeless_declaration().array_specifier());
                if (loc >= 0) used |= slotMask(slots) << loc;
                continue;
            }

            for (GLSLParser.Typeless_declarationContext d : ShaderIndex.declarators((GLSLParser.Init_declarator_listContext) decl.getParent())) {
                if (d.IDENTIFIER() == null) continue;
                final int slots = baseSlots(baseType) * typeArraySlots * arraySlots(d.array_specifier());
                final String arraySuffix = typeArray + arraySuffix(d.array_specifier());
                toAssign.add(new Input(d.IDENTIFIER().getText(), baseType, arraySuffix, slots, index++));
            }
        }

        toAssign.sort((a, b) -> a.slots() != b.slots() ? b.slots() - a.slots() : a.index() - b.index());

        for (Input in : toAssign) {
            final int loc = findAvailableSlots(used, in.slots());
            if (loc < 0) continue;
            used |= slotMask(in.slots()) << loc;
            transformer.removeVariable(in.name());
            transformer.variable = null;
            transformer.injectVariable("layout(location = " + loc + ") in " + in.baseType() + " " + in.name() + in.arraySuffix() + ";");
        }
    }

    private static String arraySuffix(GLSLParser.Array_specifierContext arraySpec) {
        return arraySpec != null ? GlslTransformUtils.getFormattedShader(arraySpec, "").trim() : "";
    }

    private static int arraySlots(GLSLParser.Array_specifierContext arraySpec) {
        if (arraySpec == null) return 1;
        int product = 1;
        for (GLSLParser.DimensionContext dim : arraySpec.dimension()) {
            if (dim.constant_expression() == null) continue;
            try {
                product *= Integer.decode(GlslTransformUtils.getFormattedShader(dim.constant_expression(), "").trim());
            } catch (NumberFormatException ignored) {}
        }
        return product;
    }

    private static int baseSlots(String type) {
        final String dims = type.startsWith("dmat") ? type.substring(4) : type.startsWith("mat") ? type.substring(3) : null;
        if (dims != null && !dims.isEmpty() && Character.isDigit(dims.charAt(0))) {
            return dims.charAt(0) - '0';
        }
        return 1;
    }

    private static int slotMask(int slots) {
        return (slots >= 32) ? -1 : (1 << slots) - 1;
    }

    private static int findAvailableSlots(int used, int needed) {
        if (needed <= 0) return -1;
        final int mask = slotMask(needed);
        for (int i = 0; i <= MAX_VERTEX_ATTRIBS - needed; i++) {
            if (((mask << i) & ~used) == (mask << i)) return i;
        }
        return -1;
    }

    private static int explicitLocation(GLSLParser.Single_declarationContext decl) {
        final GLSLParser.Layout_qualifier_idContext location = ShaderIndex.layoutQualifier(decl.fully_specified_type().type_qualifier(), "location");
        if (location == null || location.constant_expression() == null) return -1;
        try {
            return Integer.decode(GlslTransformUtils.getFormattedShader(location.constant_expression(), "").trim());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static boolean hasLayoutQualifier(GLSLParser.Single_declarationContext decl) {
        final GLSLParser.Type_qualifierContext qualifier = decl.fully_specified_type().type_qualifier();
        if (qualifier == null) return false;
        for (GLSLParser.Single_type_qualifierContext single : qualifier.single_type_qualifier()) {
            if (single.layout_qualifier() != null) return true;
        }
        return false;
    }

    private static void dumpShader(String original, String transformed, boolean isFragment, boolean wasTransformed) {
        final Path dir = SystemProperties.shaderDumpDir("compat");
        if (dir == null) return;
        final int id = dumpCounter.getAndIncrement();
        final String suffix = isFragment ? ".frag.glsl" : ".vert.glsl";
        try {
            Files.createDirectories(dir);
            // Capture caller info for identification
            final String caller = identifyCaller();
            final String header = "// Compat shader dump #" + id + " (" + (isFragment ? "fragment" : "vertex") + ")"
                + "\n// Transformed: " + wasTransformed
                + "\n// Caller: " + caller + "\n\n";
            Files.writeString(dir.resolve(id + "_original" + suffix), header + original, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve(id + "_transformed" + suffix), header + transformed, StandardCharsets.UTF_8);
        } catch (IOException e) {
            GLStateManager.LOGGER.warn("Failed to dump compat shader: {}", e.getMessage());
        }
    }

    private static String identifyCaller() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            final String cls = frame.getClassName();
            if (!cls.startsWith("com.gtnewhorizons.angelica.glsm.")
                && !cls.startsWith("java.")
                && !cls.equals("org.lwjgl.opengl.GL20")) {
                return cls + "." + frame.getMethodName() + ":" + frame.getLineNumber();
            }
        }
        return "unknown";
    }

    private static final Pattern ATTRIBUTE_PATTERN = Pattern.compile("\\battribute\\b");
    private static final Pattern VARYING_PATTERN = Pattern.compile("\\bvarying\\b");

    /** Replace legacy storage qualifiers removed in core profile. Safe on AST-serialized output (no comments). */
    public static String fixupQualifiers(String source, boolean isFragment) {
        source = ATTRIBUTE_PATTERN.matcher(source).replaceAll("in");
        source = VARYING_PATTERN.matcher(source).replaceAll(isFragment ? "in" : "out");
        return source;
    }

    /**
     * Generate a passthrough vertex shader for a fragment-only program.
     *
     * @param fragmentSource the transformed fragment shader source
     * @return a complete vertex shader source string
     */
    public static String generatePassthroughVertexShader(String fragmentSource) {
        final int version = Math.max(GlslTransformUtils.declaredVersion(fragmentSource), 330);
        final String declarations = GlslTransformUtils.withoutDirectives(fragmentSource);
        final PassthroughOutputs outputs = new PassthroughOutputs(new ShaderIndex(GlslTransformUtils.parseFullQuiet(declarations), declarations));
        return "#version " + version + " core\n"
            + (outputs.located && version < 410 ? "#extension GL_ARB_separate_shader_objects : require\n" : "")
            + "\nlayout(location = 0) in vec4 angelica_Vertex;\n"
            + "uniform mat4 angelica_ModelViewMatrix;\n"
            + "uniform mat4 angelica_ProjectionMatrix;\n"
            + outputs.inputs + outputs.declarations
            + "\nvoid main() {\n"
            + "  gl_Position = angelica_ProjectionMatrix * angelica_ModelViewMatrix * angelica_Vertex;\n"
            + outputs.assignments
            + "}\n";
    }

    private static final class PassthroughOutputs {
        private final ShaderIndex index;
        private final ConstantInts constants;
        private final ZeroValues zeros;
        private final Set<String> names = new HashSet<>();
        private final Set<String> structs = new HashSet<>();
        private final StringBuilder inputs = new StringBuilder();
        private final StringBuilder declarations = new StringBuilder();
        private final StringBuilder assignments = new StringBuilder();
        private boolean located;

        private PassthroughOutputs(ShaderIndex index) {
            this.index = index;
            this.constants = new ConstantInts(index);
            this.zeros = new ZeroValues(index, constants);
            for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
                if (declaration.LEFT_BRACE() != null) {
                    final String name = declaration.IDENTIFIER(0).getText();
                    if (ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "in") && !name.startsWith("gl_") && names.add(name)) {
                        addOrLeaveOut(name, () -> addBlock(declaration, name));
                    }
                } else if (declaration.init_declarator_list() != null) {
                    addVariables(declaration.init_declarator_list());
                }
            }
        }

        private void addVariables(GLSLParser.Init_declarator_listContext list) {
            final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
            if (!ShaderIndex.hasStorageQualifier(type.type_qualifier(), "in")) return;
            for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(list)) {
                final String name = declarator.IDENTIFIER().getText();
                if (!name.startsWith("gl_") && names.add(name)) addOrLeaveOut(name, () -> addVariable(type, declarator, name));
            }
        }

        private static void addOrLeaveOut(String name, Runnable add) {
            try {
                add.run();
            } catch (UnsupportedOperationException e) {
                LOGGER.warn("The generated vertex shader does not write fragment input '{}': {}", name, e.getMessage());
            }
        }

        private void addVariable(GLSLParser.Fully_specified_typeContext type, GLSLParser.Typeless_declarationContext declarator, String name) {
            final String base = zeros.typeName(type.type_specifier());
            final int[] sizes = zeros.sizes(declarator.array_specifier(), type.type_specifier().array_specifier());
            final String zero = zeros.zero(base, sizes);
            final StringBuilder declaration = appendMember(new StringBuilder(), type.type_qualifier(), base, name, sizes);
            final String builtin = sizes.length == 0 ? builtinValue(name, base) : null;
            addStruct(base);
            declarations.append(declaration).append('\n');
            assignments.append("  ").append(name).append(" = ").append(builtin != null ? builtin : zero).append(";\n");
        }

        private void addBlock(GLSLParser.DeclarationContext block, String name) {
            final List<String> memberAssignments = new ArrayList<>();
            ZeroValues.forEachField(block.struct_declaration_list(), (member, field) ->
                memberAssignments.add(field.IDENTIFIER().getText() + " = " + zeros.zero(zeros.typeName(member.type_specifier()), zeros.sizes(member, field))));
            final int[] sizes = zeros.sizes(block.array_specifier(), null);
            final StringBuilder declaration = appendQualifiers(new StringBuilder(), block.type_qualifier()).append(name).append(" { ");
            ZeroValues.forEachField(block.struct_declaration_list(), (member, field) -> appendField(declaration, member, field));
            declarations.append(declaration).append('}');
            if (block.IDENTIFIER().size() < 2) {
                declarations.append(";\n");
                for (String member : memberAssignments) assignments.append("  ").append(member).append(";\n");
                return;
            }
            ZeroValues.appendDimensions(declarations.append(' ').append(block.IDENTIFIER(1).getText()), sizes, 0).append(";\n");
            assignElements(block.IDENTIFIER(1).getText(), sizes, 0, memberAssignments);
        }

        private void appendField(StringBuilder out, GLSLParser.Struct_declarationContext member, GLSLParser.Struct_declaratorContext field) {
            final String base = zeros.typeName(member.type_specifier());
            addStruct(base);
            appendMember(out, member.type_qualifier(), base, field.IDENTIFIER().getText(), zeros.sizes(member, field)).append(' ');
        }

        private void assignElements(String element, int[] sizes, int dimension, List<String> memberAssignments) {
            if (dimension == sizes.length) {
                for (String member : memberAssignments) assignments.append("  ").append(element).append('.').append(member).append(";\n");
                return;
            }
            for (int i = 0; i < sizes[dimension]; i++) assignElements(element + "[" + i + "]", sizes, dimension + 1, memberAssignments);
        }

        private void addStruct(String name) {
            final GLSLParser.Struct_specifierContext struct = index.structs().get(name);
            if (struct == null || !structs.add(name)) return;
            final StringBuilder members = new StringBuilder();
            ZeroValues.forEachField(struct.struct_declaration_list(), (member, field) -> appendField(members, member, field));
            declarations.append("struct ").append(name).append(" { ").append(members).append("};\n");
        }

        private StringBuilder appendMember(StringBuilder out, GLSLParser.Type_qualifierContext qualifier, String type, String name, int[] sizes) {
            appendQualifiers(out, qualifier).append(type).append(' ').append(name);
            return ZeroValues.appendDimensions(out, sizes, 0).append(';');
        }

        private StringBuilder appendQualifiers(StringBuilder out, GLSLParser.Type_qualifierContext qualifier) {
            if (qualifier == null) return out;
            for (GLSLParser.Single_type_qualifierContext q : qualifier.single_type_qualifier()) {
                if (q.precision_qualifier() != null) continue;
                if (q.layout_qualifier() != null) appendLayout(out, q.layout_qualifier());
                else out.append("in".equals(q.getText()) ? "out" : q.getText()).append(' ');
            }
            return out;
        }

        private void appendLayout(StringBuilder out, GLSLParser.Layout_qualifierContext layout) {
            String separator = "layout(";
            for (GLSLParser.Layout_qualifier_idContext id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                final String name = id.getChild(0).getText();
                out.append(separator).append(name);
                separator = ", ";
                located |= "location".equals(name);
                if (id.constant_expression() == null) continue;
                final Integer value = constants.value(id.constant_expression());
                if (value == null) throw new UnsupportedOperationException("the " + name + " " + id.constant_expression().getText() + " of a stage input is not a constant expression");
                out.append(" = ").append(value);
            }
            out.append(") ");
        }

        private String builtinValue(String name, String type) {
            if (FOG_FRAG_COORD.equals(name)) return "float".equals(type) ? "abs((angelica_ModelViewMatrix * angelica_Vertex).z)" : null;
            final String swizzle = switch (type) {
                case "vec2" -> ".xy";
                case "vec3" -> ".xyz";
                case "vec4" -> "";
                default -> null;
            };
            if (swizzle == null) return null;
            final String value = switch (name) {
                case FRONT_COLOR -> {
                    inputs.append("layout(location = 1) in vec4 angelica_Color;\n");
                    yield "angelica_Color";
                }
                case TEX_COORD + 0 -> texCoord(0, Usage.PRIMARY_UV, "iris_TextureMatrix");
                case TEX_COORD + 1 -> texCoord(1, Usage.SECONDARY_UV, "angelica_LightmapTextureMatrix");
                case TEX_COORD + 2, TEX_COORD + 3 -> {
                    final String current = name.replace("angelica_", "angelica_Current");
                    inputs.append("uniform vec4 ").append(current).append(";\n");
                    yield current;
                }
                case TEX_COORD + 4, TEX_COORD + 5, TEX_COORD + 6, TEX_COORD + 7 -> GlslTransformUtils.UNSET_TEX_COORD;
                default -> null;
            };
            return value == null ? null : value + swizzle;
        }

        private String texCoord(int unit, Usage usage, String matrix) {
            inputs.append("layout(location = ").append(usage.getAttributeLocation()).append(") in vec4 angelica_MultiTexCoord").append(unit).append(";\n")
                .append("uniform mat4 ").append(matrix).append(";\n");
            return "(" + matrix + " * angelica_MultiTexCoord" + unit + ")";
        }
    }

    /** 330-core -> GLSL ES 320 via shaderc + SPIRV-Cross. Throws on shaderc failure. */
    public static String toGLES(String source, int glShaderType, boolean isFragment) {
        return translate(source, glShaderType).source();
    }

    private static Translated translate(String source, int glShaderType) {
        final Matcher m = VERSION_PATTERN.matcher(source);
        if (m.find() && "es".equalsIgnoreCase(m.group(2))) return new Translated(source, Map.of());
        if (glShaderType == 0) throw new IllegalArgumentException("toGLES requires a valid GL shader type");
        final Translated translated = SpirvShaderTranslator.glslToGlslEs(source, glShaderType, "compat");
        if (translated == null) {
            throw new IllegalStateException("SpirvShaderTranslator failed for shader kind 0x"
                + Integer.toHexString(glShaderType) + "; see preceding shaderc error + run/client/angelica_dumps/compat/");
        }
        return translated;
    }

    public static String toGLES(String source, boolean isFragment) {
        return toGLES(source, isFragment ? GL20.GL_FRAGMENT_SHADER : GL20.GL_VERTEX_SHADER, isFragment);
    }

    /** Ensure #version is at least 330 core, strip 'compatibility' profile. */
    private static String fixupVersion(String source) {
        final Matcher m = VERSION_PATTERN.matcher(source);
        if (!m.find()) {
            return "#version 330 core\n" + source;
        }

        final int version = Integer.parseInt(m.group(1));
        final String profile = m.group(2);

        if (version >= 330 && !"compatibility".equals(profile)) {
            if ("core".equals(profile)) return source;
            return m.replaceFirst("#version " + version + " core");
        }

        final int targetVersion = Math.max(version, 330);
        return m.replaceFirst("#version " + targetVersion + " core");
    }
}
