package com.gtnewhorizons.angelica.glsm.suite;

public final class OpenGlKnownFailures {

    private OpenGlKnownFailures() {}

    public static KnownFailures of(String vendor, String renderer, String version) {
        final KnownFailures failures = new KnownFailures();
        everywhere(failures);
        if (vendor.startsWith("Apple")) onApple(failures);
        if (version.contains("Mesa")) onMesa(failures);
        else notOnMesa(failures);
        if (renderer.startsWith("llvmpipe")) onLlvmpipe(failures);
        return failures;
    }

    private static void everywhere(KnownFailures failures) {
        failures.bug("the polygon mode that was set last counts for both faces, although one of them is culled",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount");
        failures.bug("a wrong count among many draws stops only its own draw",
            "DrawSuite.anErrorDrawsNothing[negative index count among many]");
        failures.bug("GLSM drops the range of a draw, so one that GL refuses is drawn",
            "DrawSuite.anErrorDrawsNothing[range that ends before it starts, base vertex]",
            "DrawSuite.anErrorDrawsNothing[range that ends before it starts]");
        failures.bug("a dispatch without a program runs the last one",
            "ComputeSuite.anErrorDispatchesNothing[no program]");
        failures.bug("a uniform that GLSM renames, because it is a word of another version, keeps its new name",
            "ProgramSuite.aProgramAnswersFromItsShaders[names that Vulkan reserves]");
        failures.missing("luminance, alpha and intensity, which a core profile does not have",
            "TextureCopySuite.aClearGivesEveryTexelTheValue[ALPHA16F]",
            "TextureCopySuite.aClearGivesEveryTexelTheValue[LUMINANCE8_ALPHA8]",
            "TextureCopySuite.aFramebufferIsCopiedIntoAnyFormat[INTENSITY8]",
            "TextureCopySuite.aFramebufferIsCopiedIntoAnyFormat[LUMINANCE8]",
            "TextureCopySuite.aFramebufferIsCopiedIntoAnyFormat[LUMINANCE8_ALPHA8]",
            "TextureCopySuite.floatsAreAveraged[LUMINANCE32F]",
            "TextureSuite.aLegacyFormatHasItsChannels",
            "TextureSuite.texelsAreConverted[RGBA into ALPHA]",
            "TextureSuite.texelsAreConverted[RGBA into INTENSITY]",
            "TextureSuite.texelsAreConverted[RGBA into LUMINANCE]",
            "TextureSuite.texelsAreConverted[RGBA into LUMINANCE_ALPHA]");
        failures.missing("limits of the point size, which a core profile does not have",
            "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the maximum]",
            "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the minimum]");
        failures.missing("glPolygonOffsetClamp, which LWJGL 2 does not have",
            "StateSuite.aPolygonOffsetDecidesBetweenQuads[a bias of 0.1 clamped to 0.001]");
        failures.missing("gl_DrawID; LWJGL 2 has no call for many draws with base vertices, so GLSM makes one for each",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, elements with a hole]");
        failures.missing("names without a NUL at their end, which LWJGL 2 does not take",
            "ProgramSuite.aNameIsFoundAsBytes[u]");
        failures.harmless("a negative number of draws raises no error",
            "DrawSuite.anErrorDrawsNothing[negative number of draws]");
        failures.harmless("LWJGL 2 throws for an offset without a buffer",
            "ReadbackSuite.anErrorOfThePackBufferReadsNothing[no buffer]",
            "TextureSuite.anErrorChangesNothing[a part at an offset without a pixel buffer]",
            "TextureSuite.anErrorChangesNothing[a read to an offset without a pixel buffer]");
        failures.driver("some drivers take luminance texels in a core profile",
            "TextureSuite.aLegacyFormatHasItsChannels[RGB8 from luminance]",
            "TextureSuite.aLegacyFormatHasItsChannels[RGBA8 from two]");
    }

    private static void onApple(KnownFailures failures) {
        failures.unsafe("a draw with a program whose last link failed crashes Apple's driver",
            "ProgramSuite.aFailedRelinkLeavesTheProgramInUse");
        failures.driver("Apple reads past the smallest attachment",
            "BlitSuite.aSmallerAttachmentLimitsTheSource[LARGER]",
            "BlitSuite.aSmallerAttachmentLimitsTheSource[SMALLER]");
        failures.driver("Apple has one sample for integers",
            "BlitSuite.anIntegerTakesOneSample");
        failures.driver("Apple resolves into the same format only",
            "BlitSuite.samplesAreAveraged[FLIPPED_X into RGB8]",
            "BlitSuite.samplesAreAveraged[FLIPPED_X into RGBA16F]",
            "BlitSuite.samplesAreAveraged[SAME into RGB8]",
            "BlitSuite.samplesAreAveraged[SAME into RGBA16F]",
            "BlitSuite.samplesStaySamples[SAME, RGBA16F]");
        failures.driver("Apple converts no blit",
            "BlitSuite.srgbIsConvertedOnlyWhenEnabled[GL_FRAMEBUFFER_SRGB: true]");
        failures.driver("Apple rounds the clipped source to another texel",
            "BlitSuite.theScissorCutsTheBlit[SMALLER_BETWEEN_TEXELS, LINEAR]");
        failures.driver("Apple keeps the mapping when a buffer gets new data",
            "BufferSuite.aMappingEndsWith[new data]");
        failures.driver("Apple maps a length of 0",
            "BufferSuite.aRefusedCallChangesNothing[map of length 0]",
            "BufferSuite.aRefusedCallRaisesAnError[map of length 0]");
        failures.driver("Apple raises INVALID_VALUE",
            "BufferSuite.aRefusedCallRaisesAnError[range bind of a name never made]",
            "TextureSuite.anErrorChangesNothing[a base level of a rectangle]");
        failures.driver("Apple refuses a range past the end of the buffer",
            "BufferSuite.theFirstBindMakesTheBuffer[range]");
        failures.driver("Apple masks layer 0 only",
            "ClearSuite.aMaskHoldsForEveryLayer");
        failures.driver("Apple raises no error",
            "ClearSuite.anErrorClearsNothing[the accumulation buffer]",
            "ReadbackSuite.anErrorOfThePackBufferReadsNothing[before the start]",
            "SamplerSuite.aParameterThatTheTargetDoesNotTakeIsAnError[a border color of one number]",
            "SamplerSuite.aParameterThatTheTargetDoesNotTakeIsAnError[a last level of a rectangle]",
            "TextureCopySuite.anErrorChangesNothing[mipmaps: depth with stencil]",
            "TextureCopySuite.anErrorChangesNothing[mipmaps: integers]",
            "TextureCopySuite.anErrorChangesNothing[mipmaps: no level 0]");
        failures.driver("Apple clears the layers that all attachments have",
            "ClearSuite.layersOnlyOneAttachmentHasAreClearedToo");
        failures.driver("Apple clears with the switch of the draw",
            "ClearSuite.theSrgbSwitchOfTheClearCounts[encoded: false, masked: false, drawn after: true]",
            "ClearSuite.theSrgbSwitchOfTheClearCounts[encoded: true, masked: false, drawn after: true]");
        failures.driver("Apple raises no error for the draw",
            "DrawSuite.anErrorDrawsNothing[incomplete framebuffer without vertices]",
            "DrawSuite.anErrorDrawsNothing[negative count among many]",
            "DrawSuite.anErrorDrawsNothing[negative first vertex]");
        failures.driver("Apple no longer writes a deleted renderbuffer",
            "FramebufferSuite.aDeletedAttachmentOfAnUnboundFramebufferIsStillWritten[renderbuffer: true, read before: false]",
            "FramebufferSuite.aDeletedAttachmentOfAnUnboundFramebufferIsStillWritten[renderbuffer: true, read before: true]");
        failures.driver("Apple answers for level 0",
            "FramebufferSuite.anAttachedLevelAnswersForItself");
        failures.driver("Apple does not support it",
            "FramebufferSuite.theseFramebuffersAreComplete[draw buffer without attachment]");
        failures.driver("Apple applies the logic op to colors written as sRGB",
            "LogicOpSuite.anSrgbTargetIsCombinedUnlessItIsWrittenAsSrgb");
        failures.driver("Apple compares the low bits of the restart index",
            "PrimitiveRestartSuite.onlyTheRestartIndexCuts[a restart index the type cannot hold]");
        failures.driver("Apple has no location for an element",
            "ProgramSuite.aProgramAnswersFromItsShaders[a location for each column]",
            "ProgramSuite.aProgramAnswersFromItsShaders[a location for each element]");
        failures.driver("Apple names an array without [0]",
            "ProgramSuite.aProgramAnswersFromItsShaders[attribute arrays]");
        failures.driver("Apple finds an array of blocks only by an element",
            "ProgramSuite.aProgramAnswersFromItsShaders[blocks by name]");
        failures.driver("Apple takes 01 as an index",
            "ProgramSuite.aProgramAnswersFromItsShaders[locations of elements]");
        failures.driver("Apple takes any unit",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[a sampler on unit -1]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[a sampler past the last unit]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[one of two samplers on unit -1]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[one of two samplers past the last unit]",
            "ProgramSuite.aValueThatDoesNotFitIsRefused[a sampler on unit -1]",
            "ProgramSuite.aValueThatDoesNotFitIsRefused[a sampler past the last unit]",
            "ProgramSuite.aValueThatDoesNotFitIsRefused[one of two samplers on unit -1]",
            "ProgramSuite.aValueThatDoesNotFitIsRefused[one of two samplers past the last unit]");
        failures.driver("Apple links no array that has a size in one stage only",
            "ProgramSuite.anElementPastTheArrayOfOneStageIsThatOfTheOther");
        failures.driver("Apple keeps them",
            "ProgramSuite.theUniformsOfAFailedRelinkAreGone");
        failures.driver("Apple keeps a deleted query active until its end",
            "QuerySuite.deletingAnActiveQueryEndsIt");
        failures.driver("Apple moves them to the start of the word",
            "ReadbackSuite.aPackBufferTakesPixelsBetweenTwoWords");
        failures.driver("Apple raises INVALID_OPERATION",
            "ReadbackSuite.anErrorReadsNothing[both as bytes]");
        failures.driver("Apple does not clamp them",
            "ReadbackSuite.signedNormalizedValuesAreClamped");
        failures.driver("Apple does not swap 8_8_8_8_REV for a pack buffer",
            "ReadbackSuite.swappedBytes[into a pack buffer: true]");
        failures.driver("Apple raises INVALID_ENUM",
            "SamplerSuite.aParameterThatTheTargetDoesNotTakeIsAnError[a base level of a multisample texture]",
            "TextureSuite.anErrorChangesNothing[stencil pixels for depth with stencil]",
            "TextureSuite.anErrorChangesNothing[an unknown internal format in 1D]",
            "TextureSuite.anErrorChangesNothing[an unknown internal format in 2D]",
            "TextureSuite.anErrorChangesNothing[an unknown internal format in 3D]",
            "TextureSuite.anErrorChangesNothing[an unknown internal format of a proxy]");
        failures.driver("Apple raises no error where the sum of offset and size overflows",
            "TextureSuite.anErrorChangesNothing[a part far past the edge]");
        failures.driver("Apple keeps a quarter",
            "StateSuite.samplesAreDropped[a quarter of coverage inverted]");
        failures.driver("Apple loses the second patch of four vertices",
            "TessellationSuite.thePatchSizeChangesBetweenTwoDraws");
        failures.driver("Apple starts at level 0",
            "TextureCopySuite.onlyTheLevelsBetweenBaseAndMaximumChange");
        failures.driver("Apple skips no image of a cube array",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[CUBE_ARRAY, into a pack buffer: false]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[CUBE_ARRAY, into a pack buffer: true]");
        failures.driver("Apple's proxies take any size",
            "TextureSuite.aProxyAnswersWhatWouldFit");
        failures.driver("Apple takes the storage from the texture",
            "TextureSuite.theNextDrawReadsTheChangedBuffer[DELETE]");
        failures.driver("Apple has no 10F_11F_11F vertices",
            "VertexInputSuite.aVertexFormatReachesTheShader[packed floats]");
    }

    private static void onMesa(KnownFailures failures) {
        failures.unsafe("the sum of offset and size overflows in Mesa, which then writes outside the texture",
            "TextureSuite.anErrorChangesNothing[a part far past the edge]");
        failures.driver("Mesa raises no error for the draw",
            "DrawSuite.anErrorDrawsNothing[negative first vertex]");
        failures.driver("Mesa names an array without [0]",
            "ProgramSuite.aProgramAnswersFromItsShaders[attribute arrays]");
        failures.driver("Mesa links no array that has a size in one stage only",
            "ProgramSuite.anElementPastTheArrayOfOneStageIsThatOfTheOther");
        failures.driver("Mesa takes an unknown format for a missing stencil buffer",
            "ReadbackSuite.anErrorReadsNothing[an unknown format]");
        failures.driver("integers have the bits of 1.0",
            "SamplerSuite.anEmptyUnitReadsOpaqueBlack",
            "TextureSuite.aLinearFilterMakesAnIntegerTextureIncomplete");
        failures.driver("Mesa samples no level where the maximum is below the base level",
            "SamplerSuite.onlyACompleteTextureIsSampled[a maximum below the base level, without mipmaps]");
        failures.driver("glGenerateMipmap gives the texture a new store, and Mesa clears the old one until the framebuffer is bound again",
            "TextureCopySuite.levelsFollowWhatTheFramebufferWrote");
        failures.driver("Mesa loses the other levels when level 0 gets another size",
            "TextureSuite.levelsKeepTheirTexels[2:1 1:2 0:8 0:4, finished between: false]",
            "TextureSuite.levelsKeepTheirTexels[2:1 1:2 0:8 0:4, finished between: true]");
        failures.driver("Mesa skips the images a second time after it swapped them, and reads behind its copy",
            "TextureSuite.swappedShortsStartAtTheSkippedImage");
    }

    private static void onLlvmpipe(KnownFailures failures) {
        failures.driver("a linear blit reads past the smallest attachment",
            "BlitSuite.aSmallerAttachmentLimitsTheSource[LARGER]",
            "BlitSuite.aSmallerAttachmentLimitsTheSource[SMALLER]");
        failures.driver("llvmpipe writes into a storage buffer that a waiting draw has yet to read",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, CLEAR]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, COPY]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, MAP]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, MAP_WHOLE]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, NAMED_DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, NAMED_SUB_DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, SUB_DATA]");
        failures.driver("llvmpipe of Mesa 25.2 draws into a sample outside of the scissor",
            "ClearSuite.everySampleHasTheClear");
        failures.driver("llvmpipe clears the layers that all attachments have",
            "ClearSuite.layersOnlyOneAttachmentHasAreClearedToo");
        failures.driver("llvmpipe clips by all written distances when none is enabled",
            "StateSuite.aClipDistanceThatIsOffLeavesThePoint",
            "StateSuite.onlyEnabledClipDistancesClip");
        failures.driver("llvmpipe draws at another depth when any offset is enabled",
            "StateSuite.aPolygonOffsetDecidesBetweenQuads[fills with the switch of points]");
    }

    private static void notOnMesa(KnownFailures failures) {
        failures.driver("an enabled clip distance that the last stage does not write is undefined",
            "DrawSuite.onlyTheBuiltinsOfTheLastStageCount");
        failures.driver("drivers differ, and the row has the answer of Mesa",
            "FramebufferSuite.whereDriversDifferTheAnswerIsMesas",
            "FramebufferSuite.whereDriversDifferTheErrorIsMesas",
            "FramebufferSuite.whereDriversDifferTheStatusIsMesas");
    }
}
