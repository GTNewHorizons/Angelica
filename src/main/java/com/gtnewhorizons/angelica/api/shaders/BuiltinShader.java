package com.gtnewhorizons.angelica.api.shaders;

/** Install extensions before program creation. Reload the affected renderer after a change. */
public enum BuiltinShader {
    TERRAIN, CLOUD;

    public interface Extension {
        default String vertex(String source) { return source; }
        default String fragment(String source) { return source; }

        /** Resolve uniforms once per link. The returned action runs with this program bound. */
        default Runnable uniforms(int program) { return null; }
    }

    private Extension extension;

    /** Returns the previous extension. Pass null to remove. */
    public Extension setExtension(Extension extension) {
        final Extension previous = this.extension;
        this.extension = extension;
        return previous;
    }

    public Runnable uniforms(int program) {
        return extension == null ? null : extension.uniforms(program);
    }

    public static String transform(String name, String source) {
        final BuiltinShader shader = switch (name) {
            case "sodium:blocks/block_layer_opaque.vsh", "angelica:blocks/block_layer_opaque.fsh" -> TERRAIN;
            case "angelica:cloud.vert", "angelica:cloud.frag",
                "angelica:cloud_faces.vert", "angelica:cloud_faces.frag" -> CLOUD;
            default -> null;
        };
        if (shader == null || shader.extension == null) return source;
        return name.endsWith(".vsh") || name.endsWith(".vert")
            ? shader.extension.vertex(source) : shader.extension.fragment(source);
    }
}
