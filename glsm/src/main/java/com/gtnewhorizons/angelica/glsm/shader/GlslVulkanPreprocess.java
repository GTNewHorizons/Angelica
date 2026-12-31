package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class GlslVulkanPreprocess {

    private static final Logger LOGGER = LogManager.getLogger("GlslVulkanPreprocess");

    public static final String SAMPLER_RENAMED = "angelica_sampler_renamed";

    public static final String RESERVED_RENAMED_PREFIX = "angelica_renamed_";

    private static final Set<String> TARGET_RESERVED = Set.of(
        "try", "catch", "throw", "delete", "operator", "private", "protected", "friend", "virtual", "explicit",
        "mutable", "typename", "typeid", "register", "signed", "char", "auto", "nullptr", "constexpr", "decltype",
        "noexcept", "alignas", "alignof", "static_assert", "thread_local", "wchar_t", "char16_t", "char32_t",
        "const_cast", "dynamic_cast", "reinterpret_cast", "static_cast", "export",
        "and", "or", "xor", "bitand", "bitor", "compl", "and_eq", "or_eq", "xor_eq", "not_eq");

    public static final String INSTANCE_INDEX = "gl_InstanceIndex";
    public static final String INSTANCE_INDEX_FROM_ZERO = "(gl_InstanceIndex - gl_BaseInstance)";

    private static final Object2ObjectLinkedOpenHashMap<String, String> IDENTIFIER_RENAMES = identifierRenames();

    private static Object2ObjectLinkedOpenHashMap<String, String> identifierRenames() {
        final Object2ObjectLinkedOpenHashMap<String, String> renames = new Object2ObjectLinkedOpenHashMap<>();
        renames.put("sampler", SAMPLER_RENAMED);
        renames.put("gl_VertexID", "gl_VertexIndex");
        renames.put("gl_InstanceID", INSTANCE_INDEX);
        for (String reserved : TARGET_RESERVED) renames.put(reserved, RESERVED_RENAMED_PREFIX + reserved);
        return renames;
    }

    public static final String SAMPLERLESS_EXTENSION = "#extension GL_EXT_samplerless_texture_functions : require";

    public static final int TBO_SLOT_BASE = 32;
    public static final String BUFFER_TEXTURE_BLOCK_PREFIX = "_AngelicaTbo_";
    private static final String BUFFER_TEXTURE_ARRAY_PREFIX = "_angelica_tbo_";
    public static final String BUFFER_TEXTURE_COMPONENTS_PREFIX = "_angelica_tbocomp_";
    private static final String BUFFER_TEXTURE_FETCH_PREFIX = "_angelica_tbofetch_";
    public static final String BUFFER_TEXTURE_TYPE = "usamplerBuffer";
    private static final List<String> BUFFER_TEXTURE_FETCHES = List.of("texelFetch", "texelFetchBuffer");

    private static final Set<String> BOOL_TYPES = Set.of("bool", "bvec2", "bvec3", "bvec4");

    private static final int MAX_VS_INPUT_LOCATIONS = 16;

    private static final int CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<CacheKey, Result> CACHE = new Object2ObjectLinkedOpenHashMap<>();


    private GlslVulkanPreprocess() {}

    private record CacheKey(String source, int glShaderType, boolean sdlGpuTarget) {}
    public record Result(String rewrittenSource, Set<String> boolUniforms, Map<String, int[]> uniformDefaults, Set<String> explicitVsInputs, Map<String, UniformBlock> uniformBlocks) {}

    public record UniformBlock(String qualifierText, @Nullable String instanceName) {}

    /** Replace {@code [startIdx, stopIdx]} with {@code replacement}. */
    public record Edit(int startIdx, int stopIdx, String replacement) {}

    public static int startIdx(ParserRuleContext ctx) {
        return ctx.getStart().getStartIndex();
    }
    public static int stopIdx(ParserRuleContext ctx) {
        return ctx.getStop().getStopIndex();
    }

    /** Apply non-overlapping edits to the source in one pass. */
    public static String applyEdits(String src, List<Edit> edits) {
        if (edits.isEmpty()) return src;
        final List<Edit> sorted;
        if (edits.size() == 1) {
            sorted = edits;
        } else {
            sorted = new ArrayList<>(edits);
            sorted.sort(Comparator.comparingInt(Edit::startIdx).thenComparingInt(Edit::stopIdx));
        }
        final StringBuilder sb = new StringBuilder(src.length());
        int cursor = 0;
        for (Edit e : sorted) {
            if (e.startIdx < cursor) continue;
            sb.append(src, cursor, e.startIdx);
            sb.append(e.replacement);
            cursor = e.stopIdx + 1;
        }
        sb.append(src, cursor, src.length());
        return sb.toString();
    }

    /** Returns {@code null} on parse failure — callers treat that the same as a shaderc compile failure. */
    public static @Nullable Result run(String source, int glShaderType, String debugName, boolean sdlGpuTarget) {
        final CacheKey key = new CacheKey(source, glShaderType, sdlGpuTarget);
        synchronized (CACHE) {
            final Result hit = CACHE.getAndMoveToFirst(key);
            if (hit != null) return hit;
        }

        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            LOGGER.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }

        final List<Edit> edits = new ArrayList<>();
        final Metadata meta = collectEdits(new ShaderIndex(root, source), glShaderType, debugName, sdlGpuTarget, true, INSTANCE_INDEX, edits);

        final Result out = new Result(applyEdits(source, edits), meta.boolUniforms(), meta.uniformDefaults(), meta.explicitVsInputs(), meta.uniformBlocks());
        synchronized (CACHE) {
            CACHE.putAndMoveToFirst(key, out);
            while (CACHE.size() > CACHE_MAX) CACHE.removeLast();
        }
        return out;
    }

    /** An empty array in {@code uniformDefaults} is an initializer that could not be evaluated. */
    public record Metadata(Set<String> boolUniforms, Map<String, int[]> uniformDefaults, Set<String> explicitVsInputs, boolean needsSamplerless, Map<String, UniformBlock> uniformBlocks) {}

    public static Metadata collectEdits(ShaderIndex index, int glShaderType, String debugName, boolean sdlGpuTarget, boolean numberUnlocatedInputs, String instanceId, List<Edit> edits) {
        final boolean isVertex = glShaderType == GL20.GL_VERTEX_SHADER;
        final Set<String> bools = new HashSet<>();
        final Map<String, int[]> defaults = new HashMap<>();
        ConstantValues constants = null;
        Map<String, UniformBlock> uniformBlocks = Map.of();
        final Set<String> explicitInputs = new HashSet<>();
        final Set<String> readOnlyImages = new HashSet<>();
        List<String> bufferTextures = List.of();
        boolean needsSamplerless = false;

        int maxExplicitLoc = -1;
        final List<Integer> unlocatedVsInputStarts = new ArrayList<>();

        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            if (declaration.LEFT_BRACE() != null && ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "uniform")) {
                final GLSLParser.Type_qualifierContext blockQualifier = declaration.type_qualifier();
                final String qualifierText = index.source().substring(startIdx(blockQualifier), stopIdx(blockQualifier) + 1);
                final String instanceName = declaration.IDENTIFIER().size() > 1 ? declaration.IDENTIFIER(1).getText() : null;
                if (uniformBlocks.isEmpty()) uniformBlocks = new HashMap<>();
                uniformBlocks.put(declaration.IDENTIFIER(0).getText(), new UniformBlock(qualifierText, instanceName));
                continue;
            }
            final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
            if (list == null) continue;
            final GLSLParser.Single_declarationContext single = list.single_declaration();
            if (single == null || single.fully_specified_type() == null) continue;

            final GLSLParser.Fully_specified_typeContext fst = single.fully_specified_type();
            final GLSLParser.Type_qualifierContext tq = fst.type_qualifier();
            if (tq == null) continue;

            boolean hasUniform = false, hasIn = false, hasLocation = false, hasReadonly = false;
            int locValue = -1;
            int bindingValue = -1;
            for (GLSLParser.Single_type_qualifierContext stq : tq.single_type_qualifier()) {
                if (stq.storage_qualifier() != null) {
                    final String s = stq.storage_qualifier().getText();
                    if ("uniform".equals(s)) hasUniform = true;
                    else if ("in".equals(s)) hasIn = true;
                    else if ("readonly".equals(s)) hasReadonly = true;
                } else if (stq.layout_qualifier() != null) {
                    for (GLSLParser.Layout_qualifier_idContext id : stq.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                        if (id.IDENTIFIER() == null) continue;
                        final String qualifier = id.IDENTIFIER().getText();
                        if ("location".equals(qualifier)) {
                            hasLocation = true;
                            if (id.constant_expression() != null) {
                                try { locValue = Integer.parseInt(id.constant_expression().getText()); } catch (NumberFormatException ignored) {}
                            }
                        } else if ("binding".equals(qualifier) && id.constant_expression() != null) {
                            try { bindingValue = Integer.parseInt(id.constant_expression().getText()); } catch (NumberFormatException ignored) {}
                        }
                    }
                }
            }

            final String uniformType = sdlGpuTarget && hasUniform && fst.type_specifier() != null ? fst.type_specifier().getText() : "";
            if ((uniformType.equals("samplerBuffer") || uniformType.equals("isamplerBuffer")) && usedOutside(index, declaration, list)) {
                throw new UnsupportedOperationException("'" + debugName + "': " + uniformType + " " + ShaderIndex.declarators(list).get(0).getText()
                    + " is not supported on SDL GPU, which emulates buffer textures as uint storage buffers; declare it usamplerBuffer with a GL_R32UI, GL_RG32UI, GL_RGB32UI or GL_RGBA32UI buffer");
            }
            if (uniformType.equals(BUFFER_TEXTURE_TYPE)) {
                final StringBuilder blocks = new StringBuilder();
                for (GLSLParser.Typeless_declarationContext td : ShaderIndex.declarators(list)) {
                    if (td.IDENTIFIER() == null) continue;
                    final String name = td.IDENTIFIER().getText();
                    if (bufferTextures.isEmpty()) bufferTextures = new ArrayList<>();
                    if (!blocks.isEmpty()) blocks.append('\n');
                    appendBufferTexture(blocks, bufferTextures.size(), name);
                    bufferTextures.add(name);
                }
                edits.add(new Edit(startIdx(declaration), stopIdx(declaration), blocks.toString()));
                continue;
            }

            final boolean explicitInputDecl = isVertex && hasIn && hasLocation;
            final List<GLSLParser.Typeless_declarationContext> declarators = ShaderIndex.declarators(list);
            for (GLSLParser.Typeless_declarationContext td : declarators) {
                handleDeclarator(td, hasUniform, explicitInputDecl, explicitInputs, edits);
                if (hasUniform && td.IDENTIFIER() != null) addBools(td.IDENTIFIER().getText(), fst.type_specifier(), index, bools);
                if (hasUniform && td.initializer() != null) {
                    if (constants == null) constants = new ConstantValues(index);
                    collectDefault(td, fst.type_specifier(), declarators.size() == 1, constants, defaults, edits);
                }
            }

            if (!uniformType.isEmpty()) {
                if (separateTextureType(uniformType) != null) {
                    needsSamplerless = true;
                } else if (hasReadonly) {
                    final String asTexture = separateTextureTypeForImage(uniformType);
                    if (asTexture != null) {
                        needsSamplerless = true;
                        for (GLSLParser.Typeless_declarationContext td : declarators) {
                            if (td.IDENTIFIER() != null) readOnlyImages.add(td.IDENTIFIER().getText());
                        }
                        final String binding = bindingValue >= 0 ? "layout(binding = " + bindingValue + ") " : "";
                        edits.add(new Edit(startIdx(fst), stopIdx(fst), binding + "uniform " + asTexture));
                    }
                }
            }

            if (isVertex && hasIn) {
                if (hasLocation && locValue >= 0) {
                    if (locValue > maxExplicitLoc) maxExplicitLoc = locValue;
                } else if (!hasLocation) {
                    unlocatedVsInputStarts.add(list.getStart().getStartIndex());
                }
            }
        }

        for (String name : bufferTextures) {
            bufferTextureReadEdits(index, name, BUFFER_TEXTURE_FETCH_PREFIX + name + "(", null, debugName, 1, edits);
        }
        if (!readOnlyImages.isEmpty()) {
            rewriteReadOnlyImageCalls(index.callsTo("imageLoad"), "texelFetch", readOnlyImages, edits);
            rewriteReadOnlyImageCalls(index.callsTo("imageSize"), "textureSize", readOnlyImages, edits);
        }
        if (needsSamplerless) {
            addSamplerlessExtension(index, edits);
        }

        for (var it = IDENTIFIER_RENAMES.object2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
            final var rename = it.next();
            rename(index, rename.getKey(), rename.getValue().equals(INSTANCE_INDEX) ? instanceId : rename.getValue(), edits);
        }

        if (numberUnlocatedInputs && maxExplicitLoc >= 0 && !unlocatedVsInputStarts.isEmpty()) {
            int next = maxExplicitLoc + 1;
            int dropped = 0;
            for (int start : unlocatedVsInputStarts) {
                if (next >= MAX_VS_INPUT_LOCATIONS) { dropped++; continue; }
                edits.add(new Edit(start, start - 1, "layout(location = " + next + ") "));
                next++;
            }
            if (dropped > 0) {
                LOGGER.warn("'{}': dropped {} VS input location-conflict fixes (would exceed {} attribute slots)", debugName, dropped, MAX_VS_INPUT_LOCATIONS);
            }
        }

        return new Metadata(bools, defaults, explicitInputs, needsSamplerless, uniformBlocks);
    }

    private static void appendBufferTexture(StringBuilder out, int k, String name) {
        final String words = BUFFER_TEXTURE_ARRAY_PREFIX + name;
        out.append("layout(std430, binding = ").append(TBO_SLOT_BASE + k).append(") readonly buffer ")
            .append(BUFFER_TEXTURE_BLOCK_PREFIX).append(k).append('_').append(name).append(" { uint ").append(words).append("[]; };\n")
            .append("uniform uint ").append(BUFFER_TEXTURE_COMPONENTS_PREFIX).append(name).append(";\n")
            .append("uvec4 ").append(BUFFER_TEXTURE_FETCH_PREFIX).append(name).append("(int _angelica_i) { uint _angelica_c = max(").append(BUFFER_TEXTURE_COMPONENTS_PREFIX).append(name)
            .append(", 1u); uint _angelica_b = uint(_angelica_i) * _angelica_c; return uvec4(").append(words).append("[_angelica_b], _angelica_c > 1u ? ")
            .append(words).append("[_angelica_b + 1u] : 0u, _angelica_c > 2u ? ").append(words).append("[_angelica_b + 2u] : 0u, _angelica_c > 3u ? ")
            .append(words).append("[_angelica_b + 3u] : 1u); }");
    }

    public static String rewriteBufferTextureReads(String source, String sampler, String wordArray) {
        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        final List<Edit> edits = new ArrayList<>();
        bufferTextureReadEdits(index, sampler, "uvec4(" + wordArray + "[", "], 0u, 0u, 1u)", sampler, 0, edits);
        return applyEdits(source, edits);
    }

    private static void bufferTextureReadEdits(ShaderIndex index, String sampler, String callPrefix, @Nullable String closingParen, String debugName, int declarations, List<Edit> edits) {
        int rewritten = 0;
        for (String fetch : BUFFER_TEXTURE_FETCHES) {
            for (GLSLParser.Postfix_expressionContext call : index.callsTo(fetch)) {
                final GLSLParser.Function_call_parametersContext params = call.function_call_parameters();
                if (call.RIGHT_PAREN() == null || params == null || params.assignment_expression().size() != 2 || !sampler.equals(params.assignment_expression(0).getText())) continue;
                edits.add(new Edit(startIdx(call), startIdx(params.assignment_expression(1)) - 1, callPrefix));
                if (closingParen != null) {
                    final int rparen = call.RIGHT_PAREN().getSymbol().getStartIndex();
                    edits.add(new Edit(rparen, rparen, closingParen));
                }
                rewritten++;
            }
        }
        final int uses = index.occurrences(sampler).size() - declarations;
        if (uses != rewritten) {
            throw new UnsupportedOperationException("'" + debugName + "': buffer texture '" + sampler + "' is used " + (uses - rewritten) + " time(s) outside texelFetch, which storage-buffer emulation cannot express");
        }
    }

    private static boolean usedOutside(ShaderIndex index, GLSLParser.DeclarationContext declaration, GLSLParser.Init_declarator_listContext list) {
        for (GLSLParser.Typeless_declarationContext td : ShaderIndex.declarators(list)) {
            if (td.IDENTIFIER() == null) continue;
            for (Token tok : index.occurrences(td.IDENTIFIER().getText())) {
                if (tok.getStartIndex() < startIdx(declaration) || tok.getStartIndex() > stopIdx(declaration)) return true;
            }
        }
        return false;
    }

    public static String sourceName(String name) {
        if (SAMPLER_RENAMED.equals(name)) return "sampler";
        return name.startsWith(RESERVED_RENAMED_PREFIX) ? name.substring(RESERVED_RENAMED_PREFIX.length()) : name;
    }

    public static boolean renamesIdentifier(String name) {
        return IDENTIFIER_RENAMES.containsKey(name);
    }

    public static void addSamplerlessExtension(ShaderIndex index, List<Edit> edits) {
        final int versionEnd = index.directives().versionEnd();
        if (versionEnd >= 0) edits.add(new Edit(versionEnd, versionEnd - 1, "\n" + SAMPLERLESS_EXTENSION));
    }

    private static void rename(ShaderIndex index, String name, String replacement, List<Edit> edits) {
        for (Token tok : index.occurrences(name)) edits.add(new Edit(tok.getStartIndex(), tok.getStopIndex(), replacement));
    }

    static @Nullable String renameUserFunctions(String source) {
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            return null;
        }

        Object2IntOpenHashMap<String> prototypes = null;
        for (GLSLParser.External_declarationContext external : root.external_declaration()) {
            final GLSLParser.Function_prototypeContext prototype = ShaderIndex.prototype(external);
            final TerminalNode identifier = prototype == null ? null : prototype.IDENTIFIER();
            if (identifier == null) continue;
            final String name = identifier.getText();
            if ("main".equals(name)) continue;
            if (prototypes == null) prototypes = new Object2IntOpenHashMap<>();
            prototypes.addTo(name, 1);
        }
        if (prototypes == null) return null;

        final ShaderIndex index = new ShaderIndex(root, source);
        final Set<String> inDirectives = index.directives().identifiers();
        final List<Edit> edits = new ArrayList<>();
        for (Object2IntMap.Entry<String> prototype : prototypes.object2IntEntrySet()) {
            final String name = prototype.getKey();
            if (inDirectives.contains(name)) continue;
            if (index.occurrences(name).size() != prototype.getIntValue() + index.callsTo(name).size()) continue;
            rename(index, name, RESERVED_RENAMED_PREFIX + name, edits);
        }
        return edits.isEmpty() ? null : applyEdits(source, edits);
    }

    private static void rewriteReadOnlyImageCalls(List<GLSLParser.Postfix_expressionContext> calls, String replacement, Set<String> readOnlyImages, List<Edit> edits) {
        for (GLSLParser.Postfix_expressionContext call : calls) {
            if (call.RIGHT_PAREN() == null) continue;
            final GLSLParser.Function_call_parametersContext params = call.function_call_parameters();
            if (params == null || params.assignment_expression().isEmpty()) continue;
            if (!readOnlyImages.contains(params.assignment_expression(0).getText())) continue;

            final ParserRuleContext callee = (ParserRuleContext) call.getChild(0);
            edits.add(new Edit(startIdx(callee), stopIdx(callee), replacement));
            final int rparen = call.RIGHT_PAREN().getSymbol().getStartIndex();
            edits.add(new Edit(rparen, rparen - 1, ", 0"));
        }
    }

    public static void clearCache() {
        synchronized (CACHE) { CACHE.clear(); }
    }

    private static @Nullable String separateTextureTypeForImage(String typeText) {
        final String dim = switch (typeText) {
            case "image1D", "iimage1D", "uimage1D" -> "1D";
            case "image2D", "iimage2D", "uimage2D" -> "2D";
            case "image3D", "iimage3D", "uimage3D" -> "3D";
            default -> null;
        };
        return dim == null ? null : typeText.replace("image", "texture");
    }

    private static @Nullable String separateTextureType(String typeText) {
        return switch (typeText) {
            case "texture1D", "itexture1D", "utexture1D",
                 "texture2D", "itexture2D", "utexture2D",
                 "texture3D", "itexture3D", "utexture3D" -> typeText;
            default -> null;
        };
    }

    private static void handleDeclarator(GLSLParser.Typeless_declarationContext td, boolean hasUniform, boolean asInput, Set<String> inputs, List<Edit> edits) {
        if (td.IDENTIFIER() == null) return;
        final String name = td.IDENTIFIER().getText();
        if (asInput) inputs.add(name);
        if (hasUniform && td.EQUAL() != null && td.initializer() != null) {
            edits.add(new Edit(td.EQUAL().getSymbol().getStartIndex(), td.initializer().getStop().getStopIndex(), ""));
        }
    }

    private static void collectDefault(GLSLParser.Typeless_declarationContext td, GLSLParser.Type_specifierContext type, boolean soleDeclarator, ConstantValues constants, Map<String, int[]> defaults, List<Edit> edits) {
        final String name = td.IDENTIFIER().getText();
        final ConstantValues.Value value = constants.initialValue(type, td);
        defaults.put(IDENTIFIER_RENAMES.getOrDefault(name, name), value == null ? new int[0] : value.words());
        if (value == null) return;
        final GLSLParser.Array_specifierContext array = td.array_specifier() != null ? td.array_specifier() : soleDeclarator ? type.array_specifier() : null;
        if (array == null || array.dimension(0).constant_expression() != null) return;
        final int bracket = array.dimension(0).RIGHT_BRACKET().getSymbol().getStartIndex();
        edits.add(new Edit(bracket, bracket - 1, Integer.toString(value.type().length())));
    }

    private static void addBools(String name, @Nullable GLSLParser.Type_specifierContext type, ShaderIndex index, Set<String> bools) {
        final GLSLParser.Type_specifier_nonarrayContext base = type == null ? null : type.type_specifier_nonarray();
        if (base == null) return;
        if (BOOL_TYPES.contains(base.getText())) {
            bools.add(name);
            return;
        }
        final GLSLParser.Struct_specifierContext struct = base.struct_specifier() != null ? base.struct_specifier() : index.structs().get(base.getText());
        if (struct == null || struct.struct_declaration_list() == null) return;
        for (GLSLParser.Struct_declarationContext member : struct.struct_declaration_list().struct_declaration()) {
            if (member.struct_declarator_list() == null) continue;
            for (GLSLParser.Struct_declaratorContext field : member.struct_declarator_list().struct_declarator()) {
                if (field.IDENTIFIER() != null) addBools(name + "." + field.IDENTIFIER().getText(), member.type_specifier(), index, bools);
            }
        }
    }
}
