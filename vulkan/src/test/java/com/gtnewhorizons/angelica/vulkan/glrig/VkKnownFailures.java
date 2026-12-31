package com.gtnewhorizons.angelica.vulkan.glrig;

import com.gtnewhorizons.angelica.glsm.suite.KnownFailures;
import com.gtnewhorizons.angelica.vulkan.Approximation;
import com.gtnewhorizons.angelica.vulkan.device.DeviceFeature;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkImageFormatProperties;

import java.util.HashMap;
import java.util.Map;

final class VkKnownFailures {

    private static final int LINEAR = VK10.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;

    private static final Map<String, Approximation> REPORTED = new HashMap<>();
    private static KnownFailures failures;

    private VkKnownFailures() {}

    static KnownFailures ofDevice() {
        if (failures == null) failures = create();
        return failures;
    }

    static Approximation reportOf(String test, String method) {
        ofDevice();
        return REPORTED.getOrDefault(test, REPORTED.get(method));
    }

    private static void reported(Approximation result, String... tests) {
        for (String test : tests) {
            REPORTED.put(test, result);
        }
    }

    private static void missing(KnownFailures failures, Approximation result, String reason, String... tests) {
        failures.missing(reason, tests);
        reported(result, tests);
    }

    static VkFormatProperties format(int vkFormat) {
        final VkFormatProperties properties = VkFormatProperties.create();
        VK10.vkGetPhysicalDeviceFormatProperties(GlRig.device().handle().getPhysicalDevice(), vkFormat, properties);
        return properties;
    }

    static boolean formatLacks(int vkFormat, int bits) {
        return (format(vkFormat).optimalTilingFeatures() & bits) != bits;
    }

