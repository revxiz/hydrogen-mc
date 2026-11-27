package dev.hydrogen.core.sim;

import dev.hydrogen.core.config.HConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SimulationControllerTest {
	@Test
	void tightensOnSustainedServerLagAndRecoversWhenCalm() {
		HConfig cfg = new HConfig(null);
		SimulationController sim = new SimulationController(cfg);

		long now = 100_000L;

		// Feed 160 ticks at 55ms each (over 42ms threshold) over ~12 seconds.
		for (int i = 0; i < 160; i++) {
			now += 80L;
			sim.onServerTick(55_000_000L, 12, now);
		}

		assertEquals(11, sim.effectiveDistance(12));
		// User lowering their own slider below Hydrogen's cap still wins.
		assertEquals(8, sim.effectiveDistance(8));

		// Calm ticks at 15ms each for ~50 seconds -> drains old samples and relaxes back to native (-1).
		for (int i = 0; i < 900; i++) {
			now += 60L;
			sim.onServerTick(15_000_000L, 12, now);
		}

		assertEquals(-1, sim.capChunks());
		assertEquals(12, sim.effectiveDistance(12));
	}

	@Test
	void respectsConfiguredFloor() {
		HConfig cfg = new HConfig(null);
		cfg.set("sim.dynamic.minDistance", "6");
		SimulationController sim = new SimulationController(cfg);

		long now = 100_000L;

		for (int i = 0; i < 1200; i++) {
			now += 100L;
			sim.onServerTick(65_000_000L, 8, now);
		}

		assertEquals(6, sim.effectiveDistance(8));
	}
}
