package dev.hydrogen.core.frame;

import dev.hydrogen.core.config.HConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BottleneckAndCpuThrottleTest {
	@Test
	void classifiesGpuBoundWithTimerQueriesAndResistsThrashing() {
		HConfig cfg = new HConfig(null);
		BottleneckDetector det = new BottleneckDetector(cfg);
		FrameStats over = new FrameStats(22.0D, 21.0D, 20.0D, 23.0D, 25.0D, 0.35D, 120);

		// Feed GPU-heavy frames (CPU 7ms, GPU 21ms, total 22ms) against 16.67ms target.
		for (int i = 0; i < 40; i++) {
			det.recordFrame(22_000_000L, 7_000_000L, 21_000_000L);
		}

		assertTrue(det.gpuTimerActive());

		// Single tick should NOT switch immediately (hysteresis).
		assertEquals(BottleneckDetector.Kind.BALANCED, det.update(over, 16.67D, 1_000L));

		// Sustained pressure across 4 control ticks transitions cleanly to GPU_BOUND.
		BottleneckDetector.Kind kind = BottleneckDetector.Kind.BALANCED;

		for (int i = 1; i <= 5; i++) {
			kind = det.update(over, 16.67D, 1_000L + i * 200L);
		}

		assertEquals(BottleneckDetector.Kind.GPU_BOUND, kind);

		// Brief 2-tick CPU blip must NOT thrash state back and forth.
		for (int i = 0; i < 20; i++) {
			det.recordFrame(22_000_000L, 20_000_000L, 6_000_000L);
		}

		assertEquals(BottleneckDetector.Kind.GPU_BOUND, det.update(over, 16.67D, 2_100L));
		assertEquals(BottleneckDetector.Kind.GPU_BOUND, det.update(over, 16.67D, 2_200L));
	}

	@Test
	void fallbackWithoutGpuTimerClassifiesCpuVsGpuSwapWait() {
		HConfig cfg = new HConfig(null);
		BottleneckDetector det = new BottleneckDetector(cfg);
		FrameStats over = new FrameStats(24.0D, 23.0D, 22.0D, 25.0D, 28.0D, 0.40D, 120);

		// No GL timer query (Vulkan/macOS fallback): CPU work takes 22ms out of 24ms total.
		for (int i = 0; i < 40; i++) {
			det.recordFrame(24_000_000L, 22_000_000L, -1L);
		}

		assertFalse(det.gpuTimerActive());

		for (int i = 0; i < 6; i++) {
			det.update(over, 16.67D, 5_000L + i * 200L);
		}

		assertEquals(BottleneckDetector.Kind.CPU_BOUND, det.kind());

		// Now switch to GPU-bound swap wait: CPU work only 6ms out of 24ms total (18ms wait).
		for (int i = 0; i < 80; i++) {
			det.recordFrame(24_000_000L, 6_000_000L, -1L);
		}

		for (int i = 0; i < 8; i++) {
			det.update(over, 16.67D, 8_000L + i * 200L);
		}

		assertEquals(BottleneckDetector.Kind.GPU_BOUND, det.kind());
	}

	@Test
	void cpuThrottleStepsDownOnCpuBoundAndRecoversCleanly() {
		HConfig cfg = new HConfig(null);
		CpuThrottleController throttle = new CpuThrottleController(cfg);
		FrameStats over = new FrameStats(24.0D, 22.0D, 21.0D, 25.0D, 28.0D, 0.30D, 120);
		FrameStats calm = new FrameStats(9.0D, 9.5D, 9.0D, 10.5D, 12.0D, 0.0D, 120);

		// GPU_BOUND must NOT engage CPU throttle knobs.
		for (int i = 0; i < 5; i++) {
			throttle.update(BottleneckDetector.Kind.GPU_BOUND, over, 16.67D, 1.0D, 1_000L + i * 500L);
		}

		assertEquals(0, throttle.level());
		assertEquals(1.0D, throttle.particleScale(), 1.0E-6);
		assertEquals(1.0D, throttle.entityDistanceScale(), 1.0E-6);
		assertEquals(1.0D, throttle.chunkBudgetScale(), 1.0E-6);

		// CPU_BOUND ramps down safe CPU knobs smoothly.
		for (int i = 0; i < 5; i++) {
			throttle.update(BottleneckDetector.Kind.CPU_BOUND, over, 16.67D, 1.0D, 5_000L + i * 500L);
		}

		assertTrue(throttle.level() >= 3);
		assertTrue(throttle.particleScale() < 0.80D);
		assertTrue(throttle.entityDistanceScale() < 0.85D);
		assertTrue(throttle.chunkBudgetScale() < 0.70D);

		// Recovery brings every knob cleanly back to 1.0.
		for (int i = 0; i < 10; i++) {
			throttle.update(BottleneckDetector.Kind.BALANCED, calm, 16.67D, 1.0D, 10_000L + i * 1_500L);
		}

		assertEquals(0, throttle.level());
		assertEquals(1.0D, throttle.particleScale(), 1.0E-6);
		assertEquals(1.0D, throttle.entityDistanceScale(), 1.0E-6);
		assertEquals(1.0D, throttle.chunkBudgetScale(), 1.0E-6);
	}
}
