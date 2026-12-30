package com.gtnewhorizons.angelica.spirv.link;

import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.shader.ZeroValues;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.reflect.StageVariable;
import com.gtnewhorizons.angelica.spirv.transform.ShaderTransform;
import org.jetbrains.annotations.Nullable;
import org.taumc.glsl.grammar.GLSLParser;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.startIdx;
import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.stopIdx;

public final class UnwrittenInputs {

    private static final int STRICT_VERSION = 420;
    private static final String[] INTERPOLATE_CALLS = { "interpolateAtCentroid", "interpolateAtSample", "interpolateAtOffset" };

    private UnwrittenInputs() {}

    public record Stage(ShaderType type, StageReflection reflection, String source) {}

    public record Resolution(@Nullable String error, @Nullable String source, Set<String> zeroed) {}

    public static boolean everyNameMatches(StageReflection producer, StageReflection consumer) {
        for (StageVariable input : consumer.inputs()) if (!writes(producer, input.name())) return false;
        return true;
    }

    private static boolean writes(StageReflection producer, String name) {
        for (StageVariable output : producer.outputs()) if (output.name().equals(name)) return true;
        return false;
    }

    public static @Nullable Resolution resolve(Stage producer, Stage consumer, ByteBuffer consumerSpirv, int glslVersion) {
        final Set<String> active = SpirvReflector.activeInputNames(consumerSpirv);
        final Map<String, StageVariable> unwritten = new LinkedHashMap<>();
        for (StageVariable input : consumer.reflection.inputs()) {
            if (active.contains(input.name()) && !writes(producer.reflection, input.name())) unwritten.put(input.name(), input);
        }
        if (unwritten.isEmpty()) return null;

        final ShaderIndex index = index(consumer.source, consumer.type);
        final Set<String> locatedVariables = located(index, "in", false);
        final Set<String> locatedBlocks = located(index, "in", true);
        if (!Collections.disjoint(unwritten.keySet(), locatedVariables) || !Collections.disjoint(unwritten.keySet(), locatedBlocks)) {
            final ShaderIndex producerIndex = index(producer.source, producer.type);
            final Set<String> outputVariables = located(producerIndex, "out", false);
            final Set<String> outputBlocks = located(producerIndex, "out", true);
            final BitSet written = new BitSet();
            final BitSet blockStarts = new BitSet();
            for (StageVariable output : producer.reflection.outputs()) {
                if (outputVariables.contains(output.name())) written.set(output.location(), output.location() + output.locationCount());
                else if (outputBlocks.contains(output.name())) blockStarts.set(output.location());
            }
            unwritten.values().removeIf(input -> locatedBlocks.contains(input.name()) ? blockStarts.get(input.location())
                : locatedVariables.contains(input.name()) && written.nextClearBit(input.location()) >= input.location() + input.locationCount());
            if (unwritten.isEmpty()) return null;
        }

        final String stage = consumer.type.name().toLowerCase(Locale.ROOT);
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            if (declaration.LEFT_BRACE() == null || !ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "in")) continue;
            final String block = declaration.IDENTIFIER(0).getText();
            if (unwritten.containsKey(block)) return error(rejection(stage, block, true, glslVersion));
        }
        for (String name : unwritten.keySet()) {
            final String rejection = rejection(stage, name, false, glslVersion);
            if (rejection != null) return error(rejection);
        }
        return new Resolution(null, zeroed(index, unwritten.keySet()), unwritten.keySet());
    }

    public static @Nullable String rejection(String consumer, String name, boolean block, int glslVersion) {
        if (block) return "input block '" + name + "' is not an output of the previous stage";
        if (glslVersion < STRICT_VERSION || CompatShaderTransformer.isBuiltinVarying(name)) return null;
        return consumer + " shader input '" + name + "' has no matching output in the previous stage";
    }

    private static Resolution error(String error) {
        return new Resolution(error, null, Set.of());
    }

    public static ShaderIndex index(String source, ShaderType stage) {
        final String preprocessed = SpirvCompiler.preprocess(source, ShaderTransform.shaderKindFor(stage.id), "unwritten", SpirvCompiler.Options.vulkanForced460Core());
        if (preprocessed == null) throw new UnsupportedOperationException("the " + stage + " source does not preprocess");
        return new ShaderIndex(GlslTransformUtils.parseFullQuiet(preprocessed), preprocessed);
    }

    private static Set<String> located(ShaderIndex index, String storage, boolean blocks) {
        final Set<String> names = new HashSet<>();
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
            if (blocks ? declaration.LEFT_BRACE() == null : list == null) continue;
            final GLSLParser.Type_qualifierContext qualifier = blocks ? declaration.type_qualifier() : list.single_declaration().fully_specified_type().type_qualifier();
            if (!ShaderIndex.hasStorageQualifier(qualifier, storage) || ShaderIndex.layoutQualifier(qualifier, "location") == null) continue;
            if (blocks) names.add(declaration.IDENTIFIER(0).getText());
            else for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(list)) names.add(declarator.IDENTIFIER().getText());
        }
        return names;
    }

    private static String zeroed(ShaderIndex index, Set<String> names) {
        final ZeroValues zeros = new ZeroValues(index, new ConstantInts(index));
        final List<Edit> edits = new ArrayList<>();
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            if (declaration.init_declarator_list() != null) zeroVariables(index, zeros, declaration, names, edits);
        }
        dropInterpolation(index, names, edits);
        return GlslVulkanPreprocess.applyEdits(index.source(), edits);
    }

    private static void zeroVariables(ShaderIndex index, ZeroValues zeros, GLSLParser.DeclarationContext declaration, Set<String> names, List<Edit> edits) {
        final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
        final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
        if (!ShaderIndex.hasStorageQualifier(type.type_qualifier(), "in")) return;
        final List<GLSLParser.Typeless_declarationContext> declarators = ShaderIndex.declarators(list);
        if (declarators.stream().noneMatch(d -> names.contains(d.IDENTIFIER().getText()))) return;

        final String base = zeros.typeName(type.type_specifier());
        final GLSLParser.Struct_specifierContext struct = type.type_specifier().type_specifier_nonarray().struct_specifier();
        final StringBuilder out = new StringBuilder();
        if (struct != null) out.append(index.text(struct)).append("; ");
        for (GLSLParser.Typeless_declarationContext declarator : declarators) {
            final String name = declarator.IDENTIFIER().getText();
            final int[] sizes = zeros.sizes(declarator.array_specifier(), type.type_specifier().array_specifier());
            if (names.contains(name)) zeros.appendZeroGlobal(out, base, name, sizes);
            else ZeroValues.appendDimensions(out.append(index.text(type.type_qualifier())).append(' ').append(base).append(' ').append(name), sizes, 0).append("; ");
        }
        edits.add(new Edit(startIdx(declaration), stopIdx(declaration), out.toString()));
    }

    public static void dropInterpolation(ShaderIndex index, Set<String> zeroed, List<Edit> edits) {
        for (String function : INTERPOLATE_CALLS) {
            for (GLSLParser.Postfix_expressionContext call : index.callsTo(function)) {
                if (call.function_call_parameters() == null || call.function_call_parameters().assignment_expression().isEmpty()) continue;
                final GLSLParser.Assignment_expressionContext input = call.function_call_parameters().assignment_expression(0);
                if (!zeroed.contains(input.getStart().getText())) continue;
                edits.add(new Edit(startIdx(call), startIdx(input) - 1, "("));
                edits.add(new Edit(stopIdx(input) + 1, stopIdx(call), ")"));
            }
        }
    }
}
