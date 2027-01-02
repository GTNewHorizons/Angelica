package net.coderbot.iris.gbuffer_overrides.matching;

public enum RenderCondition {
	DEFAULT,
	SKY,
	TERRAIN_OPAQUE,
	TERRAIN_TRANSLUCENT,
	CLOUDS,
	DESTROY,
	BLOCK_ENTITIES,
	BLOCK_ENTITIES_TRANSLUCENT,
	BEACON_BEAM,
	ENTITIES,
	ENTITIES_TRANSLUCENT,
	PARTICLES,
	PARTICLES_TRANSLUCENT,
	GLINT,
	ENTITY_EYES,
	HAND_OPAQUE,
	HAND_TRANSLUCENT,
	RAIN_SNOW,
	WORLD_BORDER,
	LIGHTNING,
	ENERGY_SWIRL,
	LINES,
	SHADOW_ENTITIES(true),
	SHADOW_LIGHTNING(true),
	SHADOW_BLOCK(true),
	SHADOW_BEACON_BEAM(true),
	SHADOW_ENERGY_SWIRL(true),
	SHADOW_TRANSLUCENT(true),
	SHADOW(true);

	private final boolean shadow;

	RenderCondition() {
		this(false);
	}

	RenderCondition(boolean shadow) {
		this.shadow = shadow;
	}

	public boolean isShadow() {
		return shadow;
	}
}
