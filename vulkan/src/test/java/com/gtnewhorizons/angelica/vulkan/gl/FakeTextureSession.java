package com.gtnewhorizons.angelica.vulkan.gl;

import com.gtnewhorizons.angelica.glsm.testutil.Reflect;
import com.gtnewhorizons.angelica.vulkan.device.TestCaps;
import com.gtnewhorizons.angelica.vulkan.device.VkCaps;
import com.gtnewhorizons.angelica.vulkan.frame.Recorder;
import com.gtnewhorizons.angelica.vulkan.frame.Recorders;
import com.gtnewhorizons.angelica.vulkan.memory.DeferredDestroyQueue;
import com.gtnewhorizons.angelica.vulkan.resource.FakeImages;
import com.gtnewhorizons.angelica.vulkan.resource.FormatInfo;
import com.gtnewhorizons.angelica.vulkan.resource.IdleRecorder;
import com.gtnewhorizons.angelica.vulkan.resource.SamplerMapping;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class FakeTextureSession {

    final FakeImages images = new FakeImages();
    final DeferredDestroyQueue retired = new DeferredDestroyQueue();
    final VulkanSession session = Reflect.allocate(VulkanSession.class);
    final RecorderState state = Reflect.allocate(RecorderState.class);
    final TextureUploads uploads;
    final Samplers samplers;
    private final List<TextureObject> textures = new ArrayList<>();

    FakeTextureSession() {
        final Recorders recorders = Reflect.allocate(Recorders.class);
        Reflect.set(recorders, "deferred", retired);
        Reflect.set(recorders, "alone", true);
        final Recorder recorder = IdleRecorder.create();
        Reflect.set(recorder, "recorders", recorders);
        Reflect.set(recorder, "thread", new WeakReference<>(Thread.currentThread()));
        Reflect.set(state, "recorder", recorder);
        final VkCaps caps = TestCaps.without();
        Reflect.set(session, "caps", caps);
        Reflect.set(session, "recorders", recorders);
        Reflect.set(session, "images", images.allocator);
        Reflect.set(session, "formats", images.formats);
        Reflect.set(session, "limits", new GlLimits(caps));
        Reflect.set(session, "samplerMapping", new SamplerMapping(SamplerMapping.Limits.of(caps)));
        Reflect.set(session, "textures", new Textures(session));
        samplers = new Samplers(session);
        Reflect.set(session, "samplers", samplers);
        uploads = new TextureUploads(session, state);
    }

    FormatInfo format(int internalFormat) {
        return images.formats.resolve(internalFormat);
    }

    TextureObject texture(int target) {
        final TextureObject t = new TextureObject(textures.size() + 1, target);
        textures.add(t);
        return t;
    }

    void define(TextureObject t, int face, int level, int width, int height, int depth, int internalFormat) {
        assertEquals(0, t.define(uploads, face, level, width, height, depth, internalFormat, format(internalFormat)));
        uploads.gather(t);
    }

    void storage(TextureObject t, int levels, int width, int height, int internalFormat) {
        assertEquals(0, t.storage(uploads, levels, width, height, internalFormat, format(internalFormat)));
    }

    void close() {
        textures.forEach(TextureObject::destroy);
        session.textures.destroy();
        retired.drainAll();
        assertEquals(0, images.live());
        uploads.destroy();
    }
}
