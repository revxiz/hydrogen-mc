package dev.hydrogen.core.tune;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.GpuInfo;
import dev.hydrogen.core.hw.HardwareProfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalibratorTest {
	private static final long FRAME_NS = 10_000_000L;

	private static Calibrator calibrator() {
		HConfig config = new HConfig(null);
		return new Calibrator(config, new Budget(config, new HardwareProfile()));
	}

	@Test
	void finishesAfterWarmupAndSampling() {
		Calibrator c = calibrator();
		long now = 1_000L;
		c.request(now);

		for (int i = 0; i < 3_000 && c.active(); i++) {
			now += 10L;
			c.onFrame(FRAME_NS, now, 0L, 0L, false);
		}

		assertTrue(c.done());
		assertTrue(c.settledCleanly());
	}

	@Test
	void staysInSettlingWhileFrametimesAreNoisyThenSettlesCleanly() {
		HConfig config = new HConfig(null);
		config.set("calibration.warmupSeconds", "1.0");
		config.set("calibration.maxSettleSeconds", "12.0");
		config.set("calibration.settleCv", "0.18");
		config.set("calibration.seconds", "2.0");
		Budget budget = new Budget(config, new HardwareProfile());
		Calibrator c = new Calibrator(config, budget);

		long now = 1_000L;
		c.request(now);

		// 1.5s warmup (noisy cold start).
		for (int i = 0; i < 100; i++) {
			long ms = (i % 2 == 0) ? 28L : 10L;
			now += ms;
			c.onFrame(ms * 1_000_000L, now, 0L, 0L, false);
		}

		assertEquals(Calibrator.Phase.SETTLING, c.phase());

		// Keep feeding noisy cold-start spikes for ~2s — must stay in SETTLING.
		for (int i = 0; i < 100; i++) {
			long ms = (i % 3 == 0) ? 35L : 11L;
			now += ms;
			c.onFrame(ms * 1_000_000L, now, 0L, 0L, false);
		}

		assertEquals(Calibrator.Phase.SETTLING, c.phase());

		// Now frametimes settle around 8.0 ms; calibrator should leave SETTLING and sample 8 ms.
		for (int i = 0; i < 600 && c.active(); i++) {
			now += 8L;
			c.onFrame(8_000_000L, now, 0L, 0L, false);
		}

		assertTrue(c.done());
		assertTrue(c.settledCleanly());
		assertTrue(budget.baseline().valid());
		assertEquals(8.0D, budget.baseline().p50Ms(), 0.5D);
	}

	@Test
	void autoRecalibrationAdoptsWarmerBaselineAndPersistsAcrossSessions(@TempDir Path dir) {
		HConfig config = new HConfig(null);
		config.set("calibration.warmupSeconds", "0.5");
		config.set("calibration.maxSettleSeconds", "2.0");
		config.set("calibration.seconds", "1.5");
		config.set("calibration.recalibrateAfterSeconds", "5.0");
		config.set("calibration.persistBaseline", "true");

		HardwareProfile hw = new HardwareProfile();
		hw.setDisplay(new DisplayInfo(1920, 1080, 1920, 1080, 144, 1.0D, 1.0D, 0, false));
		hw.setGpu(new GpuInfo("NVIDIA", "TestGPU", 8_000_000L, "test", dev.hydrogen.core.compat.RenderBackend.VANILLA_GL));
		hw.setRenderDistanceChunks(16);

		BaselineStore store = new BaselineStore(dir.resolve("hydrogen-baseline.properties"));
		Budget budget = new Budget(config, hw);
		Calibrator c = new Calibrator(config, budget, hw, store);

		// First (cold-start) pass around 15.3 ms.
		long now = 1_000L;
		c.request(now);

		for (int i = 0; i < 600 && c.active(); i++) {
			now += 15L;
			c.onFrame(15_300_000L, now, 0L, 0L, false);
		}

		assertTrue(c.done());
		assertEquals(15.3D, budget.baseline().p50Ms(), 0.5D);
		assertTrue(store.exists());

		// Play actively for > 5 seconds so automatic post-warmup recalibration starts.
		boolean started = false;

		for (int i = 0; i < 800; i++) {
			now += 10L;

			if (c.checkAutoRecalibrate(now, false)) {
				started = true;
				break;
			}
		}

		assertTrue(started, "Expected automatic post-warmup recalibration to trigger");
		assertTrue(c.isRecalibrating());

		// Warmed-up pass around 8.1 ms should replace the cold 15.3 ms baseline and persist to disk.
		for (int i = 0; i < 600 && c.active(); i++) {
			now += 8L;
			c.onFrame(8_100_000L, now, 0L, 0L, false);
		}

		assertTrue(c.done());
		assertTrue(c.recalibrationDone());
		assertEquals(8.1D, budget.baseline().p50Ms(), 0.5D);

		// A fresh session on the same hardware immediately loads the persisted 8.1 ms baseline.
		Budget nextBudget = new Budget(config, hw);
		Calibrator nextSession = new Calibrator(config, nextBudget, hw, store);
		assertTrue(nextSession.loadPersistedIfValid());
		assertEquals(8.1D, nextBudget.baseline().p50Ms(), 0.5D);

		// Reset clears the persisted file and queues fresh calibration.
		nextSession.resetAndRecalibrate(now + 1_000L);
		assertFalse(store.exists());
		assertFalse(nextBudget.baseline().valid());
		assertTrue(nextSession.active());
	}

	@Test
	void heldFramesStopTheClock() {
		Calibrator c = calibrator();
		long now = 1_000L;
		c.request(now);

		// A long pause menu must not count towards warmup or sampling.
		for (int i = 0; i < 6_000; i++) {
			now += 10L;
			c.onFrame(FRAME_NS, now, 0L, 0L, true);
		}

		assertTrue(c.active());
		assertFalse(c.done());
	}

	@Test
	void abortReturnsToIdle() {
		Calibrator c = calibrator();
		c.request(1_000L);
		c.abort();

		assertFalse(c.active());
		assertFalse(c.done());
	}
}
