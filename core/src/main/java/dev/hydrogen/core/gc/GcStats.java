package dev.hydrogen.core.gc;

/** Counters and memory telemetry snapshot for overlays, commands, and shutdown summaries. */
public record GcStats(
		long scheduledSweeps,
		long observedPauses,
		long pausesDuringAction,
		double meanPauseMs,
		double worstPauseMs,
		double heapPercent,
		double oldGenPercent,
		long oldGenUsedMb,
		long oldGenMaxMb,
		double allocationRateMbPerSec,
		double lastTriggeredPauseMs,
		long reclaimedMb,
		boolean active,
		boolean reportingOnly,
		String modeNote) {
}