    private static KnownFailures create() {
        final KnownFailures failures = new KnownFailures();
        final VkCaps caps = GlRig.device().caps();
        missing(failures, Approximation.POINT_SPRITE_ORIGIN, "the point coordinate always starts in the lower left", "StateSuite.thePointCoordinateStartsAtItsOrigin[lower left: false]");
        missing(failures, Approximation.BORDER_COLOR, "Vulkan has black and white borders", "SamplerSuite.theBorderHasItsColor[0.9, 0.8, 0.7, 0.6]");
        failures.missing("no rectangle textures in shaders",
            "SamplerSuite.anEmptyUnitFailsEveryComparison[sampler2DRectShadow]",
            "SamplerSuite.anEmptyUnitReadsOpaqueBlack[sampler2DRect]",
            "TextureSuite.aRectangleIsAddressedInTexels");
        failures.missing("luminance and alpha have 8 or 16 bits",
            "TextureCopySuite.aClearGivesEveryTexelTheValue[ALPHA16F]",
            "TextureCopySuite.floatsAreAveraged[LUMINANCE32F]");
        failures.missing("generated primitives are not counted",
            "QuerySuite.primitivesAreCountedAsTheyAreMade",
            "QuerySuite.queriesOfOtherKindsCountAtTheSameTime");
        failures.missing("a framebuffer has one layer",
            "BlitSuite.aLayeredAttachmentTakesAndGivesItsFirstLayer",
            "ClearSuite.aMaskHoldsForEveryLayer",
            "ClearSuite.aPassWithFewerLayersKeepsTheClearOfTheRest",
            "ClearSuite.layersAreClearedApartAndTogether",
            "ClearSuite.layersOnlyOneAttachmentHasAreClearedToo",
            "FramebufferSuite.everyPartIsWrittenAloneAndTogether",
            "FramebufferSuite.theseFramebuffersAreComplete[all faces of a cube]");
        failures.missing("everything has one sample",
            "BlitSuite.samplesAreAveraged",
            "BlitSuite.samplesStaySamples",
            "FramebufferSuite.theSampleCountIsThatOfTheDrawFramebuffer",
            "SamplerSuite.anEmptyUnitReadsOpaqueBlack[sampler2DMSArray]",
            "SamplerSuite.anEmptyUnitReadsOpaqueBlack[sampler2DMS]",
            "StateSuite.samplesAreDropped[a mask of one sample]",
            "StateSuite.samplesAreDropped[a mask of two samples]",
            "StateSuite.samplesAreDropped[a quarter of coverage inverted]",
            "StateSuite.samplesAreDropped[alpha to coverage]",
            "StateSuite.samplesAreDropped[an empty mask]",
            "StateSuite.samplesAreDropped[half coverage]",
            "StateSuite.samplesAreDropped[inverted coverage and a mask]");
        reported(Approximation.MULTISAMPLING, "StateSuite.samplesAreDropped");
        failures.harmless("framebuffers with layers are unsupported, whatever else is wrong with them",
            "FramebufferSuite.theseFramebuffersAreIncomplete[layers beside a single image]",
            "FramebufferSuite.theseFramebuffersAreIncomplete[layers of two targets]",
            "FramebufferSuite.whereDriversDifferTheStatusIsMesas[all faces of a cube with one missing]");
        failures.harmless("everything has one sample, so no count is wrong",
            "BlitSuite.anErrorWritesNothing[samples of another size]",
            "FramebufferSuite.anErrorChangesNothing[storage with too many samples]",
            "FramebufferSuite.theseFramebuffersAreIncomplete[multisampled beside single-sampled]",
            "FramebufferSuite.theseFramebuffersAreIncomplete[multisampled color with single-sampled depth]",
            "ReadbackSuite.anErrorReadsNothing[a multisampled framebuffer]",
            "SamplerSuite.aParameterThatTheTargetDoesNotTakeIsAnError[a base level of a multisample texture]",
            "SamplerSuite.aParameterThatTheTargetDoesNotTakeIsAnError[a lod of a multisample texture]",
            "TextureCopySuite.anErrorChangesNothing[copy: a part of samples]",
            "TextureCopySuite.anErrorChangesNothing[copy: samples]");
        failures.harmless("a block format is another name of the format that holds its texels", "FramebufferSuite.theseFramebuffersAreIncomplete[block format]");
        failures.missing("a block format does not tell that it is compressed", "SamplerSuite.aCompressedLevelTellsItsSize");
        missing(failures, Approximation.BASE_VERTEX, "in array draws gl_BaseVertex is the first vertex",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_BaseVertex, arrays]",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_BaseVertex, instanced arrays]",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_BaseVertex, multi arrays]");
        failures.missing("an array has one size in all stages", "ProgramSuite.anElementPastTheArrayOfOneStageIsThatOfTheOther");
        failures.missing("glGetActiveUniform leaves out the members of uniform blocks", "ProgramSuite.aProgramAnswersFromItsShaders[uniforms]");
        failures.missing("only the input of a geometry shader can be asked for", "ProgramSuite.aProgramAnswersFromItsShaders[geometry]");
        failures.harmless("the vertices of a geometry shader cannot be asked for", "ProgramSuite.aBadCallIsRefused[geometry vertices without the stage]");
        failures.missing("renderbuffers are not copied as images",
            "TextureCopySuite.aBoxOfTexelsIsCopied[BUFFER to FLAT, level 0 to 0]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[FLAT to BUFFER, level 0 to 0]");
        failures.missing("a buffer texture does not answer for its levels", "TextureSuite.aBufferTextureAnswersForItsRange");
        failures.missing("a framebuffer is an object without a bind", "FramebufferSuite.aNameIsAnObjectFromItsFirstBind");
        failures.harmless("another error for a call that is refused",
            "BufferSuite.aRefusedCallRaisesAnError[copy from an unknown target]",
            "BufferSuite.aRefusedCallRaisesAnError[copy to an unknown target]",
            "BufferSuite.aRefusedCallRaisesAnError[data to an unknown target]",
            "BufferSuite.aRefusedCallRaisesAnError[map of an unknown target]",
            "FramebufferSuite.whereDriversDifferTheAnswerIsMesas[size of the right buffer of framebuffer 0]",
            "TextureCopySuite.anErrorChangesNothing[copy image: level 1 of a renderbuffer]");
        failures.missing("any restart index becomes the largest one, where a vertex can have it", "PrimitiveRestartSuite.theLargestIndexIsAVertex[beside another restart index]");
        missingFeatures(failures, caps);
        missingFormats(failures, caps);
        switch (caps.device().driverId()) {
            case VK12.VK_DRIVER_ID_MOLTENVK -> onMoltenVk(failures);
            case VK12.VK_DRIVER_ID_MESA_KOSMICKRISP -> {
                failures.driver("KosmicKrisp loses a time taken again and again without work between", "QuerySuite.timesFollowTheOrderOfTheCalls");
                failures.unsafe("KosmicKrisp views a volume as a 2D array with the levels of its depth, and Metal ends the process",
                    "SamplerSuite.onlyACompleteTextureIsSampled[a volume whose depth is the longest]",
                    "SamplerSuite.onlyACompleteTextureIsSampled[a volume without the last level of its depth]");
            }
            case VK12.VK_DRIVER_ID_MESA_LLVMPIPE -> onLlvmpipe(failures);
            default -> {}
        }
        return failures;
    }

    private static void missingFeatures(KnownFailures failures, VkCaps caps) {
        if (caps.has(DeviceFeature.OCCLUSION_QUERY_PRECISE)) {
            failures.missing("everything has one sample, which counts once", "QuerySuite.everySampleOfAPixelCounts");
        } else {
            missing(failures, Approximation.SAMPLE_COUNT, "without occlusionQueryPrecise a query only tells whether samples passed", "LogicOpSuite.aQueryCountsTheSamplesOfTheDrawsOnly");
        }
        if (!caps.has(DeviceFeature.NON_SEAMLESS_CUBE_MAP)) {
            missing(failures, Approximation.CUBE_MAP_EDGES, "every cube is seamless", "SamplerSuite.theEdgesOfACubeAreFilteredAcrossFaces[seamless: false]");
        }
        if (!caps.has(DeviceFeature.FILL_MODE_NON_SOLID)) {
            missing(failures, Approximation.POLYGON_MODE, "without fillModeNonSolid polygons are filled",
                "StateSuite.polygonsAreDrawnInTheirMode[LINE, nothing culled]",
                "StateSuite.theModeOfTheCulledFaceDoesNotCount[LINE, the culled face POINT, clockwise: false]",
                "StateSuite.theModeOfTheCulledFaceDoesNotCount[LINE, the culled face POINT, clockwise: true]");
        }
        if (!caps.has(DeviceFeature.POINT_POLYGONS)) {
            missing(failures, Approximation.POLYGON_MODE, "without pointPolygons polygons are filled",
                "StateSuite.polygonsAreDrawnInTheirMode[POINT, nothing culled]",
                "StateSuite.polygonsAreDrawnInTheirMode[POINT, the back culled]",
                "StateSuite.theModeOfTheCulledFaceDoesNotCount[POINT, the culled face LINE, clockwise: false]",
                "StateSuite.theModeOfTheCulledFaceDoesNotCount[POINT, the culled face LINE, clockwise: true]");
        }
        if (!caps.has(DeviceFeature.MULTI_DRAW)) {
            failures.missing("without multiDraw gl_DrawID is 0",
                "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, arrays with a hole]",
                "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, elements with a hole]");
        } else if (caps.device().driverId() == VK12.VK_DRIVER_ID_MESA_KOSMICKRISP) {
            failures.driver("KosmicKrisp does not count empty draws in gl_DrawID",
                "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, arrays with a hole]",
                "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, elements with a hole]");
        }
        if (!caps.has(DeviceFeature.MULTI_DRAW_INDIRECT)) {
            failures.missing("without multiDrawIndirect gl_DrawID is 0", "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, commands]");
        }
        if (!caps.has(DeviceFeature.DEPTH_CLIP_CONTROL)) {
            missing(failures, Approximation.CLIP_DEPTH, "without depthClipControl the depth starts at -1",
                "StateSuite.clipControlMovesTheOriginAndTheDepthRange[upper left: false, zero to one: true]",
                "StateSuite.clipControlMovesTheOriginAndTheDepthRange[upper left: true, zero to one: true]");
        }
        if (!caps.has(DeviceFeature.SAMPLER_MIRROR_CLAMP_TO_EDGE)) {
            missing(failures, Approximation.MIRROR_CLAMP, "without samplerMirrorClampToEdge a texture is mirrored on and on", "SamplerSuite.aWrapModeChoosesTheTexelOutsideTheTexture[mirror clamp to edge]");
        }
        if (!caps.has(DeviceFeature.SAMPLER_MIP_LOD_BIAS)) {
            missing(failures, Approximation.LOD_BIAS, "portability without samplerMipLodBias", "SamplerSuite.aClampPicksTheLevel[bias 1 and level 0]");
        }
        if (caps.has(DeviceFeature.GEOMETRY_SHADER)) {
            failures.unsafe("Vulkan wants gl_PerVertex of the same size in both stages", "DrawSuite.onlyTheBuiltinsOfTheLastStageCount[geometry]");
        }
        if (!caps.has(DeviceFeature.LOGIC_OP)) {
            missing(failures, Approximation.LOGIC_OP, "without logicOp integers are written as they are", "LogicOpSuite.anIntegerTargetIsCombined");
            final String reason = "without logicOp the draws of a multi draw read the target as it was before";
            failures.missing(reason, "LogicOpSuite.theDrawsOfAMultiDrawReadEachOther[ELEMENTS]", "LogicOpSuite.theDrawsOfAMultiDrawReadEachOther[INDIRECT]");
            if (caps.has(DeviceFeature.PROVOKING_VERTEX_LAST)) failures.missing(reason, "LogicOpSuite.theDrawsOfAMultiDrawReadEachOther[ARRAYS]");
        }
        if (!caps.has(DeviceFeature.IMAGE_2D_VIEW_OF_3D)) {
            missing(failures, Approximation.IMAGE_UNIT, "without image2DViewOf3D no slice is stored to alone", "ComputeSuite.aStoreReachesTheLayersOfItsBinding[one slice]");
        }
        if (!caps.has(DeviceFeature.PRIMITIVE_TOPOLOGY_LIST_RESTART)) withoutListRestart(failures, caps);
        if (!caps.has(DeviceFeature.LARGE_POINTS)) {
            failures.missing("without largePoints a point has one pixel",
                "StateSuite.aClipDistanceThatIsOffLeavesThePoint",
                "StateSuite.aFixedFunctionPointHasTheSizeOfTheState",
                "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the maximum]",
                "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the minimum]",
                "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the state's]",
                "StateSuite.aPointOfTheLastStageHasItsSize[geometry, with a size of its own: false]",
                "StateSuite.thePointCoordinateStartsAtItsOrigin[lower left: true]");
            failures.unsafe("without largePoints a driver may still draw the size of a geometry shader", "StateSuite.aPointOfTheLastStageHasItsSize[geometry, with a size of its own: true]");
        }
    }

    private static void missingFormats(KnownFailures failures, VkCaps caps) {
        if (formatLacks(VK10.VK_FORMAT_R32_SFLOAT, LINEAR)) {
            missing(failures, Approximation.LINEAR_FILTER, "the device does not filter 32 bit floats", "SamplerSuite.a32BitFloatTextureIsFiltered");
        }
        if (formatLacks(VK10.VK_FORMAT_R32G32B32A32_SFLOAT, VK10.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT)) {
            missing(failures, Approximation.BLEND_FORMAT, "the device does not blend 32 bit floats", "StateSuite.a32BitFloatTargetIsBlended");
        }
        final int texelBuffer = VK10.VK_FORMAT_FEATURE_UNIFORM_TEXEL_BUFFER_BIT | (caps.has(DeviceFeature.MAINTENANCE_5) ? 0 : VK10.VK_FORMAT_FEATURE_STORAGE_TEXEL_BUFFER_BIT);
        if ((format(VK10.VK_FORMAT_R32G32B32_SFLOAT).bufferFeatures() & texelBuffer) != texelBuffer) {
            missing(failures, Approximation.TEXEL_FORMAT, "the device has no texel buffers of three floats", "TextureSuite.aBufferIsReadInItsFormat[RGB32F]");
        }
        if (formatLacks(VK10.VK_FORMAT_D32_SFLOAT, LINEAR)) {
            missing(failures, Approximation.LINEAR_FILTER, "the device does not filter depth", "SamplerSuite.aLinearFilterAveragesTheComparisons");
        }
        if (VK10.vkGetPhysicalDeviceImageFormatProperties(GlRig.device().handle().getPhysicalDevice(), VK10.VK_FORMAT_D32_SFLOAT, VK10.VK_IMAGE_TYPE_1D, VK10.VK_IMAGE_TILING_OPTIMAL,
            VK10.VK_IMAGE_USAGE_SAMPLED_BIT, 0, VkImageFormatProperties.create()) == VK10.VK_ERROR_FORMAT_NOT_SUPPORTED) {
            failures.driver("the device has no depth formats in one dimension",
                "SamplerSuite.anEmptyUnitFailsEveryComparison[sampler1DShadow]",
                "SamplerSuite.anEmptyUnitFailsEveryComparison[sampler1DArrayShadow]");
        }
    }

    private static void withoutListRestart(KnownFailures failures, VkCaps caps) {
        final String reason = "without primitiveTopologyListRestart a cut in a list is read as a vertex past the end";
        failures.unsafe(reason,
            "DrawSuite.aFlatColorComesFromTheProvokingVertex[elements with a cut, the first vertex]",
            "PrimitiveRestartSuite.onlyTheRestartIndexCuts[a cut in a list drops the unfinished triangle]",
            "PrimitiveRestartSuite.onlyTheRestartIndexCuts[the fixed index in a list, 8 bit]");
        if (caps.has(DeviceFeature.PROVOKING_VERTEX_LAST)) {
            failures.unsafe(reason, "DrawSuite.aFlatColorComesFromTheProvokingVertex[elements with a cut, the last vertex]");
        }
        for (String write : new String[] {"glBufferSubData", "glBufferData", "an empty store and two halves", "another buffer", "the array target", "two maps, the first invalidates",
            "a map with explicit flushes", "a persistent map", "a map of the unpack target", "glCopyBufferSubData", "glNamedBufferData", "an empty store by name and two halves",
            "while restart is off", "glReadPixels", "a dispatch"}) {
            failures.unsafe(reason, "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[" + write + ", RESTART]");
        }
    }

    private static void onMoltenVk(KnownFailures failures) {
        failures.driver("Metal always cuts a strip at the largest index",
            "PrimitiveRestartSuite.aLargestIndexWrittenAfterADrawIsAVertex",
            "PrimitiveRestartSuite.onlyTheRestartIndexCuts[the largest index is a vertex, 8 bit]",
            "PrimitiveRestartSuite.theLargestIndexIsAVertex");
    }

    private static void onLlvmpipe(KnownFailures failures) {
        for (String shape : new String[] {"CORNER_TO_CORNER", "FLIPPED_X", "FLIPPED_Y", "LARGER", "SMALLER", "TURNED_AND_CUT"}) {
            failures.driver("before Mesa 27.0 llvmpipe blits depth and stencil together, whichever of them is asked for", "BlitSuite.depthAndStencilAloneOrStretched[" + shape + ", depth]", "BlitSuite.depthAndStencilAloneOrStretched[" + shape + ", stencil]");
        }
    }
}
