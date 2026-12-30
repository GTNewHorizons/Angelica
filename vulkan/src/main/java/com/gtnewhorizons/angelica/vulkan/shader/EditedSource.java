package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.ZeroValues;
import com.gtnewhorizons.angelica.spirv.link.UnwrittenInputs;
import com.gtnewhorizons.angelica.spirv.transform.ClipZRemap;
import com.gtnewhorizons.angelica.vulkan.shader.InterfaceVariable.Placed;
import org.antlr.v4.runtime.ParserRuleContext;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

final class EditedSource {

    private static final String UNWRITTEN_BLOCK_PREFIX = "angelica_unwritten_";

    private final ShaderType stage;
    private final ShaderIndex index;
    private final ZeroValues zeros;
    private final List<Edit> edits = new ArrayList<>();

    private EditedSource(ShaderType stage, ShaderIndex index) {
        this.stage = stage;
        this.index = index;
        this.zeros = new ZeroValues(index, new ConstantInts(index));
    }

    static EditedSource preprocess(String source, ShaderType stage) {
        return new EditedSource(stage, UnwrittenInputs.index(source, stage));
    }

    String apply() {
        return GlslVulkanPreprocess.applyEdits(index.source(), edits);
    }

    private static List<GLSLParser.DimensionContext> dimensions(GLSLParser.@Nullable Array_specifierContext declarator, GLSLParser.@Nullable Array_specifierContext type) {
        final List<GLSLParser.DimensionContext> dimensions = new ArrayList<>(2);
        if (declarator != null) dimensions.addAll(declarator.dimension());
        if (type != null) dimensions.addAll(type.dimension());
        return dimensions;
    }

    private static String layout(int location, int component) {
        return "layout(location = " + location + (component == 0 ? "" : ", component = " + component) + ") ";
    }

    boolean remapClipZ() {
        return ClipZRemap.collectEdits(index, stage, edits);
    }

    void rewriteInputs(Set<String> unwritten, Map<String, Placed> newComponents) {
        final Set<String> zeroed = new HashSet<>(unwritten);
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            if (declaration.LEFT_BRACE() != null) {
                if (!ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "in") || !unwritten.contains(declaration.IDENTIFIER(0).getText())) continue;
                addNames(declaration, zeroed);
                replace(declaration, zeroBlock(declaration));
            } else if (declaration.init_declarator_list() != null) {
                rewriteVariables(declaration, declaration.init_declarator_list(), unwritten, newComponents);
            }
        }
        if (!unwritten.isEmpty()) UnwrittenInputs.dropInterpolation(index, zeroed, edits);
    }

    private static void addNames(GLSLParser.DeclarationContext block, Set<String> names) {
        if (block.IDENTIFIER().size() > 1) {
            names.add(block.IDENTIFIER(1).getText());
            return;
        }
        ZeroValues.forEachField(block.struct_declaration_list(), (_, field) -> names.add(field.IDENTIFIER().getText()));
    }

    private void replace(ParserRuleContext context, String text) {
        edits.add(new Edit(startIdx(context), stopIdx(context), text));
    }

    private void rewriteVariables(GLSLParser.DeclarationContext declaration, GLSLParser.Init_declarator_listContext list, Set<String> unwritten, Map<String, Placed> newComponents) {
        final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
        final GLSLParser.Type_qualifierContext qualifier = type.type_qualifier();
        if (!ShaderIndex.hasStorageQualifier(qualifier, "in")) return;
        final List<GLSLParser.Typeless_declarationContext> declarators = ShaderIndex.declarators(list);
        if (declarators.stream().map(d -> d.IDENTIFIER().getText()).noneMatch(n -> unwritten.contains(n) || newComponents.containsKey(n))) return;

        final String base = zeros.typeName(type.type_specifier());
        final GLSLParser.Struct_specifierContext struct = type.type_specifier().type_specifier_nonarray().struct_specifier();
        final StringBuilder out = new StringBuilder();
        if (struct != null) out.append(index.text(struct)).append("; ");
        for (GLSLParser.Typeless_declarationContext declarator : declarators) {
            final String name = declarator.IDENTIFIER().getText();
            if (unwritten.contains(name)) {
                zeros.appendZeroGlobal(out, base, name, zeros.sizes(declarator.array_specifier(), type.type_specifier().array_specifier(), vertices()));
                continue;
            }
            final Placed feed = newComponents.get(name);
            if (feed != null) out.append(layout(feed.location(), feed.component()));
            for (GLSLParser.Single_type_qualifierContext q : qualifier.single_type_qualifier()) {
                if (feed == null || q.layout_qualifier() == null) out.append(index.text(q)).append(' ');
            }
            out.append(base).append(' ').append(name);
            for (GLSLParser.DimensionContext dimension : dimensions(declarator.array_specifier(), type.type_specifier().array_specifier())) {
                out.append(index.text(dimension));
            }
            out.append("; ");
        }
        replace(declaration, out.toString());
    }

    private String zeroBlock(GLSLParser.DeclarationContext declaration) {
        final StringBuilder out = new StringBuilder();
        final GLSLParser.Struct_declaration_listContext members = declaration.struct_declaration_list();
        if (declaration.IDENTIFIER().size() < 2) {
            ZeroValues.forEachField(members, (member, field) -> zeros.appendZeroGlobal(out, zeros.typeName(member.type_specifier()), field.IDENTIFIER().getText(), zeros.sizes(member, field)));
            return out.toString();
        }
        final String struct = UNWRITTEN_BLOCK_PREFIX + declaration.IDENTIFIER(0).getText();
        out.append("struct ").append(struct).append(" { ");
        for (GLSLParser.Struct_declarationContext member : members.struct_declaration()) {
            out.append(index.text(member.type_specifier())).append(' ').append(index.text(member.struct_declarator_list())).append("; ");
        }
        out.append("}; ");
        final int[] sizes = zeros.sizes(declaration.array_specifier(), null, vertices());
        ZeroValues.appendDimensions(out.append(struct), sizes, 0).append(' ').append(declaration.IDENTIFIER(1).getText()).append(" = ").append(zeros.zero(struct, members, sizes));
        return out.append(';').toString();
    }

    private @Nullable Integer vertices() {
        if (stage != ShaderType.GEOMETRY) return null;
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            final GLSLParser.Type_qualifierContext qualifier = declaration.type_qualifier();
            if (!ShaderIndex.hasStorageQualifier(qualifier, "in")) continue;
            if (ShaderIndex.layoutQualifier(qualifier, "points") != null) return 1;
            if (ShaderIndex.layoutQualifier(qualifier, "lines") != null) return 2;
            if (ShaderIndex.layoutQualifier(qualifier, "triangles") != null) return 3;
            if (ShaderIndex.layoutQualifier(qualifier, "lines_adjacency") != null) return 4;
            if (ShaderIndex.layoutQualifier(qualifier, "triangles_adjacency") != null) return 6;
        }
        throw new UnsupportedOperationException("the geometry shader declares no input primitive");
    }
}
