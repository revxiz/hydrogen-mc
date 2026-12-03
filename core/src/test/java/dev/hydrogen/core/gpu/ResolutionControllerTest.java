package dev.hydrogen.core.gpu;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.frame.FrameStats;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.DisplayInfo;
import dev.hydrogen.core.hw.HardwareProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResolutionControllerTest {
	private static Budget budget60Hz(HConfig config) {
		HardwareProfile hw = new HardwareProfile();
		hw.setDisplay(new DisplayInfo(1920, 1080, 1920, 1080, 60, 1.0D, 1.0D, 0, false));
		return new Budget(config, hw);
	}

	@Test
	void spikeGuardIgnoresGcPauseHitchWhenMedianIsHealthy() {
		HConfig config = new HConfig(null);
		config.set("drs.enabled", "true");
		config.set("drs.spikeGuard", "true");
		ResolutionController drs = new ResolutionController(config, budget60Hz(config));

		// Median p50 = 10 ms (well under ~16.67 ms budget), p95 inflated to 25 ms by a GC pause.
		FrameStats gcSpiked = new FrameStats(25.0D, 11.0D, 10.0D, 25.0D, 90.0D, 0.05D, 120);

		for (int i = 0; i < 6; i++) {
			drs.update(gcSpiked, VramSnapshot.UNKNOWN, 10_000L + i * 300L, true);
		}

		assertEquals(1.0D, drs.scale(), 1.0E-6);
		assertEquals(0, drs.downshifts());
	}

	@Test
	void downshiftsOnSustainedGpuPressureAndRecoversWhenCalm() {
		HConfig config = new HConfig(null);
		config.set("drs.enabled", "true");
		config.set("drs.spikeGuard", "true");
		config.set("drs.recoverySeconds", "2.0");
		ResolutionController drs = new ResolutionController(config, budget60Hz(config));

		// Single isolated p95 blip (healthy p50) does not immediately downshift.
		FrameStats mildBlip = new FrameStats(22.0D, 14.0D, 13.0D, 22.0D, 26.0D, 0.08D, 120);
		drs.update(mildBlip, VramSnapshot.UNKNOWN, 1_000L, false);
		assertEquals(1.0D, drs.scale(), 1.0E-6);

		// Sustained pressure across 3 consecutive control ticks triggers a downshift.
		drs.update(mildBlip, VramSnapshot.UNKNOWN, 1_300L, false);
		drs.update(mildBlip, VramSnapshot.UNKNOWN, 1_600L, false);
		assertTrue(drs.scale() < 1.0D);
		assertEquals(1, drs.downshifts());

		// Calm frames for > 2 seconds recover back toward native 1.0.
		FrameStats calm = new FrameStats(8.0D, 8.0D, 8.0D, 9.5D, 11.0D, 0.0D, 120);
		drs.update(calm, VramSnapshot.UNKNOWN, 2_000L, false);
		drs.update(calm, VramSnapshot.UNKNOWN, 4_500L, false);
		assertEquals(1.0D, drs.scale(), 1.0E-6);
		assertEquals(1, drs.upshifts());
	}

	@Test
	void vramPressureDownshiftsImmediately() {
		HConfig config = new HConfig(null);
		config.set("drs.enabled", "true");
		ResolutionController drs = new ResolutionController(config, budget60Hz(config));

		FrameStats calm = new FrameStats(8.0D, 8.0D, 8.0D, 9.0D, 10.0D, 0.0D, 120);
		VramSnapshot hotVram = new VramSnapshot(4_000_000L, 200_000L, 0L, "test"); // 95% used

		drs.update(calm, hotVram, 5_000L, false);
		assertTrue(drs.scale() < 1.0D);
		assertTrue(drs.reason().startsWith("vram "));
	}

	@Test
	void cpuBoundAndStationarySkipPointlessResolutionDrops() {
		HConfig config = new HConfig(null);
		config.set("drs.enabled", "true");
		ResolutionController drs = new ResolutionController(config, budget60Hz(config));
		FrameStats slow = new FrameStats(26.0D, 25.0D, 24.0D, 27.0D, 30.0D, 0.50D, 120);

		// CPU-bound with healthy VRAM: never pointlessly drop resolution.
		for (int i = 0; i < 6; i++) {
			drs.update(slow, VramSnapshot.UNKNOWN, 1_000L + i * 300L, false,
					dev.hydrogen.core.frame.BottleneckDetector.Kind.CPU_BOUND,
					dev.hydrogen.core.frame.ActivityProfileTracker.Profile.EXPLORING);
		}

		assertEquals(1.0D, drs.scale(), 1.0E-6);
		assertEquals(0, drs.downshifts());

		// Stationary building profile locks crisp native resolution unless VRAM is critical.
		for (int i = 0; i < 6; i++) {
			drs.update(slow, VramSnapshot.UNKNOWN, 5_000L + i * 400L, false,
					dev.hydrogen.core.frame.BottleneckDetector.Kind.GPU_BOUND,
					dev.hydrogen.core.frame.ActivityProfileTracker.Profile.STATIONARY);
		}

		assertEquals(1.0D, drs.scale(), 1.0E-6);

		// Switching to FAST_TRAVEL + GPU_BOUND downshifts briskly.
		drs.update(slow, VramSnapshot.UNKNOWN, 10_000L, false,
				dev.hydrogen.core.frame.BottleneckDetector.Kind.GPU_BOUND,
				dev.hydrogen.core.frame.ActivityProfileTracker.Profile.FAST_TRAVEL);
		assertTrue(drs.scale() < 1.0D);
	}
}
