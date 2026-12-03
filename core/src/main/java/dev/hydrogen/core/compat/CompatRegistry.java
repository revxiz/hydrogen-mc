package dev.hydrogen.core.compat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Proactive compatibility rulebook.
 *
 * Rather than crashing when another optimisation, shader or rendering mod
 * replaces the same Minecraft code path, Hydrogen checks every loaded mod at
 * pre-launch, decides which of its own hooks should step aside, and records the
 * exact resolution so players can inspect it with {@code /hydrogen compat}.
 */
public final class CompatRegistry {
	private record Rule(
			Set<String> modIds,
			String displayName,
			CompatStatus status,
			Set<Feature> disable,
			String resolution) {
	}

	private static final List<Rule> RULES = List.of(
			// Renderers & shader pipelines
			rule(Set.of("sodium", "embeddium", "rubidium", "xenon", "magnesium"),
					"Sodium / Embeddium", CompatStatus.ADAPTED,
					EnumSet.of(Feature.CHUNK_ORDERING, Feature.CHUNK_DEFERRAL, Feature.IDLE_MESH_PAUSE, Feature.LEAF_CULL),
					"Using Sodium's chunk/leaf renderer; CPU pinning, GC, DRS+CAS, VRAM and entity/particle culling stay active."),

			rule(Set.of("vulkanmod"),
					"VulkanMod", CompatStatus.CONFLICT_RESOLVED,
					EnumSet.of(Feature.DRS, Feature.CAS_SHARPENING, Feature.VRAM_EVICTION,
							Feature.CHUNK_ORDERING, Feature.CHUNK_DEFERRAL, Feature.IDLE_MESH_PAUSE, Feature.LEAF_CULL),
					"Disabled OpenGL framebuffer/chunk/VRAM hooks; CPU pinning, GC, culling and sim stay active."),

			rule(Set.of("iris", "oculus"),
					"Iris / Oculus", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"DRS and CAS pause automatically whenever a shader pack is active and resume when shaders are off."),

			rule(Set.of("gap", "gap_shaders", "gap-shaders", "renderpearl_shaders"),
					"Gap (RenderPearl Shaders)", CompatStatus.CONFLICT_RESOLVED,
					EnumSet.of(Feature.DRS, Feature.CAS_SHARPENING),
					"Disabled Hydrogen DRS and CAS so Gap's RenderPearl Vulkan shader pipeline owns render target resolution cleanly."),

			rule(Set.of("polypheides", "polypheides_resolution_scaler", "polypheides-resolution-scaler",
					"resolutioncontrol", "resolutioncontrolplus", "resolution_control", "dynres", "dynamic_resolution"),
					"Resolution Scaler Mod", CompatStatus.CONFLICT_RESOLVED,
					EnumSet.of(Feature.DRS, Feature.CAS_SHARPENING),
					"Disabled Hydrogen DRS and CAS so two resolution scalers never fight over framebuffer size."),

			rule(Set.of("optifine", "optifabric"),
					"OptiFine", CompatStatus.CONFLICT_RESOLVED,
					EnumSet.of(Feature.DRS, Feature.CAS_SHARPENING, Feature.CHUNK_ORDERING,
							Feature.CHUNK_DEFERRAL, Feature.IDLE_MESH_PAUSE, Feature.LEAF_CULL,
							Feature.PARTICLE_RENDER_CULL, Feature.SHADOW_CULL),
					"Disabled conflicting rendering mixins to avoid OptiFine bytecode clashes; CPU, GC, audio and sim stay active."),

			rule(Set.of("nvidium"),
					"Nvidium", CompatStatus.ADAPTED,
					EnumSet.of(Feature.CHUNK_ORDERING, Feature.CHUNK_DEFERRAL, Feature.IDLE_MESH_PAUSE),
					"Deferred terrain chunk meshing to Nvidium's mesh-shader renderer."),

			rule(Set.of("distanthorizons", "dh"),
					"Distant Horizons", CompatStatus.CONFLICT_RESOLVED,
					EnumSet.of(Feature.DRS, Feature.CAS_SHARPENING),
					"Disabled viewport DRS so Distant Horizons LOD depth buffers stay aligned with terrain."),

			rule(Set.of("immediatelyfast"),
					"ImmediatelyFast", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Complementary HUD/batching optimisations; runs cleanly alongside Hydrogen."),

			rule(Set.of("fabrishot"),
					"Fabrishot", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Compatible; DRS scales down only during normal frame overruns."),

			// Culling mods
			rule(Set.of("entityculling", "entity_culling"),
					"EntityCulling", CompatStatus.ADAPTED,
					EnumSet.of(Feature.OCCLUSION_CULL),
					"Deferred wall-occlusion raytracing to EntityCulling; Hydrogen sub-pixel culling stays active."),

			rule(Set.of("moreculling", "cullleaves", "cull-less-leaves", "fastleaves"),
					"MoreCulling / CullLeaves", CompatStatus.ADAPTED,
					EnumSet.of(Feature.LEAF_CULL),
					"Deferred leaf face culling to avoid duplicate block-face hooks."),

			rule(Set.of("sodium-extra", "rubidium_extra", "embeddium_extra"),
					"Sodium Extra", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Compatible; adaptive particle budget respects Sodium Extra toggles."),

			rule(Set.of("polytone"),
					"Polytone", CompatStatus.ADAPTED,
					EnumSet.of(Feature.PARTICLE_RENDER_CULL),
					"Deferred QuadParticleGroup frustum hook to Polytone to avoid @Redirect overlap; particle budget and physics culling stay active."),

			// Idle & frame limiting mods
			rule(Set.of("dynamic_fps", "dynamicfps", "fpsreducer", "fps_reducer", "idlefps", "backgroundfps"),
					"Dynamic FPS / FPS Reducer", CompatStatus.ADAPTED,
					EnumSet.of(Feature.IDLE_THROTTLE, Feature.IDLE_MESH_PAUSE),
					"Disabled Hydrogen idle power saver (FPS caps & idle mesh pause) to avoid fighting Dynamic FPS / FPS Reducer; CPU boost still releases when unfocused."),

			// Memory deduplication mods
			rule(Set.of("ferritecore"),
					"FerriteCore", CompatStatus.ADAPTED,
					EnumSet.of(Feature.STRING_DEDUP),
					"Deferred string/NBT deduplication to FerriteCore to keep memory footprint lean without duplicate pools."),

			rule(Set.of("modernfix"),
					"ModernFix", CompatStatus.ADAPTED,
					EnumSet.of(Feature.STRING_DEDUP),
					"Deferred string/resource deduplication to ModernFix."),

			// Simulation, math & server mods
			rule(Set.of("lithium", "canary", "radium", "roadrunner"),
					"Lithium / Radium", CompatStatus.ADAPTED,
					EnumSet.of(Feature.BIOME_FASTPATH, Feature.MATH_FASTPATH, Feature.HOPPER_THROTTLE),
					"Deferred biome/trig math and hopper hooks to Lithium to avoid mixin overlap; CPU, GC and client features stay active."),

			rule(Set.of("servercore", "dynview", "dynamicview", "vmp"),
					"ServerCore / DynamicView", CompatStatus.ADAPTED,
					EnumSet.of(Feature.DYNAMIC_SIM_DISTANCE),
					"Deferred dynamic simulation distance so two controllers never oscillate."),

			rule(Set.of("c2me"),
					"C2ME", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Compatible; C2ME worker threads are kept off render cores automatically."),

			// Windowing, threading & diagnostics
			rule(Set.of("ixeris"),
					"Ixeris", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Compatible; Hydrogen uses thread-safe window state reads alongside Ixeris."),

			rule(Set.of("spark"),
					"Spark", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Compatible; Spark sampler threads are exempted from worker affinity sweeping."),

			rule(Set.of("betterf3"),
					"BetterF3", CompatStatus.COMPATIBLE,
					EnumSet.noneOf(Feature.class),
					"Compatible; Hydrogen appends a single non-intrusive debug line.")
	);

	private CompatRegistry() {
	}

	private static Rule rule(Set<String> modIds, String displayName, CompatStatus status,
			Set<Feature> disable, String resolution) {
		return new Rule(modIds, displayName, status, disable, resolution);
	}

	/**
	 * Evaluates every loaded mod id against the rulebook and produces a structured
	 * compatibility plan. Safe to call before Minecraft classes load.
	 */
	public static Plan evaluate(Map<String, String> loadedMods) {
		Map<String, String> normalized = new LinkedHashMap<>();

		if (loadedMods != null) {
			for (Map.Entry<String, String> e : loadedMods.entrySet()) {
				if (e.getKey() != null && !e.getKey().isEmpty()) {
					normalized.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue() == null ? "" : e.getValue());
				}
			}
		}

		List<CompatEntry> entries = new ArrayList<>();
		EnumSet<Feature> disabled = EnumSet.noneOf(Feature.class);
		EnumMap<Feature, String> reasons = new EnumMap<>(Feature.class);

		for (Rule r : RULES) {
			String matchedId = null;
			String matchedVer = "";

			for (String candidate : r.modIds()) {
				if (normalized.containsKey(candidate)) {
					matchedId = candidate;
					matchedVer = normalized.get(candidate);
					break;
				}
			}

			if (matchedId == null) {
				continue;
			}

			entries.add(new CompatEntry(matchedId, r.displayName(), matchedVer, r.status(), r.disable(), r.resolution()));

			for (Feature f : r.disable()) {
				disabled.add(f);
				reasons.putIfAbsent(f, r.displayName() + " (" + matchedId + ")");
			}
		}

		return new Plan(normalized.size(), entries, disabled, reasons);
	}

	public static final class Plan {
		private final int totalModsScanned;
		private final List<CompatEntry> entries;
		private final Set<Feature> disabled;
		private final Map<Feature, String> disableReasons;

		Plan(int totalModsScanned, List<CompatEntry> entries, Set<Feature> disabled, Map<Feature, String> disableReasons) {
			this.totalModsScanned = totalModsScanned;
			this.entries = Collections.unmodifiableList(entries);
			this.disabled = disabled.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(EnumSet.copyOf(disabled));
			this.disableReasons = Collections.unmodifiableMap(new EnumMap<>(disableReasons));
		}

		public static Plan empty() {
			return new Plan(0, List.of(), EnumSet.noneOf(Feature.class), new EnumMap<>(Feature.class));
		}

		public int totalModsScanned() {
			return totalModsScanned;
		}

		public List<CompatEntry> entries() {
			return entries;
		}

		public boolean isDisabled(Feature feature) {
			return disabled.contains(feature);
		}

		public Set<Feature> disabledFeatures() {
			return disabled;
		}

		public String reasonFor(Feature feature) {
			return disableReasons.getOrDefault(feature, "");
		}

		public long adaptedCount() {
			return entries.stream().filter(e -> e.status() != CompatStatus.COMPATIBLE).count();
		}
	}
}
