package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.threading.ThreadRegistry;
import com.gtnewhorizons.angelica.vulkan.debug.DebugGroups;
import com.gtnewhorizons.angelica.vulkan.descriptor.DescriptorAllocator;
import com.gtnewhorizons.angelica.vulkan.frame.CommandRecorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.RecorderLayer;
import com.gtnewhorizons.angelica.vulkan.pipeline.DynamicStateApplier;
import com.gtnewhorizons.angelica.vulkan.pipeline.PipelineBinder;
import com.gtnewhorizons.angelica.vulkan.pipeline.RenderingScope;
import com.gtnewhorizons.angelica.vulkan.pipeline.VertexInputBinder;
import com.gtnewhorizons.angelica.vulkan.query.RecorderQueries;
import com.gtnewhorizons.angelica.vulkan.resource.BufferRecorder;
import com.gtnewhorizons.angelica.vulkan.resource.ImageUploader;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;
import com.gtnewhorizons.angelica.vulkan.shader.VulkanProgram;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;

public final class RecorderState extends ThreadRegistry.Owned implements RecorderLayer {

    private final VulkanSession session;
    public final Recorder recorder;
    public final RecorderQueries queries;
    public final RenderingScope scope;
    final BufferRecorder buffers;
    final ImageUploader images;
    final DescriptorAllocator descriptors;
    final PipelineBinder graphics;
    final PipelineBinder compute;
    final DynamicStateApplier dynamicState;
    final VertexInputBinder vertexBuffers;
    final SamplerMapping.Desc samplerDesc = new SamplerMapping.Desc();

    final StateTracker tracker;
    final DynamicInputs dynamicInputs;
    final VertexInputs vertexInputs;
    final ResourceBinder resources;
    final ResourceBinder computeResources;
    final DrawCall drawCall;
    final TextureUploads textureUploads;
    final TextureReadback textureReadback;
    final TextureCopies textureCopies;
    final Clears clears;
    final ReadPixels readPixels;
    final Blits blits;
    final LogicOpPass logicOp;
    final CopyTex copyTex;
    final Mipmaps mipmaps;

    @Nullable VulkanProgram currentProgram;
    @Nullable DebugGroups groups;

    RecorderState(VulkanSession session, Recorder recorder) {
        this.session = session;
        this.recorder = recorder;
        final VkDevice device = session.device.handle();
        final CommandRecorder commands = recorder.commands();
        descriptors = DescriptorAllocator.attach(device, recorder, session.recorders::retireAfterSubmitted);
        queries = RecorderQueries.attach(recorder, session.recorders, session.device);
        scope = new RenderingScope(commands, recorder.uses(), queries);
        buffers = new BufferRecorder(session.recorders, recorder);
        images = new ImageUploader(recorder);
        graphics = new PipelineBinder(device, session.pipelines, commands, recorder.uses(), descriptors, VK10.VK_PIPELINE_BIND_POINT_GRAPHICS);
        compute = new PipelineBinder(device, session.pipelines, commands, recorder.uses(), descriptors, VK10.VK_PIPELINE_BIND_POINT_COMPUTE);
        dynamicState = new DynamicStateApplier(commands);
        vertexBuffers = new VertexInputBinder(commands);

        tracker = new StateTracker();
        dynamicInputs = new DynamicInputs(session.caps);
        vertexInputs = new VertexInputs(session, this);
        resources = new ResourceBinder(session, this, graphics);
        computeResources = new ResourceBinder(session, this, compute);
        drawCall = new DrawCall(session, this);
        textureUploads = new TextureUploads(session, this);
        textureReadback = new TextureReadback(session, this);
        textureCopies = new TextureCopies(session, this);
        clears = new Clears(session, this);
        readPixels = new ReadPixels(session, this);
        blits = new Blits(session, this);
        logicOp = new LogicOpPass(session, this);
        copyTex = new CopyTex(session, this);
        mipmaps = new Mipmaps(session, this);
        recorder.addLayer(this);
    }

    void forgetGraphics() {
        graphics.reset();
        vertexBuffers.reset();
    }

    @Override
    public void destroy() {
        session.forget(this);
    }
}
