package com.gtnewhorizons.angelica.sdlgpu.glsm;

import com.gtnewhorizons.angelica.glsm.suite.KnownFailures;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import org.lwjgl.opengl.GL14;
import org.lwjgl.sdl.SDLGPU;

final class SdlKnownFailures {

    private static KnownFailures failures;

    private SdlKnownFailures() {}

    /** After the device was made. */
    static KnownFailures ofDevice() {
        if (failures == null) {
            failures = of(SDLGPUGate.device().isMetal() ? "Metal" : SDLGPUGate.device().getDeviceName(), GlsmSdlHeadlessRig.vulkanDriver().startsWith("KosmicKrisp"),
                GlsmSdlHeadlessRig.resourceManager().mapTextureFormat(GL14.GL_DEPTH_COMPONENT24) == SDLGPU.SDL_GPU_TEXTUREFORMAT_D24_UNORM);
        }
        return failures;
    }

    static KnownFailures of(String device, boolean kosmicKrisp, boolean depthOf24Bits) {
        final KnownFailures failures = new KnownFailures();
        bugs(failures);
        wrongAnswers(failures);
        missingFeatures(failures);
        harmless(failures);
        unsafe(failures);
        if (device.equals("Metal")) {
            onMetal(failures);
        } else {
            onVulkan(failures);
            if (device.startsWith("llvmpipe")) onLlvmpipe(failures);
            else onVulkanHardware(failures);
        }
        if (kosmicKrisp) onKosmicKrisp(failures);
        else withLineMode(failures);
        if (depthOf24Bits) withDepthOf24Bits(failures);
        return failures;
    }

