package dev.hydrogen.core.gc;

import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.hw.Budget;
import dev.hydrogen.core.hw.HardwareProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GcCoordinatorTest {
	private static Budget newBudget(HConfig config) {
		return new Budget(config, new HardwareProfile());
	}

	@Test
	void policyBlocksExplicitGcOnStopTheWorldCollectors() {
		GcPolicy.Environment g1Stw = GcPolicy.evaluate(
				List.of("G1 Young Generation", "G1 Old Generation"), false, false, "G1 Old Gen");
		assertEquals(GcPolicy.CollectorKind.G1, g1Stw.collector());
		assertFalse(g1Stw.concurrentExplicitGc());
		assertFalse(g1Stw.explicitGcSafe());
		assertTrue(g1Stw.reportingOnlyReason().contains("-XX:+ExplicitGCInvokesConcurrent"));

		GcPolicy.Environment parallel = GcPolicy.evaluate(
				List.of("PS Scavenge", "PS MarkSweep"), false, true, "PS Old Gen");
		assertEquals(GcPolicy.CollectorKind.PARALLEL, parallel.collector());
		assertFalse(parallel.explicitGcSafe());

		GcPolicy.Environment serial = GcPolicy.evaluate(
				List.of("Copy", "MarkSweepCompact"), false, true, "Tenured Gen");
		assertEquals(GcPolicy.CollectorKind.SERIAL, serial.collector());
		assertFalse(serial.explicitGcSafe());
	}

	@Test
	void policyAllowsExplicitGcOnlyWhenConcurrentAndNotDisabled() {
		GcPolicy.Environment g1Concurrent = GcPolicy.evaluate(
				List.of("G1 Young Generation", "G1 Concurrent GC", "G1 Old Generation"), false, true, "G1 Old Gen");
		assertTrue(g1Concurrent.explicitGcSafe());

		GcPolicy.Environment g1Disabled = GcPolicy.evaluate(
				List.of("G1 Young Generation", "G1 Old Generation"), true, true, "G1 Old Gen");
		assertFalse(g1Disabled.explicitGcSafe());
		assertTrue(g1Disabled.reportingOnlyReason().contains("DisableExplicitGC"));

		GcPolicy.Environment zgc = GcPolicy.evaluate(
				List.of("ZGC Minor Pauses", "ZGC Major Cycles"), false, false, "ZGC Old Generation");
		assertEquals(GcPolicy.CollectorKind.ZGC, zgc.collector());
		assertTrue(zgc.explicitGcSafe());

		GcPolicy.Environment shenandoah = GcPolicy.evaluate(
				List.of("Shenandoah Pauses", "Shenandoah Cycles"), false, false, "Shenandoah");
		assertEquals(GcPolicy.CollectorKind.SHENANDOAH, shenandoah.collector());
		assertTrue(shenandoah.explicitGcSafe());
	}

	@Test
	void g1WithoutConcurrentFlagNeverTriggersEvenIfConfigForcesTrue() {
		HConfig config = new HConfig(null);
		config.set("gc.enabled", "true");
		AtomicInteger calls = new AtomicInteger();

		GcCoordinator gc = new GcCoordinator(config, newBudget(config), calls::incrementAndGet);
		gc.installForTest(GcPolicy.evaluate(
				List.of("G1 Young Generation", "G1 Old Generation"), false, false, "G1 Old Gen"));

		assertFalse(gc.canTriggerExplicitGc());
		assertTrue(gc.reportingOnly());
		assertFalse(gc.tickAt(0.0D, true, true, 120_000L, 95.0D));
		assertFalse(gc.onWorldTransitionAt(120_000L, 95.0D));
		assertEquals(0, calls.get());
	}

	@Test
	void autoConfigDefaultsSafelyPerCollector() {
		HConfig config = new HConfig(null);
		assertEquals(HConfig.AUTO, config.raw("gc.enabled"));

		GcCoordinator onG1Stw = new GcCoordinator(config, newBudget(config), () -> {});
		onG1Stw.installForTest(GcPolicy.evaluate(List.of("G1 Young Generation", "G1 Old Generation"), false, false, "G1 Old Gen"));
		assertFalse(onG1Stw.gcEnabledByConfig());
		assertFalse(onG1Stw.canTriggerExplicitGc());

		GcCoordinator onZgc = new GcCoordinator(config, newBudget(config), () -> {});
		onZgc.installForTest(GcPolicy.evaluate(List.of("ZGC Pauses", "ZGC Cycles"), false, false, "ZHeap"));
		assertTrue(onZgc.gcEnabledByConfig());
		assertTrue(onZgc.canTriggerExplicitGc());
	}

	@Test
	void triggersFromOldGenOccupancyAndNotLowOldGen() {
		HConfig config = new HConfig(null);
		config.set("gc.heapTriggerPercent", "70");
		config.set("gc.minIntervalSeconds", "5");
		AtomicInteger calls = new AtomicInteger();

		GcCoordinator gc = new GcCoordinator(config, newBudget(config), calls::incrementAndGet);
		gc.installForTest(GcPolicy.evaluate(List.of("G1 Young Generation", "G1 Old Generation"), false, true, "G1 Old Gen"));

		// Low Old Gen (even if Eden churn were high) must never trigger.
		assertFalse(gc.tickAt(0.0D, false, true, 60_000L, 18.0D));
		assertFalse(gc.onWorldTransitionAt(60_000L, 20.0D));

		// High Old Gen during pause triggers once and respects cooldown.
		assertTrue(gc.tickAt(0.0D, false, true, 60_000L, 78.0D));
		assertFalse(gc.tickAt(0.0D, false, true, 61_000L, 78.0D));
	}

	@Test
	void triggeredSweepLogsWorstPauseAndTripsBreakerOver50Ms() {
		HConfig config = new HConfig(null);
		GcCoordinator gc = new GcCoordinator(config, newBudget(config), () -> {
			try {
				Thread.sleep(60L);
			} catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		});
		gc.installForTest(GcPolicy.evaluate(List.of("G1 Young Generation", "G1 Old Generation"), false, true, "G1 Old Gen"));

		assertTrue(gc.canTriggerExplicitGc());
		gc.runTriggeredSweep("test", 80.0D);

		assertTrue(gc.stats().worstPauseMs() >= 50L, "Expected worstPauseMs >= 50, got " + gc.stats().worstPauseMs());
		assertTrue(gc.pauseBreakerTripped(), "Long triggered sweep must trip session STW safety breaker");
		assertFalse(gc.canTriggerExplicitGc(), "After breaker trips, explicit GC must be disabled for the session");
	}

	@Test
	void g1StwStartupWarningWithNullThrowableNeverCrashesBoot() {
		HConfig config = new HConfig(null);
		config.set("gc.enabled", "true");
		GcCoordinator gc = new GcCoordinator(config, newBudget(config), () -> {});

		// Must not throw NullPointerException when HLog.warnOnce is called with null Throwable.
		dev.hydrogen.core.HLog.warnOnce("test-null-throwable-guard", "Testing null throwable safety", null);
		gc.install();
		assertTrue(gc.stats() != null);
	}
}
