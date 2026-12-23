package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.UniformBlock;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spvc;
import org.lwjgl.util.spvc.SpvcReflectedResource;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.taumc.glsl.grammar.GLSLParser;
import org.taumc.glsl.grammar.GLSLParserBaseListener;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.memFree;

/** GLSL 330 core -> SPIR-V -> GLSL ES 320 via shaderc + SPIRV-Cross */
@Lwjgl3Aware
public final class SpirvShaderTranslator {

    private static final Logger LOGGER = LogManager.getLogger("SpirvShaderTranslator");

    private static final int SPV_DECORATION_LOCATION = 30;
    private static final int SPV_DECORATION_BINDING = 33;

    private SpirvShaderTranslator() {}

    public record Translated(String source, Map<String, int[]> uniformDefaults) {}

    public static @Nullable Translated glslToGlslEs(String source, int glShaderType, String debugName) {
        final int shaderKind = shaderKindForGlType(glShaderType);
        if (shaderKind < 0) {
            LOGGER.warn("Unknown GL shader type 0x{} for '{}' - skipping SPIR-V translation", Integer.toHexString(glShaderType), debugName);
            return null;
        }

        final String resolved = SpirvCompiler.preprocess(source, shaderKind, debugName, SpirvCompiler.Options.vulkanRelaxed());
        final GlslVulkanPreprocess.Result pre = GlslVulkanPreprocess.run(resolved != null ? resolved : source, glShaderType, debugName, false);
        if (pre == null) return null;

        final SpirvCompiler.Result cr = SpirvCompiler.compile(pre.rewrittenSource(), shaderKind, debugName, SpirvCompiler.Options.vulkanRelaxed());
        if (cr.spirv() == null) {
            final String firstErr = cr.error() == null ? "(no error)" : cr.error().split("\\R", 2)[0];
            LOGGER.error("shaderc failed for '{}' (kind=0x{}): {} (dumped to {})", debugName, Integer.toHexString(shaderKind), firstErr, cr.dumpPath() == null ? "<dump failed>" : cr.dumpPath());
            return null;
        }
        try {
            final String emitted = emitGlslEs(cr.spirv(), debugName, glShaderType, pre.explicitVsInputs());
            if (emitted == null) return null;
            final String es = postProcessEsOutput(emitted, pre.boolUniforms(), pre.uniformBlocks());
            return es == null ? null : new Translated(es, pre.uniformDefaults());
        } finally {
            memFree(cr.spirv());
        }
    }

    private static @Nullable String postProcessEsOutput(String glslEs, Set<String> boolUniformNames, Map<String, UniformBlock> uniformBlocks) {
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(glslEs);
        } catch (Exception e) {
            LOGGER.error("Failed to parse spvc ES output for post-processing: {}", e.getMessage());
            return null;
        }

        final BlockFinder finder = new BlockFinder(glslEs, uniformBlocks);
        ParseTreeWalker.DEFAULT.walk(finder, root);

        final List<Edit> edits = new ArrayList<>();
        BlockInfo defaultBlock = null;
        Set<String> scalarBools = Set.of();
        final Map<String, Set<String>> bareMembersByVar = new HashMap<>();
        for (BlockInfo block : finder.blocks) {
            final String structReplacement;
            if (block.source == null) {
                defaultBlock = block;
                scalarBools = scalarBools(block.members, boolUniformNames);
                structReplacement = buildLooseUniforms(block.members, scalarBools);
                bareMembersByVar.put(block.varName, block.memberNames());
            } else if (block.source.instanceName() == null) {
                structReplacement = block.source.qualifierText() + " " + block.structName + " " + block.body + ";";
                bareMembersByVar.put(block.varName, block.memberNames());
            } else {
                structReplacement = block.source.qualifierText() + " " + block.structName + " " + block.body + " " + block.declaratorText + ";";
            }
            edits.add(new Edit(startIdx(block.structExternalDecl), stopIdx(block.structExternalDecl), structReplacement));
            edits.add(new Edit(startIdx(block.uniformExternalDecl), stopIdx(block.uniformExternalDecl), ""));
        }

        final Set<String> defaultMembers = defaultBlock == null ? Set.of() : bareMembersByVar.get(defaultBlock.varName);
        final UseSiteRewriter rewriter = new UseSiteRewriter(defaultBlock, defaultMembers, scalarBools, bareMembersByVar, edits);
        ParseTreeWalker.DEFAULT.walk(rewriter, root);

