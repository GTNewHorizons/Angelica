package com.gtnewhorizons.angelica.vulkan.shader;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.spirv.link.UnwrittenInputs;
import com.gtnewhorizons.angelica.spirv.transform.SamplerOverflow;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

record ExplicitLayouts(Set<String> bindings, Set<String> inputs, Set<String> outputs, Map<String, Integer> uniformLocations) {

    static final int NOT_CONSTANT = -1;

    static final ExplicitLayouts NONE = new ExplicitLayouts(Set.of(), Set.of(), Set.of(), Map.of());

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");

    private static final String[] TRACES = { "binding", "location" };

    static ExplicitLayouts scan(String source, ShaderType stage) {
        if (!mayDeclareAny(source)) return NONE;
        final ShaderIndex index;
        try {
            index = UnwrittenInputs.index(source, stage);
        } catch (RuntimeException e) {
            LOG.warn("A shader source does not parse, its bindings and locations are taken as if it declared none: {}", e.getMessage());
            return NONE;
        }
        final ExplicitLayouts out = new ExplicitLayouts(new HashSet<>(), new HashSet<>(), new HashSet<>(), new HashMap<>());
        final ConstantInts constants = new ConstantInts(index);
        for (GLSLParser.DeclarationContext declaration : index.globalDeclarations()) {
            if (declaration.LEFT_BRACE() != null) out.addBlock(declaration);
            else if (declaration.init_declarator_list() != null) out.addVariables(declaration.init_declarator_list(), constants);
        }
        return out;
    }

    private static boolean mayDeclareAny(String source) {
        for (String trace : TRACES) {
            if (source.contains(trace)) return true;
        }
        return false;
    }

    private void addBlock(GLSLParser.DeclarationContext declaration) {
        final GLSLParser.Type_qualifierContext qualifier = declaration.type_qualifier();
        final String name = declaration.IDENTIFIER(0).getText();
        if (ShaderIndex.layoutQualifier(qualifier, "binding") != null) bindings.add(name);
        boolean located = ShaderIndex.layoutQualifier(qualifier, "location") != null;
        for (GLSLParser.Struct_declarationContext member : declaration.struct_declaration_list().struct_declaration()) {
            located |= ShaderIndex.layoutQualifier(member.type_qualifier(), "location") != null;
        }
        if (located) addLocated(qualifier, name);
    }

    private void addVariables(GLSLParser.Init_declarator_listContext list, ConstantInts constants) {
        final GLSLParser.Type_qualifierContext qualifier = list.single_declaration().fully_specified_type().type_qualifier();
        final boolean bound = ShaderIndex.layoutQualifier(qualifier, "binding") != null;
        final GLSLParser.Layout_qualifier_idContext location = ShaderIndex.layoutQualifier(qualifier, "location");
        final boolean uniform = ShaderIndex.hasStorageQualifier(qualifier, "uniform");
        for (GLSLParser.Typeless_declarationContext declarator : ShaderIndex.declarators(list)) {
            final String name = declarator.IDENTIFIER().getText();
            if (bound) bindings.add(name);
            if (location != null && uniform) {
                final Integer value = constants.value(location.constant_expression());
                uniformLocations.put(SamplerOverflow.originalName(name), value == null || value < 0 ? NOT_CONSTANT : value);
            } else if (location != null) {
                addLocated(qualifier, name);
            }
        }
    }

    private void addLocated(GLSLParser.Type_qualifierContext qualifier, String name) {
        if (ShaderIndex.hasStorageQualifier(qualifier, "in")) inputs.add(name);
        else if (ShaderIndex.hasStorageQualifier(qualifier, "out")) outputs.add(name);
    }
}
