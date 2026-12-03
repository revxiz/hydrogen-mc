package dev.hydrogen.core.compat;

/**
 * Every individually controllable feature or hook group in Hydrogen.
 *
 * The compatibility registry, mixin config plugin, and runtime circuit breakers
 * all speak in terms of these values so a conflict or runtime error disables
 * only the affected hook while every other optimisation keeps running.
 */
public enum Feature {
	CORE_PINNING("CPU affinity pinning"),
	GOVERNOR("CPU frequency governor"),
	GC_COORDINATOR("GC timing coordinator"),
	DRS("Dynamic resolution scaling"),
	CAS_SHARPENING("FidelityFX CAS sharpening"),
	VRAM_EVICTION("VRAM texture eviction"),
	SUBPIXEL_CULL("Sub-pixel entity/block-entity culling"),
	OCCLUSION_CULL("Wall occlusion culling"),
	LEAF_CULL("Internal leaf face culling"),
	PARTICLE_PHYSICS("Off-screen particle physics culling"),
	PARTICLE_BUDGET("Adaptive particle budget"),
	PARTICLE_RENDER_CULL("Particle render culling"),
	SHADOW_CULL("Distant entity shadow culling"),
	ANIMATE_TICK_THROTTLE("Ambient block animation throttling"),
	SOUND_GATE("Sound channel priority gate"),
	CHUNK_ORDERING("Forward-cone chunk ordering"),
	CHUNK_DEFERRAL("Behind-camera chunk deferral"),
	IDLE_THROTTLE("Idle/unfocused FPS throttling"),
	IDLE_MESH_PAUSE("Minimized chunk meshing pause"),
	DYNAMIC_SIM_DISTANCE("Dynamic simulation distance"),
	BIOME_FASTPATH("Exact fast Voronoi biome lookup"),
	MATH_FASTPATH("Compact cache-friendly trig LUT"),
	STRING_DEDUP("NBT and identifier string deduplication"),
	AI_THROTTLE("Distant passive mob AI thinning"),
	HOPPER_THROTTLE("Idle hopper item-scan thinning"),
	F3_OVERLAY("F3 debug status line"),
	MINI_HUD("Live Mini-HUD overlay"),
	CPU_THROTTLE("CPU-bound split throttling"),
	ACTIVITY_PROFILE("Activity-aware performance profiles"),
	CLIENT_COMMANDS("Client /hydrogen commands");

	private final String label;

	Feature(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}
}
