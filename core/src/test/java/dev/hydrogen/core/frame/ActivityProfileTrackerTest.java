package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivityProfileTrackerTest {
	@Test
	void transitionsThroughFlightChunkBurstCombatAndStationaryWithHysteresis() {
		HConfig cfg = new HConfig(null);
		ActivityProfileTracker tracker = new ActivityProfileTracker(cfg);
		tracker.onWorldJoin(1_000L);

		// Standing still needs sustained calm (2.5s) before locking STATIONARY.
		assertEquals(ActivityProfileTracker.Profile.EXPLORING,
				tracker.update(0.0D, false, false, false, 5, 0, 2_000L));
		assertEquals(ActivityProfileTracker.Profile.EXPLORING,
				tracker.update(0.0D, false, false, false, 5, 0, 3_000L));
		assertEquals(ActivityProfileTracker.Profile.STATIONARY,
				tracker.update(0.0D, false, false, false, 5, 0, 5_000L));
		assertFalse(tracker.profile().allowDrsDownshift());

		// A tiny 1-tick step (200ms) while building must NOT break STATIONARY or flicker DRS.
		assertEquals(ActivityProfileTracker.Profile.STATIONARY,
				tracker.update(0.15D, false, false, false, 5, 0, 5_100L));
		assertEquals(ActivityProfileTracker.Profile.STATIONARY,
				tracker.update(0.15D, false, false, false, 5, 0, 5_300L));
		assertEquals(ActivityProfileTracker.Profile.STATIONARY,
				tracker.update(0.0D, false, false, false, 5, 0, 5_400L));

		// Sustained elytra flight engages FAST_TRAVEL cleanly after entry hold.
		tracker.update(0.85D, true, false, false, 8, 5, 6_000L);
		assertEquals(ActivityProfileTracker.Profile.FAST_TRAVEL,
				tracker.update(0.85D, true, false, false, 8, 5, 6_500L));
		assertTrue(tracker.profile().allowDrsDownshift());
		assertTrue(tracker.profile().drsDownshiftCooldownMs() < 200L);

		// Heavy chunk rebuild burst switches to CHUNK_BURST.
		tracker.update(0.20D, false, false, false, 10, 65, 8_500L);
		assertEquals(ActivityProfileTracker.Profile.CHUNK_BURST,
				tracker.update(0.20D, false, false, false, 10, 65, 9_000L));

		// Active combat / high entity density switches to COMBAT.
		tracker.update(0.12D, false, false, true, 55, 2, 11_000L);
		assertEquals(ActivityProfileTracker.Profile.COMBAT,
				tracker.update(0.12D, false, false, true, 55, 2, 11_500L));
	}

	@Test
	void disabledConfigAlwaysReturnsExploring() {
		HConfig cfg = new HConfig(null);
		cfg.set("profile.activity.enabled", "false");
		ActivityProfileTracker tracker = new ActivityProfileTracker(cfg);
		tracker.onWorldJoin(1_000L);

		tracker.update(1.2D, true, false, true, 90, 100, 5_000L);
		assertEquals(ActivityProfileTracker.Profile.EXPLORING,
				tracker.update(1.2D, true, false, true, 90, 100, 10_000L));
	}
}
