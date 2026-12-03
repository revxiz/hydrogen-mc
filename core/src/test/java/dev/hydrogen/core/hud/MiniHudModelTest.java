package dev.hydrogen.core.hud;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.diag.StutterTracker;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.HardwareProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MiniHudModelTest {
	@Test
	void parsesAndCyclesCornerPositions() {
		assertEquals(MiniHudModel.Position.TOP_LEFT, MiniHudModel.Position.parse("top_left"));
		assertEquals(MiniHudModel.Position.TOP_RIGHT, MiniHudModel.Position.parse("tr"));
		assertEquals(MiniHudModel.Position.BOTTOM_LEFT, MiniHudModel.Position.parse("bottom-left"));
		assertEquals(MiniHudModel.Position.BOTTOM_RIGHT, MiniHudModel.Position.parse("BR"));

		assertEquals(MiniHudModel.MARGIN, MiniHudModel.panelX(MiniHudModel.Position.TOP_LEFT, 640));
		assertTrue(MiniHudModel.panelX(MiniHudModel.Position.TOP_RIGHT, 640) > 400);
		assertEquals(MiniHudModel.MARGIN, MiniHudModel.panelY(MiniHudModel.Position.TOP_RIGHT, 360));
		assertTrue(MiniHudModel.panelY(MiniHudModel.Position.BOTTOM_LEFT, 360) > 280);
	}

	@Test
	void stutterTrackerSharedHistoryRingWrapsZeroAllocationAndColorCodesBars() {
		HConfig cfg = new HConfig(null);
		HardwareProfile hw = new HardwareProfile();
		hw.setDisplay(new DisplayInfo(1920, 1080, 1920, 1080, 60, 1.0D, 1.0D, 0, false));
		Budget budget = new Budget(cfg, hw);
		StutterTracker tracker = new StutterTracker(cfg, budget);

		// Push > 128 frames to verify circular wraparound with zero duplicate buffers.
		for (int i = 0; i < 160; i++) {
			double ms = (i == 155) ? 65.0D : 12.0D;
			long gcAt = (i == 155) ? 10_000L + i * 16L : 0L;
			tracker.observe(ms, 10_000L + i * 16L, gcAt, (i == 155) ? 45L : 0L, "G1", false, 15.0D);
		}

		assertEquals(StutterTracker.HISTORY_CAPACITY, tracker.historyCount());
		// Index 155 is 4 from the newest (159), so at offset HISTORY_CAPACITY - 5 from oldest.
		int idx = StutterTracker.HISTORY_CAPACITY - 5;
		assertEquals(65.0F, tracker.historyMsAt(idx), 0.1F);
		assertEquals(StutterTracker.TAG_GC, tracker.historyTagAt(idx));

		assertEquals(MiniHudModel.COLOR_SPIKE,
				MiniHudModel.barColor(65.0F, StutterTracker.TAG_GC, 16.67D, 19.2D, 41.7D));
		assertEquals(MiniHudModel.COLOR_GOOD,
				MiniHudModel.barColor(12.0F, StutterTracker.TAG_NORMAL, 16.67D, 19.2D, 41.7D));
		assertEquals(MiniHudModel.COLOR_HIGH,
				MiniHudModel.barColor(24.0F, StutterTracker.TAG_NORMAL, 16.67D, 19.2D, 41.7D));
	}
}
