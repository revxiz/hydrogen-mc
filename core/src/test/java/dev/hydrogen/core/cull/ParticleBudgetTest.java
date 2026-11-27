package dev.hydrogen.core.cull;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.HardwareProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParticleBudgetTest {
	@Test
	void shedsDistantAndBehindCameraUnderPressureWhileKeepingForeground() {
		HConfig cfg = new HConfig(null);
		HardwareProfile hw = new HardwareProfile();
		Budget budget = new Budget(cfg, hw);
		ParticleBudget pb = new ParticleBudget(cfg, budget, hw);

		// Heavy frame spike tightens cap from 4096 down to 1024.
		pb.update(new FrameStats(40, 40, 35, 45, 50, 1.0D, 120));
		int cap = pb.activeCap();
		assertTrue(cap <= 1024);

		// Below 65% of cap: nothing dropped.
		assertFalse(pb.shouldDropSpawn(cap / 2, 900.0D, true));

		// In soft pressure zone (75%): distant / behind-camera dropped, close foreground kept.
		int soft = (cap * 80) / 100;
		assertTrue(pb.shouldDropSpawn(soft, 900.0D, false));
		assertTrue(pb.shouldDropSpawn(soft, 100.0D, true));
		assertFalse(pb.shouldDropSpawn(soft, 25.0D, false));

		// Over hard cap: close foreground still allowed briefly, far dropped.
		assertFalse(pb.shouldDropSpawn(cap + 10, 25.0D, false));
		assertTrue(pb.shouldDropSpawn(cap + 10, 225.0D, false));
	}
}