        return GlslVulkanPreprocess.applyEdits(glslEs, edits);
    }

    private record BlockInfo(String structName, @Nullable UniformBlock source, ParserRuleContext structExternalDecl, String body, List<MemberInfo> members, ParserRuleContext uniformExternalDecl, String varName, String declaratorText) {
        Set<String> memberNames() {
            final Set<String> names = new HashSet<>();
            for (MemberInfo m : members) names.add(m.name);
            return names;
        }
    }

    private record MemberInfo(String typePrefix, String name) {}

    private static Set<String> scalarBools(List<MemberInfo> members, Set<String> boolUniformNames) {
        final Set<String> names = new HashSet<>();
        for (MemberInfo m : members) {
            if ((m.typePrefix.equals("uint") || m.typePrefix.endsWith(" uint")) && boolUniformNames.contains(m.name)) names.add(m.name);
        }
        return names;
    }

    private static String buildLooseUniforms(List<MemberInfo> members, Set<String> boolNames) {
        final StringBuilder sb = new StringBuilder();
        for (MemberInfo m : members) {
            if (boolNames.contains(m.name)) {
                sb.append("uniform bool ").append(m.name).append(";\n");
            } else {
                sb.append("uniform ").append(m.typePrefix).append(' ').append(m.name).append(";\n");
            }
        }
        if (!sb.isEmpty() && sb.charAt(sb.length() - 1) == '\n') sb.deleteCharAt(sb.length() - 1);
        return sb.toString();
    }

    private static boolean isDefaultBlockStruct(String structName) {
        return structName.startsWith("_RESERVED_IDENTIFIER_FIXUP_") && structName.endsWith("DefaultUniformBlock");
    }

    private static final class BlockFinder extends GLSLParserBaseListener {
        private record PendingStruct(@Nullable UniformBlock source, ParserRuleContext externalDecl, String body, List<MemberInfo> members) {}

        private final String glslEs;
        private final Map<String, UniformBlock> sourceBlocks;
        private final Map<String, PendingStruct> pending = new HashMap<>();
        final List<BlockInfo> blocks = new ArrayList<>();

        BlockFinder(String glslEs, Map<String, UniformBlock> sourceBlocks) {
            this.glslEs = glslEs;
            this.sourceBlocks = sourceBlocks;
        }

        @Override
        public void enterStruct_specifier(GLSLParser.Struct_specifierContext ctx) {
            final TerminalNode id = ctx.IDENTIFIER();
            if (id == null) return;
            final String idText = id.getText();
            final UniformBlock source = sourceBlocks.get(idText);
            if (source == null && !isDefaultBlockStruct(idText)) return;

            final List<MemberInfo> members = source != null && source.instanceName() != null ? List.of() : collectMembers(ctx);
            final String body = glslEs.substring(ctx.LEFT_BRACE().getSymbol().getStartIndex(), ctx.RIGHT_BRACE().getSymbol().getStopIndex() + 1);
            pending.putIfAbsent(idText, new PendingStruct(source, findExternalDeclaration(ctx), body, members));
        }

        private static List<MemberInfo> collectMembers(GLSLParser.Struct_specifierContext ctx) {
            final List<MemberInfo> members = new ArrayList<>();
            for (GLSLParser.Struct_declarationContext sd : ctx.struct_declaration_list().struct_declaration()) {
                final StringBuilder typePrefix = new StringBuilder();
                if (sd.type_qualifier() != null) typePrefix.append(textWithSpaces(sd.type_qualifier())).append(' ');
                typePrefix.append(textWithSpaces(sd.type_specifier()));

                for (GLSLParser.Struct_declaratorContext decl : sd.struct_declarator_list().struct_declarator()) {
                    final String arraySuffix = decl.array_specifier() == null ? "" : decl.array_specifier().getText();
                    members.add(new MemberInfo(typePrefix + arraySuffix, decl.IDENTIFIER().getText()));
                }
            }
            return members;
        }

        @Override
        public void enterInit_declarator_list(GLSLParser.Init_declarator_listContext ctx) {
            if (pending.isEmpty()) return;
            final GLSLParser.Single_declarationContext single = ctx.single_declaration();
            if (single == null || single.typeless_declaration() == null) return;
            final GLSLParser.Fully_specified_typeContext fst = single.fully_specified_type();
            if (fst == null || !ShaderIndex.hasStorageQualifier(fst.type_qualifier(), "uniform")) return;

            if (fst.type_specifier() == null || fst.type_specifier().type_specifier_nonarray() == null) return;
            final GLSLParser.Type_specifier_nonarrayContext ts = fst.type_specifier().type_specifier_nonarray();
            if (ts.type_name() == null) return;
            final String structName = ts.type_name().getText();
            final PendingStruct struct = pending.remove(structName);
            if (struct == null) return;

            final GLSLParser.Typeless_declarationContext declarator = single.typeless_declaration();
            final String declaratorText = glslEs.substring(startIdx(declarator), stopIdx(declarator) + 1);
            blocks.add(new BlockInfo(structName, struct.source, struct.externalDecl, struct.body, struct.members,
                findExternalDeclaration(ctx), declarator.IDENTIFIER().getText(), declaratorText));
        }

        private static String textWithSpaces(ParseTree tree) {
            final StringBuilder sb = new StringBuilder();
            appendTextWithSpaces(tree, sb);
            return sb.toString().trim();
        }

        private static void appendTextWithSpaces(ParseTree tree, StringBuilder sb) {
            if (tree instanceof TerminalNode) {
                if (!sb.isEmpty() && sb.charAt(sb.length() - 1) != ' ') sb.append(' ');
                sb.append(tree.getText());
                return;
            }
            for (int i = 0; i < tree.getChildCount(); i++) {
                appendTextWithSpaces(tree.getChild(i), sb);
            }
        }
    }

    private static ParserRuleContext findExternalDeclaration(ParserRuleContext ctx) {
        ParseTree cur = ctx;
        while (cur != null && !(cur instanceof GLSLParser.External_declarationContext)) {
            cur = cur.getParent();
        }
        return (ParserRuleContext) cur;
    }

    private static final class UseSiteRewriter extends GLSLParserBaseListener {
        private final @Nullable BlockInfo block;
        private final Set<String> boolNames;
        private final Map<String, Set<String>> bareMembersByVar;
        private final List<Edit> edits;
        private final Set<String> memberNames;

        UseSiteRewriter(@Nullable BlockInfo block, Set<String> memberNames, Set<String> boolNames, Map<String, Set<String>> bareMembersByVar, List<Edit> edits) {
            this.block = block;
            this.memberNames = memberNames;
            this.boolNames = boolNames;
            this.bareMembersByVar = bareMembersByVar;
            this.edits = edits;
        }

        @Override
        public void enterBinary_expression(GLSLParser.Binary_expressionContext ctx) {
            if (ctx.getChildCount() != 3) return;
            final ParseTree opNode = ctx.getChild(1);
            if (!(opNode instanceof TerminalNode op)) return;
            final String opText = op.getText();
            final boolean isNe = "!=".equals(opText);
            final boolean isEq = "==".equals(opText);
            if (!isNe && !isEq) return;

            final ParseTree rhs = ctx.getChild(2);
            if (!"0u".equals(rhs.getText())) return;

            final ParseTree lhs = ctx.getChild(0);
            final String nameIfBool = resolveBoolOperand(lhs);
            if (nameIfBool == null) return;

            final String replacement = isNe ? nameIfBool : "!" + nameIfBool;
            edits.add(new Edit(startIdx(ctx), stopIdx(ctx), replacement));
        }

        @Override
        public void enterPostfix_expression(GLSLParser.Postfix_expressionContext ctx) {
            if (ctx.type_specifier() != null && ctx.LEFT_PAREN() != null
                    && "bool".equals(ctx.type_specifier().getText())
                    && ctx.function_call_parameters() != null
                    && ctx.function_call_parameters().assignment_expression() != null
                    && ctx.function_call_parameters().assignment_expression().size() == 1) {
                final String nameIfBool = resolveBoolOperand(ctx.function_call_parameters().assignment_expression(0));
                if (nameIfBool != null) {
                    edits.add(new Edit(startIdx(ctx), stopIdx(ctx), nameIfBool));
                    return;
                }
            }

            if (ctx.getChildCount() == 3 && ctx.DOT() != null && ctx.field_selection() != null) {
                final Set<String> bareMembers = bareMembersByVar.get(ctx.getChild(0).getText());
                if (bareMembers != null) {
                    final String member = ctx.field_selection().getText();
                    if (bareMembers.contains(member) && !coveredByAncestorBoolCompare(ctx)) {
                        edits.add(new Edit(startIdx(ctx), stopIdx(ctx), member));
                    }
                }
            }
        }

        private @Nullable String resolveBoolOperand(ParseTree operand) {
            final String text = operand.getText();
            if (boolNames.contains(text)) return text;
            if (block != null && text.startsWith(block.varName + ".")) {
                final String member = text.substring(block.varName.length() + 1);
                if (boolNames.contains(member) && memberNames.contains(member)) return member;
            }
            return null;
        }

        private boolean coveredByAncestorBoolCompare(GLSLParser.Postfix_expressionContext ctx) {
            final int start = startIdx(ctx), stop = stopIdx(ctx);
            for (Edit e : edits) {
                if (e.startIdx() <= start && stop <= e.stopIdx() && e.stopIdx() > stop) return true;
            }
            return false;
        }
    }

    private static @Nullable String emitGlslEs(ByteBuffer spirv, String debugName, int glShaderType, Set<String> explicitVsInputs) {
        try (MemoryStack stack = stackPush()) {
            final PointerBuffer pContext = stack.pointers(0);
            if (Spvc.spvc_context_create(pContext) != Spvc.SPVC_SUCCESS) {
                LOGGER.error("spvc_context_create failed for '{}'", debugName);
                return null;
            }
            final long ctx = pContext.get(0);
            try {
                final IntBuffer spirvWords = spirv.asIntBuffer();
                final PointerBuffer pIr = stack.pointers(0);
                if (Spvc.spvc_context_parse_spirv(ctx, spirvWords, spirvWords.remaining(), pIr) != Spvc.SPVC_SUCCESS) {
                    LOGGER.error("spvc_context_parse_spirv failed for '{}': {}", debugName, lastSpvcError(ctx));
                    return null;
                }
                final PointerBuffer pCompiler = stack.pointers(0);
                if (Spvc.spvc_context_create_compiler(ctx, Spvc.SPVC_BACKEND_GLSL, pIr.get(0), Spvc.SPVC_CAPTURE_MODE_TAKE_OWNERSHIP, pCompiler) != Spvc.SPVC_SUCCESS) {
                    LOGGER.error("spvc_context_create_compiler(GLSL) failed for '{}': {}", debugName, lastSpvcError(ctx));
                    return null;
                }
                final long compiler = pCompiler.get(0);

                final PointerBuffer pOptions = stack.pointers(0);
                if (Spvc.spvc_compiler_create_compiler_options(compiler, pOptions) != Spvc.SPVC_SUCCESS) {
                    LOGGER.error("spvc_compiler_create_compiler_options failed for '{}': {}", debugName, lastSpvcError(ctx));
                    return null;
                }
                final long options = pOptions.get(0);
                Spvc.spvc_compiler_options_set_uint(options, Spvc.SPVC_COMPILER_OPTION_GLSL_VERSION, 320);
                Spvc.spvc_compiler_options_set_bool(options, Spvc.SPVC_COMPILER_OPTION_GLSL_ES, true);
                Spvc.spvc_compiler_options_set_bool(options, Spvc.SPVC_COMPILER_OPTION_GLSL_EMIT_UNIFORM_BUFFER_AS_PLAIN_UNIFORMS, true);
                if (Spvc.spvc_compiler_install_compiler_options(compiler, options) != Spvc.SPVC_SUCCESS) {
                    LOGGER.error("spvc_compiler_install_compiler_options failed for '{}': {}", debugName, lastSpvcError(ctx));
                    return null;
                }

                applyResourceDecorationFixups(ctx, compiler, glShaderType, explicitVsInputs, debugName);

                final PointerBuffer pSource = stack.pointers(0);
                if (Spvc.spvc_compiler_compile(compiler, pSource) != Spvc.SPVC_SUCCESS) {
                    LOGGER.error("spvc_compiler_compile failed for '{}': {}", debugName, lastSpvcError(ctx));
                    return null;
                }
                final long sourcePtr = pSource.get(0);
                if (sourcePtr == 0L) {
                    LOGGER.error("spvc_compiler_compile returned NULL source for '{}'", debugName);
                    return null;
                }

                return MemoryUtil.memUTF8(sourcePtr);
            } finally {
                Spvc.spvc_context_destroy(ctx);
            }
        }
    }

    private static void applyResourceDecorationFixups(long ctx, long compiler, int glShaderType, Set<String> explicitVsInputs, String debugName) {
        if (glShaderType == GL20.GL_VERTEX_SHADER) {
            unsetDecorationForResourceType(ctx, compiler, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, SPV_DECORATION_LOCATION, null, debugName);
            unsetDecorationForResourceType(ctx, compiler, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, SPV_DECORATION_LOCATION, explicitVsInputs, debugName);
        } else if (glShaderType == GL20.GL_FRAGMENT_SHADER) {
            unsetDecorationForResourceType(ctx, compiler, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, SPV_DECORATION_LOCATION, null, debugName);
        } else if (glShaderType == GL32.GL_GEOMETRY_SHADER || glShaderType == GL40.GL_TESS_CONTROL_SHADER || glShaderType == GL40.GL_TESS_EVALUATION_SHADER) {
            unsetDecorationForResourceType(ctx, compiler, Spvc.SPVC_RESOURCE_TYPE_STAGE_OUTPUT, SPV_DECORATION_LOCATION, null, debugName);
            unsetDecorationForResourceType(ctx, compiler, Spvc.SPVC_RESOURCE_TYPE_STAGE_INPUT, SPV_DECORATION_LOCATION, null, debugName);
        }

        if (glShaderType != GL43.GL_COMPUTE_SHADER) {
            for (int resourceType : BINDING_STRIP_RESOURCE_TYPES) {
                unsetDecorationForResourceType(ctx, compiler, resourceType, SPV_DECORATION_BINDING, null, debugName);
            }
        }
    }

    private static final int[] BINDING_STRIP_RESOURCE_TYPES = {
            Spvc.SPVC_RESOURCE_TYPE_UNIFORM_BUFFER,
            Spvc.SPVC_RESOURCE_TYPE_SAMPLED_IMAGE,
            Spvc.SPVC_RESOURCE_TYPE_SEPARATE_IMAGE,
            Spvc.SPVC_RESOURCE_TYPE_SEPARATE_SAMPLERS,
            Spvc.SPVC_RESOURCE_TYPE_STORAGE_IMAGE,
    };

    private static void unsetDecorationForResourceType(long ctx, long compiler, int resourceType, int decoration, Set<String> preserve, String debugName) {
        try (MemoryStack stack = stackPush()) {
            final PointerBuffer pResources = stack.pointers(0);
            if (Spvc.spvc_compiler_create_shader_resources(compiler, pResources) != Spvc.SPVC_SUCCESS) {
                LOGGER.warn("spvc_compiler_create_shader_resources failed for '{}': {}", debugName, lastSpvcError(ctx));
                return;
            }
            final long resources = pResources.get(0);

            final PointerBuffer pList = stack.pointers(0);
            final PointerBuffer pCount = stack.pointers(0);
            if (Spvc.spvc_resources_get_resource_list_for_type(resources, resourceType, pList, pCount) != Spvc.SPVC_SUCCESS) {
                LOGGER.warn("spvc_resources_get_resource_list_for_type failed for '{}': {}", debugName, lastSpvcError(ctx));
                return;
            }
            final long listAddr = pList.get(0);
            final long count = pCount.get(0);
            if (listAddr == 0L || count <= 0L) return;

            final SpvcReflectedResource.Buffer list = SpvcReflectedResource.create(listAddr, (int) count);
            for (int i = 0; i < list.remaining(); i++) {
                final SpvcReflectedResource res = list.get(i);
                if (preserve != null) {
                    final String name = res.nameString();
                    if (name != null && preserve.contains(name)) continue;
                }
                Spvc.spvc_compiler_unset_decoration(compiler, res.id(), decoration);
            }
        }
    }

    private static String lastSpvcError(long ctx) {
        final String msg = Spvc.spvc_context_get_last_error_string(ctx);
        return msg == null || msg.isEmpty() ? "(no error message)" : msg;
    }

    private static int shaderKindForGlType(int glShaderType) {
        return switch (glShaderType) {
            case GL20.GL_VERTEX_SHADER -> Shaderc.shaderc_vertex_shader;
            case GL20.GL_FRAGMENT_SHADER -> Shaderc.shaderc_fragment_shader;
            case GL32.GL_GEOMETRY_SHADER -> Shaderc.shaderc_geometry_shader;
            case GL40.GL_TESS_CONTROL_SHADER -> Shaderc.shaderc_tess_control_shader;
            case GL40.GL_TESS_EVALUATION_SHADER -> Shaderc.shaderc_tess_evaluation_shader;
            case GL43.GL_COMPUTE_SHADER -> Shaderc.shaderc_compute_shader;
            default -> -1;
        };
    }
}