    private static void bugs(KnownFailures failures) {
        failures.bug("a framebuffer with only depth, or with a gap in its draw buffers, draws one pixel",
            "FramebufferSuite.anOutputGoesToTheAttachmentOfItsDrawBuffer",
            "StateSuite.aBlendedDrawLeavesItsDepthInTheEchoFramebuffer");
        failures.bug("a texture that was just uploaded is empty when it is drawn into or partly cleared",
            "FramebufferSuite.aTextureDefinedAnewIsTheOneThatIsCleared");
        failures.bug("after a read inside of a frame the next draw clears the window",
            "ClearSuite.aDisabledMaskKeepsItsBuffer[framebuffer 0: true]",
            "LogicOpSuite.aTargetOfAnyKindIsRead[WINDOW]");
        failures.bug("after glViewport the clip stays at the first viewport of the pass",
            "StateSuite.aViewportChangedBetweenDrawsHolds");
        failures.bug("glDrawBuffer does nothing, and colors land in targets that should stay",
            "ClearSuite.framebufferZeroWithoutADrawBufferKeepsItsColor",
            "FramebufferSuite.oneDrawBufferIsWrittenOrNone[with glDrawBuffers: false]");
        failures.bug("a unit without a texture reads transparent black, and integers read the bits of 1.0",
            "SamplerSuite.anEmptyUnitReadsOpaqueBlack");
        failures.bug("a texture bound to one target of a unit pushes out those of the others, texture 0 too",
            "SamplerSuite.onlyACompleteTextureIsSampled[a 2D array with more layers than texels]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a volume whose depth is the longest]");
        failures.bug("GL_RGB8 keeps an alpha, which blending reads",
            "StateSuite.aTargetWithoutAlphaBlendsAsAlphaOne");
        failures.bug("a texture that changes between two draws changes for the wrong one",
            "StateSuite.theNextDrawShowsAChange[the texture's image]",
            "StateSuite.theNextDrawShowsAChange[the texture's texels]");
        failures.bug("a deleted buffer is lost to every vertex array that holds it",
            "VertexInputSuite.aDeletedBufferStaysWithTheVertexArrayThatHoldsIt");
        failures.bug("a deleted renderbuffer is lost to every framebuffer that holds it",
            "FramebufferSuite.aDeletedAttachmentOfAnUnboundFramebufferIsStillWritten[renderbuffer: true, read before: false]",
            "FramebufferSuite.aDeletedAttachmentOfAnUnboundFramebufferIsStillWritten[renderbuffer: true, read before: true]",
            "FramebufferSuite.aDeletedRenderbufferLeavesOnlyTheBoundFramebuffers");
        failures.bug("a uniform buffer has only what was written through its own target",
            "BufferSuite.aUniformBufferIsFilledThroughAnyTarget",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[UNIFORM, NAMED_DATA]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[UNIFORM_BUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[UNIFORM_BUFFER]",
            "StateSuite.theNextDrawShowsAChange[the uniform buffer's data]");
        failures.bug("writes through a persistent mapping reach the device only when they are announced",
            "BufferSuite.aPersistentMappingIsWrittenOverSeveralFrames",
            "BufferSuite.aWriteStaysAfterAnEarlierOneThroughTheMapping[CLEAR, flushed: false]",
            "BufferSuite.aWriteStaysAfterAnEarlierOneThroughTheMapping[COPY, flushed: false]",
            "BufferSuite.aWriteStaysAfterAnEarlierOneThroughTheMapping[SUB_DATA, flushed: false]",
            "PrimitiveRestartSuite.aLargestIndexWrittenAfterADrawIsAVertex[a persistent map]",
            "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[a persistent map, FLAT]",
            "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[a persistent map, RESTART]",
            "TextureSuite.aPixelBufferIsReadAsItWasFilled[PERSISTENT]");
        failures.bug("what the device writes does not reach mapped memory",
            "BufferSuite.aPersistentMappingSeesWhatACopyWrote",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[CLIENT_MAPPING]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[CLIENT_MAPPING]",
            "ReadbackSuite.aPersistentlyMappedBufferTakesPixels");
        failures.bug("glBindAttribLocation wins over the location in the shader, which swaps attributes",
            "VertexInputSuite.theLocationInTheShaderWinsOverTheBoundOne[12]");
        failures.bug("every element of a sampler array reads the texture of unit 0",
            "SamplerSuite.eachElementOfASamplerArrayReadsItsUnit");
        failures.bug("a range of a storage buffer starts at the beginning of the buffer",
            "ComputeSuite.aRangeBindingWritesOnlyTheRange",
            "StateSuite.theNextDrawShowsAChange[the range of the storage buffer]");
        failures.bug("indices are cut only in buffers that were filled as index buffers while restart was on",
            "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[another buffer, RESTART]",
            "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[glCopyBufferSubData, RESTART]");
        failures.bug("primitive restart does not reach indirect draws",
            "PrimitiveRestartSuite.onlyTheRestartIndexCuts[an indirect draw restarts]");
        failures.bug("indirect commands are always read 20 bytes apart",
            "DrawSuite.eachIndirectCommandDrawsOnce[4 commands, stride 32, offset 16]",
            "DrawSuite.eachIndirectCommandDrawsOnce[64 commands, stride 32, offset 16]",
            "DrawSuite.everyCallPaintsItsCells[indirect commands that overlap]",
            "DrawSuite.everyCallPaintsItsCells[indirect with gaps]");
        failures.bug("the next draw does not see the vertices, indices and commands that a shader stored",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[INDEX_BUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[INDIRECT_BUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[VERTEX_BUFFER]");
        failures.bug("smaller levels are lost when level 0 gets another size",
            "TextureSuite.levelsKeepTheirTexels[2:1 1:2 0:8 0:4, finished between: false]",
            "TextureSuite.levelsKeepTheirTexels[2:1 1:2 0:8 0:4, finished between: true]");
        failures.bug("GL_TEXTURE_BASE_LEVEL is ignored",
            "SamplerSuite.aClampPicksTheLevel[base 1 and level 0]",
            "SamplerSuite.theLevelsOfImmutableStorageAreClamped[a base level past the last]",
            "TextureCopySuite.onlyTheLevelsBetweenBaseAndMaximumChange");
        failures.bug("GL_TEXTURE_SWIZZLE is ignored, although the extension is announced",
            "SamplerSuite.aSwizzleIsSetWithoutABinding");
        failures.bug("depth that is uploaded, cleared or copied keeps its bits, whatever the two formats are",
            "FramebufferSuite.aDepthStencilTextureDefinedAnewIsTheOneThatIsCleared",
            "TextureCopySuite.aCopyKeepsTheBits[DEPTH24_STENCIL8]",
            "TextureCopySuite.aDepthClearedWithShorts[with 16384]",
            "TextureCopySuite.depthIsAveraged[DEPTH_COMPONENT16]",
            "TextureCopySuite.depthIsCopiedIntoAnyFormat[DEPTH_COMPONENT16]",
            "TextureSuite.depthAndStencilGoToTheirAspects",
            "TextureSuite.texelsAreConverted[byte depth in 16 bits]",
            "TextureSuite.texelsAreConverted[byte depth]",
            "TextureSuite.texelsAreConverted[depth outside of 0 to 1]",
            "TextureSuite.texelsAreConverted[half float depth]",
            "TextureSuite.texelsAreConverted[int depth in 24 bits]",
            "TextureSuite.texelsAreConverted[int depth]",
            "TextureSuite.texelsAreConverted[short depth]",
            "TextureSuite.whatIsUploadedIsReadBack[DEPTH24_STENCIL8]");
        failures.bug("a depth blit copies depth and stencil together, unscaled and past the scissor",
            "BlitSuite.aStretchedStencilKeepsItsHighBit",
            "BlitSuite.depthAndStencilAloneOrStretched",
            "BlitSuite.depthWithoutStencil[LARGER]",
            "BlitSuite.depthWithoutStencil[LARGER_BETWEEN_TEXELS]");
        failures.bug("a blit ignores the scissor",
            "BlitSuite.theScissorCutsTheBlit");
        failures.bug("a blit within one image does nothing",
            "BlitSuite.withinOneImage");
        failures.bug("a blit reads past the smallest attachment",
            "BlitSuite.aSmallerAttachmentLimitsTheSource");
        failures.bug("an attachment of depth alone has the stencil too",
            "ClearSuite.depthAndStencilOfOneImageStayApart[one cleared, both attached]");
        failures.bug("a framebuffer without color attachment 0 has no size, and its depth cannot be read",
            "ReadbackSuite.depthIsReadWithoutAColorAttachment");
        failures.bug("a draw cannot sample its own target where it does not write",
            "StateSuite.anAttachedTextureIsSampledWhereItIsNotWritten");
        failures.bug("the polygon mode that was set last counts for both faces, although one of them is culled",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount[LINE, the culled face POINT, clockwise: false]",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount[LINE, the culled face POINT, clockwise: true]");
        failures.bug("glStencilMaskSeparate sets the mask of both faces",
            "ClearSuite.aClearTakesTheStencilMaskOfTheFront");
        failures.bug("glCopyTexImage converts between sRGB and linear colors",
            "TextureCopySuite.aFramebufferIsCopiedIntoAnyFormat[SRGB8_ALPHA8]",
            "TextureCopySuite.srgbTexelsAreCopiedAsTheyAre");
        failures.bug("points and lines vanish when both faces are culled",
            "StateSuite.cullingFollowsTheFrontFaceAndLeavesLines[GL_CCW, GL_FRONT_AND_BACK]");
        failures.bug("every clip distance that a shader writes clips, enabled or not",
            "StateSuite.aClipDistanceThatIsOffLeavesThePoint",
            "StateSuite.onlyEnabledClipDistancesClip");
        failures.bug("a program in use loses its shader when it is linked again and fails",
            "ComputeSuite.aProgramLinkedAgainWhileItIsUsedRunsItsNewShader");
        failures.bug("glUniformBlockBinding after a draw waits for the next program",
            "StateSuite.theNextDrawShowsAChange[the block's binding]");
        failures.bug("explicit uniform locations are ignored",
            "ProgramSuite.aProgramAnswersFromItsShaders[locations that nothing reads]",
            "ProgramSuite.anExplicitLocationIsTheOneOfTheUniform");
        failures.bug("the draws of one multi draw do not see each other in a logic op",
            "LogicOpSuite.theDrawsOfAMultiDrawReadEachOther[ELEMENTS]",
            "LogicOpSuite.theDrawsOfAMultiDrawReadEachOther[INDIRECT]");
        failures.bug("a program with 16 samplers has none left for the logic op",
            "LogicOpSuite.aProgramWithAllItsSamplersStillTakesALogicOp");
        failures.bug("a store goes to layer 0, whatever layer is bound",
            "ComputeSuite.aStoreReachesTheLayersOfItsBinding[one layer]",
            "ComputeSuite.aStoreReachesTheLayersOfItsBinding[one slice]");
        failures.bug("an image unit has the format of its texture, whatever format is bound",
            "ComputeSuite.anImageUnitOfAnotherFormatHasTheSameBits");
        failures.bug("gl_BaseVertex is the first vertex of glDrawArrays",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_BaseVertex, arrays]",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_BaseVertex, instanced arrays]",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_BaseVertex, multi arrays]");
        failures.bug("gl_InstanceID contains the base instance",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_InstanceID, base instance]");
        failures.bug("length() of a storage block is wrong",
            "ComputeSuite.anArrayIsAsLongAsItsBuffer",
            "VertexInputSuite.sixteenAttributesFromArraysAndConstants[no arrays, with a storage buffer]");
        failures.bug("a read into a pack buffer overwrites the bytes between its rows",
            "ReadbackSuite.aPackBufferTakesThreeBytesAPixelAtAnyOffset",
            "ReadbackSuite.thePackStateGivesEachPixelItsPlace[7x5 at -2,-1 into a pack buffer: true]",
            "ReadbackSuite.thePackStateGivesEachPixelItsPlace[8x8 at 0,0 into a pack buffer: true]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[FLAT, into a pack buffer: true]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[LINE_ARRAY, into a pack buffer: true]");
        failures.bug("glClearBufferData repeats the bytes of the value and does not convert it",
            "ClearSuite.theValueIsConvertedToTheElement");
        failures.bug("glGetTexImage gives the first image only",
            "TextureCopySuite.aLargeClearReachesEveryRowOfEveryLayer",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[FLAT_ARRAY, into a pack buffer: false]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[FLAT_ARRAY, into a pack buffer: true]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[VOLUME, into a pack buffer: false]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[VOLUME, into a pack buffer: true]");
        failures.bug("GL_UNPACK_IMAGE_HEIGHT, GL_UNPACK_SKIP_IMAGES and GL_UNPACK_SWAP_BYTES are ignored",
            "TextureSuite.swappedShortsStartAtTheSkippedImage",
            "TextureSuite.swappedTexelsAreConverted",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[FLAT_ARRAY, space between the images: true]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[VOLUME, space between the images: true]");
        failures.bug("a 1D array is a 2D texture, whose levels lose lines",
            "TextureCopySuite.mipmapsAverageEachImage[LINE_ARRAY]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[LINE_ARRAY, space between the images: false]");
        failures.bug("luminance, alpha and intensity are stored in 8 bits",
            "TextureCopySuite.aClearGivesEveryTexelTheValue[ALPHA16F]",
            "TextureCopySuite.floatsAreAveraged[LUMINANCE32F]");
        failures.bug("intensity has an alpha of 1",
            "TextureSuite.aLegacyFormatHasItsChannels[INTENSITY8]",
            "TextureSuite.aLegacyFormatHasItsChannels[INTENSITY]");
        failures.bug("glFlush submits nothing",
            "QuerySuite.aWaitEndsWhenTheWorkIsDone[POLL_THE_STATUS]",
            "QuerySuite.aWaitEndsWhenTheWorkIsDone[WITHOUT_THE_FLUSH_BIT]");
        failures.bug("a call that GL refuses raises no error, and some of them draw, write or throw",
            "BlitSuite.anErrorWritesNothing",
            "BufferSuite.aRefusedCallChangesNothing[clear from inside an element]",
            "BufferSuite.aRefusedCallChangesNothing[clear in a format that buffer textures lack]",
            "BufferSuite.aRefusedCallChangesNothing[clear of a mapped range]",
            "BufferSuite.aRefusedCallChangesNothing[clear of a part of an element]",
            "BufferSuite.aRefusedCallChangesNothing[clear of a whole mapped buffer]",
            "BufferSuite.aRefusedCallChangesNothing[clear of floats with an integer]",
            "BufferSuite.aRefusedCallChangesNothing[clear of integers with a color]",
            "BufferSuite.aRefusedCallChangesNothing[clear with a depth]",
            "BufferSuite.aRefusedCallChangesNothing[clear with an integer of type float]",
            "BufferSuite.aRefusedCallChangesNothing[clear with one channel of a packed type]",
            "BufferSuite.aRefusedCallChangesNothing[coherent map of data]",
            "BufferSuite.aRefusedCallChangesNothing[copy from a mapped buffer]",
            "BufferSuite.aRefusedCallChangesNothing[copy into a mapped buffer]",
            "BufferSuite.aRefusedCallChangesNothing[map for neither]",
            "BufferSuite.aRefusedCallChangesNothing[map for reading of storage for writing]",
            "BufferSuite.aRefusedCallChangesNothing[map for reading that invalidates the buffer]",
            "BufferSuite.aRefusedCallChangesNothing[map for reading that invalidates the range]",
            "BufferSuite.aRefusedCallChangesNothing[map for reading with flushes]",
            "BufferSuite.aRefusedCallChangesNothing[map for reading, unsynchronized]",
            "BufferSuite.aRefusedCallChangesNothing[map for writing of storage for reading]",
            "BufferSuite.aRefusedCallChangesNothing[map from before the start]",
            "BufferSuite.aRefusedCallChangesNothing[map past the end]",
            "BufferSuite.aRefusedCallChangesNothing[map with an unknown access]",
            "BufferSuite.aRefusedCallChangesNothing[map with an unknown bit]",
            "BufferSuite.aRefusedCallChangesNothing[sub data into a mapped range]",
            "BufferSuite.aRefusedCallChangesNothing[sub data into static storage]",
            "BufferSuite.theCopyIsWhatTheBufferHolds[sub data into storage without flags]",
            "ClearSuite.anErrorClearsNothing",
            "DrawSuite.anErrorDrawsNothing",
            "FramebufferSuite.anErrorChangesNothing",
            "ReadbackSuite.anErrorOfThePackBufferReadsNothing",
            "ReadbackSuite.anErrorReadsNothing",
            "TextureSuite.anErrorChangesNothing");
        failures.bug("a uniform set by a call of another size changes in part, and a sampler takes a unit that does not exist",
            "ProgramSuite.aUniformIsSetDrawnAndRead[glUniform2, one int]",
            "ProgramSuite.aUniformIsSetDrawnAndRead[glUniform3, one float]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[a mat4 from a mat3]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[a mat4 from a vector]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[a sampler past the last unit]",
            "ProgramSuite.aValueThatDoesNotFitChangesNothing[a vec3 from two]");
        failures.bug("an incomplete texture is sampled, not black",
            "SamplerSuite.anIncompleteTextureReadsOpaqueBlack[without mipmaps]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a base level without an image]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a level of another format]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a maximum below the base level]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a volume without the last level of its depth]",
            "SamplerSuite.onlyACompleteTextureIsSampled[from base level 1 without its last level]",
            "SamplerSuite.onlyACompleteTextureIsSampled[not square, up to the last of the shorter side]",
            "SamplerSuite.onlyACompleteTextureIsSampled[without its last level]",
            "StateSuite.theNextDrawShowsAChange[a texture that becomes complete]",
            "StateSuite.theNextDrawShowsAChange[the texture's completeness]",
            "TextureSuite.aLinearFilterMakesAnIntegerTextureIncomplete");
    }

    private static void wrongAnswers(KnownFailures failures) {
        failures.bug("every framebuffer is complete",
            "FramebufferSuite.theStatusFollowsTheAttachedTexture",
            "FramebufferSuite.theseFramebuffersAreIncomplete",
            "FramebufferSuite.whereDriversDifferTheStatusIsMesas");
        failures.bug("attributes come without their matrix and array types, and with those that nothing reads",
            "ProgramSuite.aProgramAnswersFromItsShaders[a location for each column]",
            "ProgramSuite.aProgramAnswersFromItsShaders[a location for each element]",
            "ProgramSuite.aProgramAnswersFromItsShaders[an attribute nothing reads]",
            "ProgramSuite.aProgramAnswersFromItsShaders[attribute arrays]",
            "ProgramSuite.aProgramAnswersFromItsShaders[attributes]");
        failures.bug("uniforms of blocks and the blocks are not listed",
            "ProgramSuite.aProgramAnswersFromItsShaders[blocks by name]",
            "ProgramSuite.aProgramAnswersFromItsShaders[blocks]",
            "ProgramSuite.aProgramAnswersFromItsShaders[uniforms]");
        failures.bug("an image is listed as a vec4",
            "ProgramSuite.aProgramAnswersFromItsShaders[images]");
        failures.bug("a sampler is listed as a sampler2D",
            "ProgramSuite.aProgramAnswersFromItsShaders[types of samplers]");
        failures.bug("the elements of a sampler array have no location",
            "ProgramSuite.aProgramAnswersFromItsShaders[locations of a sampler array]");
        failures.bug("a uniform that nothing reads has a location",
            "ProgramSuite.aProgramAnswersFromItsShaders[names without a location]");
        failures.bug("a program does not tell the layout of its stages",
            "ProgramSuite.aProgramAnswersFromItsShaders[geometry]",
            "ProgramSuite.aProgramAnswersFromItsShaders[tessellation by default]",
            "ProgramSuite.aProgramAnswersFromItsShaders[tessellation]");
        failures.bug("every linked program is valid",
            "ProgramSuite.validationFailsForTwoSamplerTypesOnOneUnit");
        failures.bug("a source that is cut to the buffer is one character too long",
            "ProgramSuite.aSourceIsCutToTheBuffer");
        failures.bug("a NUL belongs to the name of a uniform",
            "ProgramSuite.aNameIsFoundAsBytes[u\0]");
        failures.bug("only the parameters that are sampled with read back",
            "SamplerSuite.parametersOfLaterVersionsReadBack",
            "SamplerSuite.parametersReadBack");
        failures.bug("levels tell their size and internal format only",
            "SamplerSuite.aCompressedLevelTellsItsSize",
            "SamplerSuite.aLevelAnswersForItsImage");
        failures.bug("attached levels have one format, and no component type",
            "FramebufferSuite.anAttachedLevelAnswersForItself");
        failures.bug("a fence tells its status only",
            "QuerySuite.aFenceDescribesItself");
        failures.bug("a stencil attachment has no component type",
            "FramebufferSuite.whereDriversDifferTheAnswerIsMesas[stencil type]");
        failures.bug("names become objects too early or too late",
            "BufferSuite.theFirstBindMakesTheBuffer",
            "FramebufferSuite.aNameIsAnObjectFromItsFirstBind",
            "QuerySuite.aNameIsAQueryOnceItWasUsed",
            "TextureSuite.aNameIsATextureFromItsFirstBindUntilItsDelete",
            "VertexInputSuite.aNameIsAVertexArrayFromItsFirstBindUntilItsDelete");
        failures.bug("glBufferData leaves GL_BUFFER_STORAGE_FLAGS at 0",
            "BufferSuite.theStorageFlagsOfAMutableBufferAllowEverything");
        failures.bug("a uniform that GLSM renames, because it is a word of another version, keeps its new name",
            "ProgramSuite.aProgramAnswersFromItsShaders[names that Vulkan reserves]");
    }

    private static void missingFeatures(KnownFailures failures) {
        failures.missing("drawing into all layers at once; SDL has no layered targets",
            "ClearSuite.aMaskHoldsForEveryLayer[2D array]",
            "ClearSuite.aMaskHoldsForEveryLayer[volume]",
            "DrawSuite.theVertexShaderChoosesTheLayer");
        failures.missing("single layers and slices as attachments; SDL has them",
            "BlitSuite.slicesAndLayers",
            "ClearSuite.aLayerClearedAgainKeepsItsNeighborsClear",
            "ClearSuite.aPassWithFewerLayersKeepsTheClearOfTheRest",
            "ClearSuite.layersAreClearedApartAndTogether",
            "ClearSuite.layersOnlyOneAttachmentHasAreClearedToo",
            "FramebufferSuite.anAttachmentAnswersForItsImage",
            "FramebufferSuite.depthAndStencilOfALayerAreWritten",
            "FramebufferSuite.everyPartIsWrittenAloneAndTogether",
            "FramebufferSuite.theseFramebuffersAreComplete[last layer of a 1D array]",
            "FramebufferSuite.theseFramebuffersAreComplete[last slice of a 3D texture]",
            "LogicOpSuite.aTargetOfAnyKindIsRead[LAYER]",
            "LogicOpSuite.aTargetOfAnyKindIsRead[SLICE]",
            "ReadbackSuite.oneLayerIsRead");
        failures.missing("more than one sample; SDL has them",
            "BlitSuite.samplesAreAveraged",
            "BlitSuite.samplesStaySamples",
            "FramebufferSuite.theSampleCountIsThatOfTheDrawFramebuffer");
        failures.missing("the faces of a cube map as images of their own; SDL has them",
            "ReadbackSuite.oneLevelOfACubeFaceIsRead",
            "SamplerSuite.theEdgesOfACubeAreFilteredAcrossFaces",
            "TextureCopySuite.aClearTakesAllImagesOfOneLevel[CUBE_MAP]",
            "TextureCopySuite.mipmapsAverageEachImage[CUBE_MAP]");
        failures.missing("geometry and tessellation shaders; SDL has none",
            "ComputeSuite.aGeometryShaderStoresIntoAVolume",
            "DrawSuite.aGeometryShaderTakesTheModesOfItsInput",
            "DrawSuite.aUniformAndASamplerOfTheGeometryStageReachThePixels",
            "DrawSuite.everyModeCoversItsPixels[line strip with adjacency]",
            "DrawSuite.everyModeCoversItsPixels[triangles with adjacency]",
            "DrawSuite.onlyTheBuiltinsOfTheLastStageCount",
            "ProgramSuite.theShaderThatWritesDepthKeepsTheDefaults[evaluation]",
            "ProgramSuite.theShaderThatWritesDepthKeepsTheDefaults[geometry]",
            "StateSuite.aPointOfTheLastStageHasItsSize",
            "TessellationSuite.aHigherLevelSplitsThePatch",
            "TessellationSuite.aPatchOfLevelOneCoversWhatItsTriangleCovers",
            "TessellationSuite.aQuadDomainCoversTheSquare",
            "TessellationSuite.theOrderOfTheEvaluationShaderDecidesTheFace",
            "TessellationSuite.thePatchSizeChangesBetweenTwoDraws",
            "TessellationSuite.theStagesReadTheirOwnBlocksAndTheDepthIsMappedOnce");
        failures.missing("images in vertex and fragment shaders; SDL has loads, stores come with SDL 3.6",
            "ComputeSuite.aDrawSamplesAndLoadsWhatTheDrawsBeforeStored",
            "ComputeSuite.atomicsOnAnotherImageLeaveTheVoxelsAlone",
            "ComputeSuite.lightSpreadsFromTheVoxelsToTheScreen",
            "ComputeSuite.oneTextureIsSampledAndStoredToInOneDraw",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[IMAGE_LOAD]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[FRAMEBUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[IMAGE_LOAD]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[TEXTURE_FETCH]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[TEXTURE_UPDATE]",
            "StateSuite.theNextDrawShowsAChange[the image unit's image]");
        failures.missing("queries of primitives; SDL has none, not even in 3.6",
            "QuerySuite.primitivesAreCountedAsTheyAreMade",
            "QuerySuite.queriesOfOtherKindsCountAtTheSameTime");
        failures.missing("queries of samples and time; they come with SDL 3.6",
            "LogicOpSuite.aQueryCountsTheSamplesOfTheDrawsOnly",
            "QuerySuite.aQueryAddsUpItsDrawsAroundOtherWork",
            "QuerySuite.aQueryUsedAgainForgetsItsLastResult",
            "QuerySuite.anActiveQueryIsLeftAlone",
            "QuerySuite.anySamplesIsOneOrZero",
            "QuerySuite.deletingAnActiveQueryEndsIt",
            "QuerySuite.elapsedTimeIsMoreThanZero",
            "QuerySuite.everySampleOfAPixelCounts",
            "QuerySuite.pollingAQueryEndsWithoutAFlush",
            "QuerySuite.theSamplesOfAQuadAreItsArea",
            "QuerySuite.timesFollowTheOrderOfTheCalls",
            "QuerySuite.whatTheDepthTestRejectsDoesNotCount");
        failures.missing("more than one viewport; SDL has one",
            "StateSuite.aProgramThatChoosesItsViewportTakesTurnsWithOneThatDoesNot",
            "StateSuite.sixteenViewportsAreChosenByTheVertexShader");
        failures.missing("GL_FRAMEBUFFER_SRGB; an sRGB target is always encoded, and every blit and copy converts",
            "BlitSuite.srgbIsConvertedOnlyWhenEnabled[GL_FRAMEBUFFER_SRGB: false]",
            "ClearSuite.theSrgbSwitchOfTheClearCounts[encoded: false, masked: false, drawn after: false]",
            "ClearSuite.theSrgbSwitchOfTheClearCounts[encoded: false, masked: false, drawn after: true]",
            "ClearSuite.theSrgbSwitchOfTheClearCounts[encoded: false, masked: true, drawn after: false]",
            "LogicOpSuite.anSrgbTargetIsCombinedUnlessItIsWrittenAsSrgb",
            "StateSuite.theEncodingOfTheTargetChangedBetweenDrawsHolds");
        failures.missing("border colors; the texture repeats",
            "SamplerSuite.aWrapModeChoosesTheTexelOutsideTheTexture[clamp to border]",
            "SamplerSuite.theBorderHasItsColor");
        failures.missing("GL_MIRROR_CLAMP_TO_EDGE; the texture is mirrored on and on",
            "SamplerSuite.aWrapModeChoosesTheTexelOutsideTheTexture[mirror clamp to edge]");
        failures.missing("logic ops on integers",
            "LogicOpSuite.anIntegerTargetIsCombined");
        failures.missing("glPointSize",
            "StateSuite.aFixedFunctionPointHasTheSizeOfTheState",
            "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the maximum]",
            "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the minimum]",
            "StateSuite.aPointHasTheSizeOfTheStateOrTheProgram[the state's]",
            "StateSuite.thePointCoordinateStartsAtItsOrigin");
        failures.missing("polygons drawn as points; SDL has no such mode",
            "StateSuite.polygonsAreDrawnInTheirMode[POINT, nothing culled]",
            "StateSuite.polygonsAreDrawnInTheirMode[POINT, the back culled]",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount[POINT, the culled face LINE, clockwise: false]",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount[POINT, the culled face LINE, clockwise: true]");
        failures.missing("polygon offset of lines and points",
            "StateSuite.aPolygonOffsetDecidesBetweenQuads[lines]",
            "StateSuite.aPolygonOffsetDecidesBetweenQuads[points]");
        failures.missing("stencil masks and references for each face; SDL has one of each",
            "StateSuite.eachFaceKeepsItsOwnStencilState");
        failures.missing("sample masks and coverage; they need more than one sample, and SDL has the mask reserved",
            "StateSuite.samplesAreDropped");
        failures.missing("divisors above 1; reserved in SDL",
            "VertexInputSuite.aDivisorRepeatsAnElement[2147483647]",
            "VertexInputSuite.aDivisorRepeatsAnElement[2]",
            "VertexInputSuite.aDivisorRepeatsAnElement[3]");
        failures.missing("clip control",
            "StateSuite.clipControlMovesTheOriginAndTheDepthRange[upper left: false, zero to one: true]",
            "StateSuite.clipControlMovesTheOriginAndTheDepthRange[upper left: true, zero to one: false]",
            "StateSuite.clipControlMovesTheOriginAndTheDepthRange[upper left: true, zero to one: true]",
            "StateSuite.theOriginChangesBetweenTwoDraws");
        failures.missing("the constant alpha as a blend factor; SDL has the constant color only",
            "StateSuite.eachDrawBufferIsBlendedByItsState[blend color]");
        failures.missing("gl_DrawID",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, arrays with a hole]",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, elements with a hole]");
        failures.missing("vertex formats that SDL does not have",
            "VertexInputSuite.aVertexFormatReachesTheShader[bgra]",
            "VertexInputSuite.aVertexFormatReachesTheShader[double]",
            "VertexInputSuite.aVertexFormatReachesTheShader[fixed]",
            "VertexInputSuite.aVertexFormatReachesTheShader[int]",
            "VertexInputSuite.aVertexFormatReachesTheShader[packed bgra]",
            "VertexInputSuite.aVertexFormatReachesTheShader[packed floats]",
            "VertexInputSuite.aVertexFormatReachesTheShader[packed, signed]",
            "VertexInputSuite.aVertexFormatReachesTheShader[packed]",
            "VertexInputSuite.everyDrawReadsItsDoubles");
        failures.missing("more than one uniform block in a program, loose uniforms included",
            "ComputeSuite.eachDispatchSeesTheChangeBeforeIt[UNIFORM]",
            "ProgramSuite.blocksFollowTheirBindingsAndRanges");
        failures.missing("images of buffers",
            "ComputeSuite.aBufferIsLoadedAndStoredAsAnImage",
            "ComputeSuite.anImageBufferIsViewedAs");
        failures.missing("atomic counter buffers",
            "ComputeSuite.aCounterThatIsOnlyReadLeavesTheBufferToTheOtherBlock",
            "ComputeSuite.anAtomicCounterStartsAtItsOffsetAndFollowsItsBuffer",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[ATOMIC_COUNTERS]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[ATOMIC_COUNTERS]");
        failures.missing("buffer textures of other formats than 32-bit unsigned integers, and of a range",
            "ComputeSuite.whatIsDeclaredAndNotUsedNeedsNothing",
            "TextureSuite.aBufferIsReadInItsFormat",
            "TextureSuite.aBufferTextureAnswersForItsRange",
            "TextureSuite.aRangeOfABufferIsViewed");
        failures.missing("rectangle textures",
            "TextureSuite.aRectangleIsAddressedInTexels");
        failures.missing("volumes of integers in shaders",
            "TextureSuite.anIntegerIsReadExactly");
        failures.missing("texture 0",
            "TextureSuite.theDefaultTexturesAreApartFromEachOtherAndFromNames");
        failures.missing("glCopyTexSubImage into anything but 2D textures",
            "TextureCopySuite.aPartOfAnImageIsCopiedInto",
            "TextureCopySuite.imagesOfLinesAndFacesAreMadeFromTheFramebuffer");
        failures.missing("mipmaps of depth in anything but 2D textures",
            "TextureCopySuite.layersOfDepthAreAveragedApart");
        failures.missing("copies of framebuffer 0: its depth, and scaled captures",
            "ReadbackSuite.aScreenCaptureIsScaledDown[framebuffer 0: true]",
            "TextureCopySuite.framebufferZeroIsCopied[depth: true]");
    }

    private static void harmless(KnownFailures failures) {
        failures.harmless("a call that GL refuses raises no error",
            "BufferSuite.aRefusedCallRaisesAnError",
            "FramebufferSuite.whereDriversDifferTheAnswerIsMesas",
            "FramebufferSuite.whereDriversDifferTheErrorIsMesas",
            "ProgramSuite.aBadCallIsRefused",
            "ProgramSuite.aValueThatDoesNotFitIsRefused",
            "ProgramSuite.anImageUnitHasALimitOfItsOwn",
            "ProgramSuite.theUniformsOfAFailedRelinkAreGone",
            "QuerySuite.aBadCallIsRefused",
            "QuerySuite.aBadSyncCallIsRefused",
            "SamplerSuite.aParameterThatTheTargetDoesNotTakeIsAnError",
            "SamplerSuite.samplerObjectsRefuseWhatTheyDoNotHave",
            "TextureSuite.anErrorOfGl43ChangesNothing");
    }

    private static void unsafe(KnownFailures failures) {
        failures.unsafe("an integer texture that is stretched, filtered or copied to another kind stops the process",
            "BlitSuite.anErrorWritesNothing[filtered integers]",
            "BlitSuite.anErrorWritesNothing[integers into normalized texels]",
            "BlitSuite.anErrorWritesNothing[signed integers beside a color]",
            "BlitSuite.anErrorWritesNothing[unsigned into signed integers]",
            "BlitSuite.anIntegerTakesOneSample[FLIPPED_X]",
            "BlitSuite.integers[LARGER]",
            "BlitSuite.integers[LARGER_BETWEEN_TEXELS]",
            "BlitSuite.integers[TURNED_AND_CUT]",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[integers between texels]",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[integers between two levels]");
        failures.unsafe("a copy between ranges that overlap reaches the driver, and Metal can stop the process",
            "BufferSuite.aRefusedCallChangesNothing[copy onto itself]",
            "BufferSuite.aRefusedCallRaisesAnError[copy onto itself]");
        failures.unsafe("SDL GPU does not check the range, and a write past the buffer or image can crash the driver",
            "BufferSuite.aRefusedCallChangesNothing[sub data before the start]",
            "BufferSuite.aRefusedCallChangesNothing[sub data past the end]",
            "BufferSuite.aRefusedCallRaisesAnError[sub data before the start]",
            "BufferSuite.aRefusedCallRaisesAnError[sub data past the end]",
            "BufferSuite.theCopyIsWhatTheBufferHolds[sub data past the end]",
            "ReadbackSuite.anErrorOfThePackBufferReadsNothing[before the start]",
            "ReadbackSuite.anErrorOfThePackBufferReadsNothing[past the end]",
            "TextureSuite.anErrorChangesNothing[a part past the edge]");
        failures.unsafe("group counts that are too large, or that a mapped write has not brought yet, reach the driver, which can hang or lose the device",
            "ComputeSuite.aPersistentlyMappedBufferHasTheGroupCounts",
            "ComputeSuite.anErrorDispatchesNothing");
        failures.unsafe("a level that the image does not have reaches the driver",
            "ComputeSuite.anImageUnitWithoutItsLevelLoadsZeroAndStoresNothing");
        failures.unsafe("the stores of two stages of one draw into one buffer sometimes get lost",
            "ComputeSuite.everyGraphicsStageCountsIntoOneBuffer");
        failures.unsafe("a cube array is made as a 2D texture, which stops the process on some drivers",
            "FramebufferSuite.everyPartIsWrittenAloneAndTogether[faces of a cube array]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[CUBE_ARRAY to FLAT_ARRAY, level 0 to 0]",
            "TextureCopySuite.aClearTakesAllImagesOfOneLevel[CUBE_ARRAY]",
            "TextureCopySuite.aPartOfAnImageIsCopiedInto[CUBE_ARRAY, RGBA8]",
            "TextureCopySuite.mipmapsAverageEachImage[CUBE_ARRAY]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[CUBE_ARRAY, into a pack buffer: false]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[CUBE_ARRAY, into a pack buffer: true]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[CUBE_ARRAY, space between the images: false]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[CUBE_ARRAY, space between the images: true]");
        failures.unsafe("SDL GPU compares with a color texture, which is undefined",
            "SamplerSuite.anEmptyUnitFailsEveryComparison");
        failures.unsafe("blending beside an integer attachment stops the process",
            "StateSuite.aGapInTheDrawBuffersLeavesTheIntegerSlotUnblended");
        failures.unsafe("an upload of stencil is as long as its pixels, and the texture has depth beside them",
            "TextureSuite.aStencilHasTheLowBitsOfItsPixel");
        failures.unsafe("depth and stencil are uploaded with one copy, and only depth is sampled",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[depth beside stencil between texels]",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[stencil alone between texels]",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[stencil alone]",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[stencil beside depth between texels]",
            "SamplerSuite.aFilterThatTheFormatDoesNotTakeMakesItIncomplete[stencil beside depth]");
        failures.unsafe("a 1D array and each face of a cube are 2D textures, which the shader reads as what it declares",
            "SamplerSuite.onlyACompleteTextureIsSampled[a 1D array with more lines than texels]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a cube without one face of its last level]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a cube]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a face of another size]",
            "SamplerSuite.onlyACompleteTextureIsSampled[five faces]");
        failures.unsafe("a size or a place that the image does not have reaches the driver, which can stop the process",
            "FramebufferSuite.anErrorChangesNothing[storage of a negative size]",
            "FramebufferSuite.anErrorChangesNothing[storage past the limit]",
            "FramebufferSuite.theseFramebuffersAreIncomplete[renderbuffer with empty storage]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a level of another size]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[CUBE_MAP to FLAT, level 0 to 0]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[FLAT_ARRAY to LINE_ARRAY, level 0 to 0]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[LINE_ARRAY to FLAT_ARRAY, level 0 to 0]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[VOLUME to CUBE_MAP, level 0 to 0]",
            "TextureCopySuite.anErrorChangesNothing",
            "TextureSuite.anErrorChangesNothing[a cube array of seven faces]",
            "TextureSuite.anErrorChangesNothing[a cube face that is not square]",
            "TextureSuite.anErrorChangesNothing[a level past the limit]",
            "TextureSuite.anErrorChangesNothing[a negative size]",
            "TextureSuite.anErrorChangesNothing[a part before the edge]",
            "TextureSuite.anErrorChangesNothing[a part far past the edge]",
            "TextureSuite.anErrorChangesNothing[a rectangle past the limit]",
            "TextureSuite.anErrorChangesNothing[a slice past the last]",
            "TextureSuite.anErrorChangesNothing[depth in 3D]",
            "TextureSuite.anErrorChangesNothing[more lines than an array has]");
    }

    private static void onMetal(KnownFailures failures) {
        failures.bug("stencil values from 128 on are 255",
            "ClearSuite.aStencilValueIsClearedBitByBit[0xC3, after a draw: false]",
            "ClearSuite.aStencilValueIsClearedBitByBit[0xC3, after a draw: true]",
            "StateSuite.aStencilReferenceKeepsItsBits[128]",
            "StateSuite.aStencilReferenceKeepsItsBits[195]");
        failures.bug("the largest index always cuts a strip",
            "PrimitiveRestartSuite.aLargestIndexWrittenAfterADrawIsAVertex",
            "PrimitiveRestartSuite.theLargestIndexIsAVertex");
        failures.bug("depth that is uploaded, cleared or copied keeps its bits, whatever the two formats are",
            "TextureCopySuite.aClearGivesEveryTexelTheValue[DEPTH24_STENCIL8]");
        failures.missing("gl_DrawID",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw[gl_DrawID, commands]",
            "VertexInputSuite.sixteenAttributesFromArraysAndConstants[no arrays, with gl_DrawID]");
        failures.missing("GL_TEXTURE_LOD_BIAS",
            "SamplerSuite.aClampPicksTheLevel[bias 1 and level 0]");
        failures.unsafe("black by chance: the volume reads black with all of its levels too",
            "SamplerSuite.onlyACompleteTextureIsSampled[a volume without the last level of its depth]");
        failures.unsafe("a point has an undefined size on Metal without gl_PointSize",
            "DrawSuite.everyModeCoversItsPixels[points]");
    }

    private static void onVulkan(KnownFailures failures) {
        failures.bug("a framebuffer with only depth, or with a gap in its draw buffers, draws one pixel",
            "ClearSuite.aMaskAndAScissorKeepTheRest[after a draw: false, scissor: false, color mask: true]",
            "ClearSuite.aMaskAndAScissorKeepTheRest[after a draw: false, scissor: true, color mask: false]",
            "ClearSuite.aMaskAndAScissorKeepTheRest[after a draw: false, scissor: true, color mask: true]",
            "ClearSuite.aMaskAndAScissorKeepTheRest[after a draw: true, scissor: false, color mask: true]",
            "ClearSuite.aMaskAndAScissorKeepTheRest[after a draw: true, scissor: true, color mask: false]",
            "ClearSuite.aMaskAndAScissorKeepTheRest[after a draw: true, scissor: true, color mask: true]",
            "FramebufferSuite.aDeletedAttachmentLeavesTheBoundFramebuffer");
        failures.bug("a clear is cut to the smallest attachment of the next pass",
            "ClearSuite.aDrawIntoASmallerFramebufferDoesNotShrinkTheClear");
        failures.bug("smaller levels of a volume are wrong, a bug of SDL",
            "TextureCopySuite.mipmapsAverageEachImage[VOLUME]",
            "TextureCopySuite.mipmapsOfWideImagesAreComplete[VOLUME of 64x16x4]");
        failures.bug("GL_TEXTURE_SWIZZLE is ignored, and only Metal repeats a depth in every channel",
            "SamplerSuite.theSwizzleOfADepthTextureIsAppliedWithAndWithoutTheComparison");
        failures.unsafe("SDL GPU binds a 2D image where the shader has a buffer, which crashes lavapipe",
            "ComputeSuite.aBufferIsLoadedAndStoredAsAnImage",
            "ComputeSuite.anImageBufferIsViewedAs");
        failures.unsafe("SDL uploads depth and stencil with one copy, which Vulkan forbids and RADV crashes in",
            "FramebufferSuite.aDepthStencilTextureDefinedAnewIsTheOneThatIsCleared",
            "TextureCopySuite.aClearGivesEveryTexelTheValue[DEPTH24_STENCIL8]",
            "TextureCopySuite.aCopyKeepsTheBits[DEPTH24_STENCIL8]",
            "TextureSuite.depthAndStencilGoToTheirAspects",
            "TextureSuite.whatIsUploadedIsReadBack[DEPTH24_STENCIL8]");
        failures.unsafe("the pipeline has one descriptor for the whole array, and the shader reads past it",
            "SamplerSuite.eachElementOfASamplerArrayReadsItsUnit");
        failures.unsafe("Vulkan leaves a draw undefined that samples its own target",
            "StateSuite.anAttachedTextureIsSampledWhereItIsNotWritten");
        failures.unsafe("a cube map without a face gets one layer, and Vulkan forbids a cube view of it, which stops the process on KosmicKrisp",
            "TextureSuite.anErrorChangesNothing[a cube map without a face]");
    }

    private static void onLlvmpipe(KnownFailures failures) {
        failures.unsafe("black by chance: the volume reads black with all of its levels too",
            "SamplerSuite.onlyACompleteTextureIsSampled[a volume without the last level of its depth]");
    }

    /** What Vulkan forbids and can hang a graphics card. */
    private static void onVulkanHardware(KnownFailures failures) {
        failures.unsafe("a copy between two depth formats, which Vulkan does not have",
            "BlitSuite.anErrorWritesNothing[depth of another format]",
            "BlitSuite.anErrorWritesNothing[stencil beside depth of another format]",
            "TextureCopySuite.depthIsCopiedIntoAnyFormat[DEPTH_COMPONENT16]",
            "TextureCopySuite.depthIsCopiedIntoAnyFormat[DEPTH_COMPONENT24]");
        failures.unsafe("a buffer has only the usages of the target that it was made through",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, CLEAR]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, COPY]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, MAP]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, MAP_WHOLE]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, NAMED_DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, NAMED_SUB_DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, SIZE_THEN_SUB_DATA]",
            "BufferSuite.eachDrawSeesTheWriteBeforeIt[STORAGE, SUB_DATA]",
            "ComputeSuite.aRangeBindingWritesOnlyTheRange",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[INDEX_BUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[VERTEX_BUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[INDEX_BUFFER]",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADraw[VERTEX_BUFFER]",
            "PrimitiveRestartSuite.aLargestIndexWrittenAfterADrawIsAVertex[a dispatch]",
            "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[a dispatch, FLAT]",
            "PrimitiveRestartSuite.theNextDrawReadsTheNewIndices[a dispatch, RESTART]",
            "StateSuite.theNextDrawShowsAChange[the storage buffer's data]");
        failures.unsafe("SDL makes views of slices that the smaller levels of a volume do not have",
            "ComputeSuite.aClearReachesEverySliceOfAVolumeOfIntegers",
            "SamplerSuite.onlyACompleteTextureIsSampled[a volume whose depth is the longest]",
            "SamplerSuite.onlyACompleteTextureIsSampled[a volume without the last level of its depth]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[FLAT_ARRAY to VOLUME, level 0 to 0]",
            "TextureCopySuite.aBoxOfTexelsIsCopied[VOLUME to VOLUME, level 0 to 0]",
            "TextureCopySuite.aClearTakesAllImagesOfOneLevel[VOLUME]",
            "TextureCopySuite.aPartOfAnImageIsCopiedInto[VOLUME, RGB8]",
            "TextureCopySuite.aPartOfAnImageIsCopiedInto[VOLUME, RGBA8]",
            "TextureCopySuite.mipmapsAverageEachImage[VOLUME]",
            "TextureCopySuite.mipmapsOfWideImagesAreComplete[VOLUME of 64x16x4]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[VOLUME, into a pack buffer: false]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[VOLUME, into a pack buffer: true]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[VOLUME, space between the images: false]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[VOLUME, space between the images: true]");
        failures.unsafe("points are drawn without gl_PointSize, which leaves their size undefined",
            "ComputeSuite.aGeometryShaderStoresIntoAVolume",
            "DrawSuite.everyModeCoversItsPixels[points]",
            "StateSuite.aClipDistanceThatIsOffLeavesThePoint",
            "StateSuite.aFixedFunctionPointHasTheSizeOfTheState",
            "StateSuite.thePointCoordinateStartsAtItsOrigin");
        failures.unsafe("the shader gets an image of another kind than it declares",
            "ComputeSuite.anImageUnitOfAnotherFormatHasTheSameBits",
            "ComputeSuite.theUseThatTheBarrierNamesSeesTheStoreOfADispatch[IMAGE_LOAD]",
            "SamplerSuite.anEmptyUnitReadsOpaqueBlack",
            "SamplerSuite.onlyACompleteTextureIsSampled[a 2D array with more layers than texels]",
            "SamplerSuite.theEdgesOfACubeAreFilteredAcrossFaces",
            "StateSuite.theNextDrawShowsAChange[the image unit's image]",
            "TextureSuite.aLinearFilterMakesAnIntegerTextureIncomplete",
            "TextureSuite.anIntegerIsReadExactly",
            "TextureSuite.swappedShortsStartAtTheSkippedImage");
        failures.unsafe("the shader or the pipeline needs a feature that the device was made without",
            "DrawSuite.aShaderReadsWhatGlSaysOfItsDraw",
            "DrawSuite.theVertexShaderChoosesTheLayer",
            "StateSuite.aPolygonOffsetDecidesBetweenQuads[a bias of 0.1 clamped to 0.001]",
            "TextureSuite.aRectangleIsAddressedInTexels",
            "VertexInputSuite.sixteenAttributesFromArraysAndConstants[no arrays, with gl_DrawID]");
        failures.unsafe("the stages do not fit together without the geometry shader",
            "DrawSuite.aUniformAndASamplerOfTheGeometryStageReachThePixels");
        failures.unsafe("the device reads commands that are none, or indices and vertices that do not exist",
            "DrawSuite.anErrorDrawsNothing",
            "DrawSuite.eachIndirectCommandDrawsOnce[4 commands, stride 32, offset 16]",
            "DrawSuite.eachIndirectCommandDrawsOnce[64 commands, stride 32, offset 16]",
            "DrawSuite.everyCallPaintsItsCells[indirect commands that overlap]",
            "DrawSuite.everyCallPaintsItsCells[indirect with gaps]");
        failures.unsafe("the image has a format that cannot be attached there",
            "FramebufferSuite.theseFramebuffersAreIncomplete");
        failures.unsafe("one image is read and written at the same time in the layout of one of both",
            "ComputeSuite.eachLevelIsMadeByADispatchThatSamplesThemAll",
            "TextureCopySuite.aDrawSamplesOneLevelWhileAnotherIsAttached",
            "TextureCopySuite.aTextureIsCopiedIntoItself[LEFT into RIGHT]");
        failures.unsafe("the smaller levels of a 1D array lose lines, and uploads go past their edge",
            "TextureCopySuite.aPartOfAnImageIsCopiedInto[LINE_ARRAY, RGBA8]",
            "TextureCopySuite.mipmapsAverageEachImage[LINE_ARRAY]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[LINE_ARRAY, into a pack buffer: false]",
            "TextureCopySuite.thePackStateGivesEachTexelItsPlace[LINE_ARRAY, into a pack buffer: true]",
            "TextureSuite.theUnpackStateGivesEachTexelItsPlace[LINE_ARRAY, space between the images: false]");
        failures.unsafe("vertices that are not aligned are passed on, which can hang the device",
            "VertexInputSuite.aVertexFormatReachesTheShader[float]",
            "VertexInputSuite.aVertexFormatReachesTheShader[half]",
            "VertexInputSuite.aVertexFormatReachesTheShader[short]",
            "VertexInputSuite.aVertexFormatReachesTheShader[signed integers]",
            "VertexInputSuite.aVertexFormatReachesTheShader[unsigned int]",
            "VertexInputSuite.aVertexFormatReachesTheShader[unsigned short]",
            "VertexInputSuite.anAttributeIsReadAtAnyOffsetAndStride[one float, stride 0, offset 2]",
            "VertexInputSuite.anAttributeIsReadAtAnyOffsetAndStride[one float, stride 6, offset 0]",
            "VertexInputSuite.twoAttributesOfOneBufferStartApart[bytes, 8 KiB behind the cells]");
    }

    private static void onKosmicKrisp(KnownFailures failures) {
        failures.driver("KosmicKrisp fills all polygons",
            "StateSuite.polygonsAreDrawnInTheirMode[LINE, nothing culled]");
    }

    private static void withLineMode(KnownFailures failures) {
        failures.bug("the polygon mode that was set last counts for both faces, although one of them is culled",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount[FILL, the culled face LINE, clockwise: false]",
            "StateSuite.theModeOfTheCulledFaceDoesNotCount[FILL, the culled face LINE, clockwise: true]");
    }

    private static void withDepthOf24Bits(KnownFailures failures) {
        failures.bug("depth that is uploaded, cleared or copied keeps its bits, whatever the two formats are",
            "BlitSuite.depthWithoutStencil[MOVED]",
            "BlitSuite.depthWithoutStencil[SAME]",
            "TextureCopySuite.depthIsAveraged[DEPTH_COMPONENT24]",
            "TextureCopySuite.depthIsCopiedIntoAnyFormat[DEPTH_COMPONENT24]",
            "TextureSuite.texelsAreConverted[float depth in 24 bits]");
    }
}
