package dev.hydrogen.core.gc;

import dev.hydrogen.core.HLog;
import dev.hydrogen.core.config.HConfig;
import dev.hydrogen.core.hw.Budget;

import javax.management.Notification;
import javax.management.NotificationEmitter;
import javax.management.NotificationListener;
import javax.management.openmbean.CompositeData;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Observes JVM GC notifications and memory pools, and (only when concurrent
 * explicit GC is confirmed) pulls collections into moments the player will not
 * feel: a paused game, an open screen, world transitions, or calm idle moments.
 *
 * Safety invariants:
 * <ul>
 *   <li>Never invokes {@code System.gc()} on G1, Parallel, Serial, or unknown
 *       collectors unless {@code -XX:+ExplicitGCInvokesConcurrent} is enabled.</li>
 *   <li>Defaults to {@code gc.enabled=auto}, which activates only on confirmed
 *       concurrent explicit collectors (ZGC, Shenandoah, or G1 with
 *       {@code ExplicitGCInvokesConcurrent}).</li>
 *   <li>Evaluates trigger thresholds against post-GC Old Gen occupancy rather
 *       than total heap usage, so high short-lived Eden churn never causes
 *       redundant full collections.</li>
 *   <li>Logs pause duration for every Hydrogen-triggered collection, feeds it
 *       into {@code worstPauseMs}, and trips a session safety breaker if a
 *       triggered collection ever pauses longer than 50 ms.</li>
 * </ul>
 */
public final class GcCoordinator {
	private static final String GC_NOTIFICATION = "com.sun.management.gc.notification";
	private static final long TRIGGERED_PAUSE_WARN_MS = 25L;
	private static final long TRIGGERED_PAUSE_BREAKER_MS = 50L;

	@FunctionalInterface
	public interface TriggerAction {
		void run();
	}

	private final HConfig config;
	private final Budget budget;
	private final TriggerAction triggerAction;
	private final List<NotificationEmitter> emitters = new ArrayList<>();
	private final NotificationListener listener = this::onNotification;
	private final AtomicBoolean collecting = new AtomicBoolean();

	private MemoryMXBean memory;
	private MemoryPoolMXBean oldGenPool;
	private GcPolicy.Environment env = new GcPolicy.Environment(GcPolicy.CollectorKind.UNKNOWN, false, false, "");
	private boolean installed;
	private volatile boolean pauseBreakerTripped;

	// Last GC notification timestamp & cause for stutter correlation.
	private volatile long lastPauseAtMs;
	private volatile long lastPauseDurationMs;
	private volatile String lastPauseName = "";

	// Allocation-rate estimation from heap delta between samples.
	private long allocSampleMs;
	private long allocLastHeapBytes;
	private double allocAccumMb;
	private volatile double allocationRateMbPerSec;

	// Live counters.
	private volatile long lastSweepMs;
	private volatile long lastActionMs;
	private volatile long sweeps;
	private volatile long pauses;
	private volatile long pauseMsTotal;
	private volatile long worstPauseMs;
	private volatile long pausesDuringAction;
	private volatile long reclaimedMb;
	private volatile double lastTriggeredPauseMs;
	private volatile long observedOldGenPostGcBytes = -1L;
	private volatile long observedOldGenMaxBytes = -1L;

	public GcCoordinator(HConfig config, Budget budget) {
		this(config, budget, System::gc);
	}

	/** Package-private constructor for deterministic unit tests without invoking real {@code System.gc()}. */
	GcCoordinator(HConfig config, Budget budget, TriggerAction triggerAction) {
		this.config = config;
		this.budget = budget;
		this.triggerAction = triggerAction == null ? System::gc : triggerAction;
	}

