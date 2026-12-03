package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdleControllerTest {
	@Test
	void throttlesUnfocusedMinimizedAndPausedWithoutRaisingUserCap() {
		HConfig cfg = new HConfig(null);
		IdleController idle = new IdleController(cfg);

		idle.update(true, false, false, true, 1_000L);
		assertEquals(IdleController.Mode.ACTIVE, idle.mode());
		assertEquals(144, idle.clampLimit(144));
		assertFalse(idle.shouldSuppressMetrics(1_000L));

		// Paused in singleplayer caps at 30 FPS by default.
		idle.update(true, false, true, true, 2_000L);
		assertEquals(IdleController.Mode.PAUSED, idle.mode());
		assertEquals(30, idle.clampLimit(144));
		assertEquals(20, idle.clampLimit(20)); // never raises lower user limit
		assertTrue(idle.shouldSuppressMetrics(2_000L));

		// Unfocused caps at 15 FPS, then pauses meshing after delay.
		idle.update(false, false, false, true, 3_000L);
		assertEquals(IdleController.Mode.UNFOCUSED, idle.mode());
		assertEquals(15, idle.clampLimit(144));
		assertFalse(idle.pauseMeshing());

		idle.update(false, false, false, true, 6_000L);
		assertTrue(idle.pauseMeshing());

		// Minimized caps at 5 FPS and pauses meshing immediately.
		idle.update(false, true, false, true, 7_000L);
		assertEquals(IdleController.Mode.MINIMIZED, idle.mode());
		assertEquals(5, idle.clampLimit(144));
		assertTrue(idle.pauseMeshing());

		// Focus returns: signals mesh resume and suppresses metrics during wake grace.
		boolean resumed = idle.update(true, false, false, true, 8_000L);
		assertTrue(resumed);
		assertEquals(IdleController.Mode.ACTIVE, idle.mode());
		assertTrue(idle.shouldSuppressMetrics(8_100L));
		assertFalse(idle.shouldSuppressMetrics(8_500L));
	}

	@Test
	void batterySaverTightensUnfocusedCapAndDisabledOrGuardedNeverTouchesMeshing() {
		HConfig cfg = new HConfig(null);
		IdleController idle = new IdleController(cfg);

		// Unfocused on battery tightens from 15 FPS to batteryUnfocusedFps (10 FPS).
		idle.update(false, false, false, true, true, true, 1_000L);
		assertEquals(IdleController.Mode.UNFOCUSED, idle.mode());
		assertTrue(idle.onBattery());
		assertEquals(10, idle.clampLimit(144));
		assertTrue(idle.shouldPauseBackgroundWork());

		// Focus immediately restores exact previous cap (144 -> 144).
		idle.update(true, false, false, true, true, true, 2_000L);
		assertEquals(IdleController.Mode.ACTIVE, idle.mode());
		assertEquals(144, idle.clampLimit(144));
		assertFalse(idle.shouldPauseBackgroundWork());

		// When Conflict Guard disables idle throttling (e.g. Dynamic FPS installed), never cap or pause meshing.
		idle.update(false, true, true, true, true, false, 6_000L);
		assertEquals(IdleController.Mode.ACTIVE, idle.mode());
		assertTrue(idle.guardDisabled());
		assertEquals(144, idle.clampLimit(144));
		assertFalse(idle.pauseMeshing());

		// When user disables idle.enabled=false, never interfere with chunk loading on pause/unfocus.
		cfg.set("idle.enabled", "false");
		idle.update(false, true, true, true, false, true, 12_000L);
		assertEquals(IdleController.Mode.ACTIVE, idle.mode());
		assertEquals(144, idle.clampLimit(144));
		assertFalse(idle.pauseMeshing());
	}
}
