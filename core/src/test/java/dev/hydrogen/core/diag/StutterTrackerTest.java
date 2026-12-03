package dev.hydrogen.core.diag;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.HardwareProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StutterTrackerTest {
	private static StutterTracker tracker() {
		HConfig config = new HConfig(null);
		config.set("diagnostics.stutterLog.thresholdMs", "40");
		return new StutterTracker(config, new Budget(config, new HardwareProfile()));
	}

	@Test
	void ignoresNormalFramesAndAttributesEveryCause() {
		StutterTracker st = tracker();

		// Below threshold -> ignored.
		st.observe(18.0D, 20_000L, 0L, 0L, "", false, 12.0D);
		assertEquals(0L, st.totalHitches());

		// 1. GC pause
		st.observe(230.0D, 25_000L, 24_900L, 224L, "G1 Old Generation", false, 12.0D);
		// 2. DRS transition
		st.onDrsTransition(30_000L);
		st.observe(52.0D, 30_100L, 0L, 0L, "", false, 12.0D);
		// 3. VRAM pressure
		st.observe(65.0D, 35_000L, 0L, 0L, "", true, 12.0D);
		// 4. Server tick spike
		st.observe(58.0D, 40_000L, 0L, 0L, "", false, 62.5D);
		// 5. World burst
		st.onWorldJoin(45_000L);
		st.observe(70.0D, 47_000L, 0L, 0L, "", false, 15.0D);
		// 6. Render spike
		st.observe(55.0D, 60_000L, 0L, 0L, "", false, 15.0D);

		assertEquals(6L, st.totalHitches());
		assertEquals(230.0D, st.worstHitchMs(), 1.0E-6);

		List<StutterTracker.Event> recent = st.recent(6);
		assertEquals(StutterTracker.Cause.RENDER_SPIKE, recent.get(0).cause());
		assertEquals(StutterTracker.Cause.WORLD_BURST, recent.get(1).cause());
		assertEquals(StutterTracker.Cause.SERVER_TICK, recent.get(2).cause());
		assertEquals(StutterTracker.Cause.VRAM_PRESSURE, recent.get(3).cause());
		assertEquals(StutterTracker.Cause.DRS_TRANSITION, recent.get(4).cause());
		assertEquals(StutterTracker.Cause.GC_PAUSE, recent.get(5).cause());

		st.reset();
		assertEquals(0L, st.totalHitches());
		assertNull(st.topCause());
	}
}