	/** Safe on a JVM without the management module; failure leaves coordination off. */
	public void install() {
		if (installed) {
			return;
		}

		try {
			memory = ManagementFactory.getMemoryMXBean();
			oldGenPool = GcPolicy.findOldGenPool(ManagementFactory.getMemoryPoolMXBeans());
			env = GcPolicy.detectLive();

			for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
				if (bean instanceof NotificationEmitter emitter) {
					emitter.addNotificationListener(listener, null, null);
					emitters.add(emitter);
				}
			}

			installed = true;
			logStartupPolicy();
		} catch (Throwable t) {
			HLog.warnOnce("gc-install", "Hydrogen: GC coordination unavailable on this JVM", t);
		}
	}

	/** Test helper to install a synthetic collector environment without real JMX hooks. */
	void installForTest(GcPolicy.Environment environment) {
		this.env = environment;
		this.installed = true;
		this.pauseBreakerTripped = false;
	}

	private void logStartupPolicy() {
		if (!env.explicitGcSafe()) {
			String reason = env.reportingOnlyReason();

			if (!reason.isEmpty()) {
				if (env.disableExplicitGc()) {
					HLog.once("gc-reporting-only", "Hydrogen: " + reason);
				} else {
					HLog.warnOnce("gc-stw-guard", "Hydrogen: " + reason, null);
				}
			}
		} else if (!gcEnabledByConfig()) {
			HLog.once("gc-config-off", "Hydrogen: GC coordination disabled by config (reporting-only mode)");
		}
	}

	/** Effective config enable state: {@code auto} resolves to {@code env.explicitGcSafe()}. */
	public boolean gcEnabledByConfig() {
		return config.boolAuto("gc.enabled", env.explicitGcSafe());
	}

	/** True when Hydrogen is both configured and allowed by STW safety rules to request GC. */
	public boolean canTriggerExplicitGc() {
		return installed && !pauseBreakerTripped && env.explicitGcSafe() && gcEnabledByConfig();
	}

	public boolean reportingOnly() {
		return installed && !canTriggerExplicitGc();
	}

	public GcPolicy.Environment environment() {
		return env;
	}

	private void onNotification(Notification n, Object handback) {
		if (!GC_NOTIFICATION.equals(n.getType()) || !(n.getUserData() instanceof CompositeData data)) {
			return;
		}

		try {
			String gcName = String.valueOf(data.get("gcName"));
			String lower = gcName.toLowerCase(Locale.ROOT);
			String cause = String.valueOf(data.get("gcCause"));
			CompositeData info = (CompositeData) data.get("gcInfo");
			long durationMs = (Long) info.get("duration");

			// Capture post-GC Old Gen occupancy directly from notification memory map when available.
			captureOldGenFromNotification(info);

			// Concurrent cycles report their full wall cycle length, not a stop-the-world pause.
			if (lower.contains("cycles") || lower.contains("concurrent")) {
				return;
			}

			recordObservedPause(durationMs, gcName, cause, System.currentTimeMillis());
		} catch (Throwable ignored) {
			// Vendor-specific payload shape; telemetry counters remain best-effort.
		}
	}

	private void captureOldGenFromNotification(CompositeData gcInfo) {
		if (oldGenPool == null || gcInfo == null) {
			return;
		}

		try {
			Object afterObj = gcInfo.get("memoryUsageAfterGc");

			if (afterObj instanceof javax.management.openmbean.TabularData table) {
				CompositeData entry = table.get(new Object[]{oldGenPool.getName()});

				if (entry != null && entry.get("value") instanceof CompositeData usageData) {
					MemoryUsage usage = MemoryUsage.from(usageData);

					if (usage != null) {
						observedOldGenPostGcBytes = usage.getUsed();
						long max = usage.getMax() > 0L ? usage.getMax() : usage.getCommitted();

						if (max > 0L) {
							observedOldGenMaxBytes = max;
						}
					}
				}
			}
		} catch (Throwable ignored) {
			// Fall back to MemoryPoolMXBean.getCollectionUsage().
		}
	}

	void recordObservedPause(long durationMs, String gcName, String cause, long nowMs) {
		if (durationMs < 0L) {
			return;
		}

		pauses++;
		pauseMsTotal += durationMs;
		lastPauseAtMs = nowMs;
		lastPauseDurationMs = durationMs;
		lastPauseName = gcName == null ? "GC" : gcName;

		if (durationMs > worstPauseMs) {
			worstPauseMs = durationMs;
		}

		if (nowMs - lastActionMs < config.fixed("gc.combatLockoutMs")) {
			pausesDuringAction++;
		}

		if (collecting.get() && cause != null && cause.toLowerCase(Locale.ROOT).contains("system.gc")) {
			lastTriggeredPauseMs = Math.max(lastTriggeredPauseMs, durationMs);
		}
	}

	/** Called whenever the player attacks, is hurt, or uses an item. */
	public void markAction() {
		lastActionMs = System.currentTimeMillis();
	}

	/** Samples heap growth at ~1 Hz to keep allocation-rate telemetry current without overhead. */
	public void sampleAllocationRate(long nowMs) {
		long usedBytes = used();

		if (usedBytes <= 0L) {
			return;
		}

		if (allocSampleMs == 0L) {
			allocSampleMs = nowMs;
			allocLastHeapBytes = usedBytes;
			return;
		}

		if (usedBytes > allocLastHeapBytes) {
			allocAccumMb += (usedBytes - allocLastHeapBytes) / 1048576.0D;
		}

		allocLastHeapBytes = usedBytes;
		long elapsedMs = nowMs - allocSampleMs;

		if (elapsedMs >= 1_000L) {
			double rate = allocAccumMb / (elapsedMs / 1000.0D);
			allocationRateMbPerSec = allocationRateMbPerSec <= 0.0D
					? rate
					: allocationRateMbPerSec * 0.6D + rate * 0.4D;
			allocSampleMs = nowMs;
			allocAccumMb = 0.0D;
		}
	}

	/**
	 * @param movementSpeed blocks per tick of horizontal motion
	 * @param screenOpen    a non-render screen such as inventory or a chest is open
	 * @param paused        the game loop is paused
	 */
	public void tick(double movementSpeed, boolean screenOpen, boolean paused) {
		long now = System.currentTimeMillis();
		sampleAllocationRate(now);
		tickAt(movementSpeed, screenOpen, paused, now, oldGenPercent());
	}

	/** Core decision logic, split out for deterministic unit testing. */
	boolean tickAt(double movementSpeed, boolean screenOpen, boolean paused, long nowMs, double oldGenPct) {
		if (!canTriggerExplicitGc() || collecting.get()) {
			return false;
		}

		if (nowMs - lastSweepMs < budget.gcMinIntervalSeconds() * 1000.0D) {
			return false;
		}

		if (nowMs - lastActionMs < config.fixed("gc.combatLockoutMs")) {
			return false;
		}

		boolean idle = movementSpeed <= 0.012D && config.boolAuto("gc.allowWhileIdle", env.concurrentExplicitGc());
		boolean window = paused || idle || (screenOpen && config.bool("gc.allowOnScreenOpen"));

		if (!window || oldGenPct < budget.gcHeapTriggerPercent()) {
			return false;
		}

		lastSweepMs = nowMs;
		collectAsync("safe window", oldGenPct);
		return true;
	}

	/**
	 * Called on world unload or dimension switch, when unreachable chunk meshes
	 * and world state can be reclaimed concurrently.
	 */
	public void onWorldTransition() {
		onWorldTransitionAt(System.currentTimeMillis(), oldGenPercent());
	}

	boolean onWorldTransitionAt(long nowMs, double oldGenPct) {
		if (!canTriggerExplicitGc() || collecting.get()) {
			return false;
		}

		if (oldGenPct < 45.0D) {
			return false;
		}

		if (nowMs - lastSweepMs < 10_000L) {
			return false;
		}

		lastSweepMs = nowMs;
		collectAsync("world transition", oldGenPct);
		return true;
	}

	/** The render thread hands the request to a daemon thread; only runs on confirmed concurrent GCs. */
	private void collectAsync(String reason, double oldGenBeforePct) {
		if (!canTriggerExplicitGc()) {
			return;
		}

		if (!collecting.compareAndSet(false, true)) {
			return;
		}

		Thread t = new Thread(() -> runTriggeredSweep(reason, oldGenBeforePct), "Hydrogen GC request");
		t.setDaemon(true);
		t.start();
	}

	void runTriggeredSweep(String reason, double oldGenBeforePct) {
		try {
			long beforeBytes = used();
			long pauseCountBefore = pauses;
			long startNs = System.nanoTime();
			lastTriggeredPauseMs = 0.0D;
			sweeps++;

			triggerAction.run();

			long wallMs = (System.nanoTime() - startNs) / 1_000_000L;
			long afterBytes = used();
			long freedMb = afterBytes < beforeBytes ? (beforeBytes - afterBytes) / 1048576L : 0L;
			reclaimedMb += freedMb;

			// Use the JMX pause reported for this System.gc() if available, otherwise wall time.
			double pauseMs = lastTriggeredPauseMs > 0.0D ? lastTriggeredPauseMs : wallMs;
			lastTriggeredPauseMs = pauseMs;

			// Ensure every Hydrogen-triggered collection updates worstPauseMs tracking.
			long roundedPause = Math.max(0L, Math.round(pauseMs));

			if (pauses == pauseCountBefore) {
				recordObservedPause(roundedPause, env.collector().label() + " (Hydrogen)", "System.gc()",
						System.currentTimeMillis());
			} else if (roundedPause > worstPauseMs) {
				worstPauseMs = roundedPause;
			}

			double oldGenAfterPct = oldGenPercent();

			if (roundedPause >= TRIGGERED_PAUSE_BREAKER_MS) {
				pauseBreakerTripped = true;
				HLog.LOG.warn(
						"Hydrogen GC [{}] paused for {} ms (reclaimed {} MB, Old Gen {}% -> {}%) — "
								+ "exceeded {} ms safety threshold; disabling proactive GC for this session.",
						reason, roundedPause, freedMb, Math.round(oldGenBeforePct), Math.round(oldGenAfterPct),
						TRIGGERED_PAUSE_BREAKER_MS);
			} else if (roundedPause >= TRIGGERED_PAUSE_WARN_MS) {
				HLog.LOG.warn(
						"Hydrogen GC [{}] took {} ms (reclaimed {} MB, Old Gen {}% -> {}%)",
						reason, roundedPause, freedMb, Math.round(oldGenBeforePct), Math.round(oldGenAfterPct));
			} else {
				HLog.LOG.info(
						"Hydrogen GC [{}] completed in {} ms (reclaimed {} MB, Old Gen {}% -> {}%)",
						reason, roundedPause, freedMb, Math.round(oldGenBeforePct), Math.round(oldGenAfterPct));
			}
		} catch (Throwable t) {
			HLog.warnOnce("gc-sweep-err", "Hydrogen: GC request failed", t);
		} finally {
			collecting.set(false);
		}
	}

	private long used() {
		if (memory == null) {
			return 0L;
		}

		try {
			return memory.getHeapMemoryUsage().getUsed();
		} catch (Throwable t) {
			return 0L;
		}
	}

	/** Live total heap occupancy percentage (for display/telemetry only; not used to trigger GC). */
	public double heapPercent() {
		if (memory == null) {
			return 0.0D;
		}

		try {
			MemoryUsage u = memory.getHeapMemoryUsage();
			long max = u.getMax() > 0L ? u.getMax() : u.getCommitted();
			return max > 0L ? 100.0D * u.getUsed() / max : 0.0D;
		} catch (Throwable t) {
			return 0.0D;
		}
	}

	/**
	 * Post-GC Old Gen occupancy percentage. Reads {@link MemoryPoolMXBean#getCollectionUsage()}
	 * (or the latest post-GC notification snapshot) so transient Eden allocations do
	 * not trigger false collections.
	 */
	public double oldGenPercent() {
		long used = oldGenUsedBytes();
		long max = oldGenMaxBytes();
		return max > 0L ? Math.min(100.0D, 100.0D * used / max) : 0.0D;
	}

	public long oldGenUsedBytes() {
		if (oldGenPool != null) {
			try {
				MemoryUsage postGc = oldGenPool.getCollectionUsage();

				if (postGc != null && postGc.getUsed() > 0L) {
					return postGc.getUsed();
				}

				if (observedOldGenPostGcBytes >= 0L) {
					return observedOldGenPostGcBytes;
				}

				// Unified single-generation pools (non-gen ZGC/Shenandoah) before first collection.
				MemoryUsage live = oldGenPool.getUsage();

				if (live != null) {
					return live.getUsed();
				}
			} catch (Throwable ignored) {
			}
		}

		return observedOldGenPostGcBytes >= 0L ? observedOldGenPostGcBytes : 0L;
	}

	public long oldGenMaxBytes() {
		if (oldGenPool != null) {
			try {
				MemoryUsage postGc = oldGenPool.getCollectionUsage();

				if (postGc != null) {
					long max = postGc.getMax() > 0L ? postGc.getMax() : postGc.getCommitted();

					if (max > 0L) {
						return max;
					}
				}

				MemoryUsage live = oldGenPool.getUsage();

				if (live != null) {
					long max = live.getMax() > 0L ? live.getMax() : live.getCommitted();

					if (max > 0L) {
						return max;
					}
				}
			} catch (Throwable ignored) {
			}
		}

		if (observedOldGenMaxBytes > 0L) {
			return observedOldGenMaxBytes;
		}

		if (memory != null) {
			try {
				MemoryUsage u = memory.getHeapMemoryUsage();
				return u.getMax() > 0L ? u.getMax() : u.getCommitted();
			} catch (Throwable ignored) {
			}
		}

		return 0L;
	}

	public long heapUsedBytes() {
		return used();
	}

	public long lastPauseAtMs() {
		return lastPauseAtMs;
	}

	public long lastPauseDurationMs() {
		return lastPauseDurationMs;
	}

	public String lastPauseName() {
		return lastPauseName;
	}

	public boolean pauseBreakerTripped() {
		return pauseBreakerTripped;
	}

	public void resetBreaker() {
		pauseBreakerTripped = false;
	}

	public String collector() {
		return env.describeCollector();
	}

	public String modeNote() {
		if (!installed) {
			return "unavailable";
		}

		if (pauseBreakerTripped) {
			return "reporting-only (pause breaker tripped)";
		}

		if (env.disableExplicitGc()) {
			return "reporting-only (DisableExplicitGC)";
		}

		if (!env.concurrentExplicitGc()) {
			return "reporting-only (" + env.collector().label() + " STW guard)";
		}

		return gcEnabledByConfig() ? "active (concurrent)" : "reporting-only (disabled)";
	}

	public GcStats stats() {
		return new GcStats(
				sweeps,
				pauses,
				pausesDuringAction,
				pauses == 0L ? 0.0D : (double) pauseMsTotal / pauses,
				worstPauseMs,
				heapPercent(),
				oldGenPercent(),
				oldGenUsedBytes() / 1048576L,
				oldGenMaxBytes() / 1048576L,
				allocationRateMbPerSec,
				lastTriggeredPauseMs,
				reclaimedMb,
				canTriggerExplicitGc(),
				reportingOnly(),
				modeNote());
	}

	public void shutdown() {
		for (NotificationEmitter emitter : emitters) {
			try {
				emitter.removeNotificationListener(listener);
			} catch (Throwable ignored) {
				// Already detached during teardown.
			}
		}

		emitters.clear();
		installed = false;
	}
}
