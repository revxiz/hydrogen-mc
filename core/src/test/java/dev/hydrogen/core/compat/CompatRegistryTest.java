package dev.hydrogen.core.compat;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatRegistryTest {
	@Test
	void modpackOverlapRulesStepAsideCleanly() {
		Map<String, String> mods = Map.of(
				"sodium", "0.8.12",
				"iris", "1.10.7",
				"lithium", "0.21.4",
				"ferritecore", "8.2.0",
				"entityculling", "1.10.2",
				"moreculling", "1.6.2",
				"dynamic_fps", "3.11.6",
				"spark", "1.10.170",
				"ixeris", "4.6.11");

		CompatState state = new CompatState();
		state.applyDiscovery(mods, true, false, true, true);

		assertEquals(9, state.plan().totalModsScanned());
		assertFalse(state.allowed(Feature.CHUNK_ORDERING));
		assertFalse(state.allowed(Feature.CHUNK_DEFERRAL));
		assertFalse(state.allowed(Feature.OCCLUSION_CULL));
		assertFalse(state.allowed(Feature.LEAF_CULL));
		assertFalse(state.allowed(Feature.IDLE_THROTTLE));
		assertFalse(state.allowed(Feature.STRING_DEDUP));
		assertFalse(state.allowed(Feature.BIOME_FASTPATH));
		assertFalse(state.allowed(Feature.MATH_FASTPATH));
		assertFalse(state.allowed(Feature.HOPPER_THROTTLE));

		// Complementary Hydrogen features stay enabled.
		assertTrue(state.allowed(Feature.CORE_PINNING));
		assertTrue(state.allowed(Feature.GOVERNOR));
		assertTrue(state.allowed(Feature.GC_COORDINATOR));
		assertTrue(state.allowed(Feature.DRS));
		assertTrue(state.allowed(Feature.CAS_SHARPENING));
		assertTrue(state.allowed(Feature.SUBPIXEL_CULL));
		assertTrue(state.allowed(Feature.PARTICLE_BUDGET));
		assertTrue(state.allowed(Feature.SOUND_GATE));
		assertTrue(state.allowed(Feature.DYNAMIC_SIM_DISTANCE));
		assertTrue(state.ixeris());
	}

	@Test
	void vulkanAndOptiFineAndDistantHorizonsDisableDrs() {
		CompatState dh = new CompatState();
		dh.applyDiscovery(Map.of("distanthorizons", "2.3.0"), false, false, false, false);
		dh.setBackend(RenderBackend.VANILLA_GL);
		assertFalse(dh.allowed(Feature.DRS));
		assertFalse(dh.allowFramebufferScaling());

		CompatState opti = new CompatState();
		opti.applyDiscovery(Map.of("optifabric", "1.14"), false, false, false, false);
		assertFalse(opti.allowed(Feature.DRS));
		assertFalse(opti.allowed(Feature.LEAF_CULL));
		assertTrue(opti.allowed(Feature.CORE_PINNING));
	}

	@Test
	void runtimeCircuitBreakerIsolatesSingleFeature() {
		CompatState state = new CompatState();
		state.applyDiscovery(Map.of(), false, false, false, false);
		assertTrue(state.allowed(Feature.CAS_SHARPENING));
		assertTrue(state.allowed(Feature.DRS));

		state.tripBreaker(Feature.CAS_SHARPENING, "CasUpscaler.draw", new IllegalStateException("shader compile error"));

		assertFalse(state.allowed(Feature.CAS_SHARPENING));
		assertTrue(state.allowed(Feature.DRS));
		assertTrue(state.disableReason(Feature.CAS_SHARPENING).contains("CasUpscaler.draw"));
		assertEquals(1, state.allEntries().size());
		assertEquals(CompatStatus.RUNTIME_FALLBACK, state.allEntries().get(0).status());
	}

	@Test
	void conflictGuardDisablesOnlyOverlappingModulesAndSupportsOverride() {
		CompatState state = new CompatState();
		state.applyDiscovery(Map.of(
				"polypheides", "1.4.0",
				"gap", "0.9.1",
				"dynamic_fps", "3.11.6"),
				false, false, false, false);

		// Only overlapping DRS/CAS and Idle modules are disabled; unrelated features stay active.
		assertFalse(state.allowed(Feature.DRS));
		assertFalse(state.allowed(Feature.CAS_SHARPENING));
		assertFalse(state.allowed(Feature.IDLE_THROTTLE));
		assertFalse(state.allowed(Feature.IDLE_MESH_PAUSE));
		assertTrue(state.allowed(Feature.CORE_PINNING));
		assertTrue(state.allowed(Feature.SUBPIXEL_CULL));
		assertTrue(state.allowed(Feature.PARTICLE_BUDGET));
		assertTrue(state.startupGuardSummary().contains("Mod-Conflict Auto-Guard disabled"));

		// Explicit ignoreConflictGuard override unlocks startup-guarded features.
		state.setIgnoreConflictGuard(true);
		assertTrue(state.allowed(Feature.DRS));
		assertTrue(state.allowed(Feature.IDLE_THROTTLE));
		assertTrue(state.startupGuardSummary().contains("OVERRIDDEN"));

		// Runtime crash circuit breakers STILL protect even when startup guard is ignored.
		state.tripBreaker(Feature.CAS_SHARPENING, "test.cas", new RuntimeException("boom"));
		assertFalse(state.allowed(Feature.CAS_SHARPENING));
	}
}
