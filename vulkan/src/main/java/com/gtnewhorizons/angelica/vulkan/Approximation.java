package com.gtnewhorizons.angelica.vulkan;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public enum Approximation {

    BORDER_COLOR("GL_TEXTURE_BORDER_COLOR becomes the nearest of transparent black, opaque black and opaque white"),
    LOD_BIAS("GL_TEXTURE_LOD_BIAS is ignored without samplerMipLodBias"),
    MIRROR_CLAMP("GL_MIRROR_CLAMP_TO_EDGE becomes GL_MIRRORED_REPEAT without samplerMirrorClampToEdge"),
    LINEAR_FILTER("linear filters become nearest, between mip levels too, for formats without SAMPLED_IMAGE_FILTER_LINEAR"),
    LOGIC_OP("glLogicOp acts as GL_COPY where logicOp is missing and the fragment shader cannot emulate it"),
    BLEND_FORMAT("blending is off for color formats without COLOR_ATTACHMENT_BLEND"),
    SIGNED_TARGET("signed normalized color attachments are stored in float formats and not clamped to [-1, 1]"),
    POLYGON_MODE("glPolygonMode becomes GL_FILL without fillModeNonSolid, or for GL_POINT without pointPolygons"),
    TWO_POLYGON_MODES("glPolygonMode with different front and back modes draws both faces in the front mode"),
    SMOOTH_LINES("GL_LINE_SMOOTH lines are not antialiased without smoothLines"),
    ADJACENCY("draws with adjacency primitives are skipped without geometryShader"),
    LIST_RESTART("primitive restart is ignored in GL_POINTS, GL_LINES and GL_TRIANGLES draws without primitiveTopologyListRestart"),
    BASE_VERTEX("gl_BaseVertex in array draws is the first vertex instead of 0"),
    TIMESTAMPS("GL_TIMESTAMP and GL_TIME_ELAPSED read 0 because timestampValidBits is 0"),
    MULTISAMPLING("glRenderbufferStorageMultisample allocates one sample per pixel"),
    SAMPLE_COUNT("GL_SAMPLES_PASSED queries return only 0 or 1 without occlusionQueryPrecise"),
    CUBE_MAP_EDGES("cube maps are filtered across faces with GL_TEXTURE_CUBE_MAP_SEAMLESS off, without nonSeamlessCubeMap"),
    LINE_WIDTH("glLineWidth above lineWidthRange, or above 1 without wideLines, is clamped"),
    FRONT_BUFFER_READ("reads from GL_FRONT of the default framebuffer return the back buffer"),
    IMAGE_FEEDBACK("image stores to a color attachment of the same draw are unordered with the render pass and can be lost"),
    IMAGE_COPY("glCopyImageSubData between two formats is skipped if Vulkan stores either in another texel layout than GL"),
    IMAGE_UNIT("glBindImageTexture of a 3D slice without image2DViewOf3D, or of an image without a storage view in that format, binds an empty image"),
    CLIP_DEPTH("glClipControl with GL_ZERO_TO_ONE acts as GL_NEGATIVE_ONE_TO_ONE without depthClipControl"),
    POINT_SPRITE_ORIGIN("gl_PointCoord starts in the lower left although GL_POINT_SPRITE_COORD_ORIGIN is GL_UPPER_LEFT"),
    TEXEL_FORMAT("texture buffers in formats without UNIFORM_TEXEL_BUFFER or STORAGE_TEXEL_BUFFER are bound as an empty buffer"),
    IMAGE_FORMAT("glBindImageTexture with a format without STORAGE_IMAGE binds an empty image");

    private static final Logger LOG = LogManager.getLogger("Angelica/Vulkan");
    private static volatile long reported;

    private final String message;

    Approximation(String message) {
        this.message = message;
    }

    public void report() {
        if ((reported & 1L << ordinal()) == 0L) reportFirst();
    }

    private void reportFirst() {
        final long bit = 1L << ordinal();
        synchronized (Approximation.class) {
            if ((reported & bit) != 0L) return;
            reported |= bit;
        }
        LOG.info("Vulkan: {}", message);
    }
}
