package dev.hydrogen.core.gc;

import com.sun.management.HotSpotDiagnosticMXBean;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Detects the active JVM garbage collector, explicit-GC JVM flags, and Old Gen
 * memory pool, then decides whether {@code System.gc()} is safe to invoke.
 *
 * Stop-the-world collectors (G1 without {@code -XX:+ExplicitGCInvokesConcurrent},
 * Parallel, Serial, and unknown collectors) are never permitted to receive
 * explicit {@code System.gc()} calls, preventing ~200+ ms Full GC freezes even
 * if the user enables {@code gc.enabled=true}.
 */
public final class GcPolicy {
	public enum CollectorKind {
		ZGC("ZGC"),
		SHENANDOAH("Shenandoah"),
		G1("G1"),
		PARALLEL("Parallel"),
		SERIAL("Serial"),
		UNKNOWN("unknown");

		private final String label;

		CollectorKind(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}
	}

	public record Environment(
			CollectorKind collector,
			boolean disableExplicitGc,
			boolean explicitGcInvokesConcurrent,
			String oldGenPoolName) {

		/** True only when {@code System.gc()} runs concurrently instead of forcing a STW Full GC. */
		public boolean concurrentExplicitGc() {
			return switch (collector) {
				case ZGC, SHENANDOAH -> true;
				case G1 -> explicitGcInvokesConcurrent;
				case PARALLEL, SERIAL, UNKNOWN -> false;
			};
		}

		/** True when calling {@code System.gc()} is permitted by JVM flags and STW safety rules. */
		public boolean explicitGcSafe() {
			return !disableExplicitGc && concurrentExplicitGc();
		}

		public String describeCollector() {
			return collector.label() + (concurrentExplicitGc() ? " (concurrent)" : " (STW explicit)");
		}

		/** Human-readable explanation when Hydrogen operates in reporting-only mode. */
		public String reportingOnlyReason() {
			if (disableExplicitGc) {
				return "-XX:+DisableExplicitGC is set; GC coordination is limited to telemetry/reporting.";
			}

			if (!concurrentExplicitGc()) {
				return switch (collector) {
					case G1 -> "G1 GC detected without -XX:+ExplicitGCInvokesConcurrent; explicit System.gc() disabled "
							+ "(reporting-only mode) to prevent stop-the-world Full GC freezes. Add "
							+ "-XX:+ExplicitGCInvokesConcurrent or switch to ZGC/Shenandoah to enable proactive GC.";
					case PARALLEL, SERIAL -> collector.label() + " GC uses stop-the-world Full GC for System.gc(); "
							+ "explicit GC disabled (reporting-only mode). Switch to ZGC, Shenandoah, or G1 with "
							+ "-XX:+ExplicitGCInvokesConcurrent to enable proactive GC.";
					default -> "Collector '" + collector.label() + "' does not confirm concurrent explicit GC; "
							+ "explicit System.gc() disabled (reporting-only mode).";
				};
			}

			return "";
		}
	}

	private GcPolicy() {
	}

	/** Inspects the live JVM's GC MXBeans, VM flags, and memory pools. */
	public static Environment detectLive() {
		List<String> gcNames = new ArrayList<>();

		for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
			if (bean != null && bean.getName() != null) {
				gcNames.add(bean.getName());
			}
		}

		boolean disableExplicit = vmFlag("DisableExplicitGC");
		boolean invokeConcurrent = vmFlag("ExplicitGCInvokesConcurrent");
		MemoryPoolMXBean oldPool = findOldGenPool(ManagementFactory.getMemoryPoolMXBeans());
		return evaluate(gcNames, disableExplicit, invokeConcurrent, oldPool != null ? oldPool.getName() : "");
	}

	/** Pure evaluation helper, directly unit-testable without mutating the running JVM. */
	public static Environment evaluate(
			List<String> gcBeanNames,
			boolean disableExplicitGc,
			boolean explicitGcInvokesConcurrent,
			String oldGenPoolName) {
		StringBuilder joined = new StringBuilder();

		if (gcBeanNames != null) {
			for (String n : gcBeanNames) {
				if (n != null) {
					joined.append(n.toLowerCase(Locale.ROOT)).append(';');
				}
			}
		}

		String all = joined.toString();
		CollectorKind kind;

		if (all.contains("zgc")) {
			kind = CollectorKind.ZGC;
		} else if (all.contains("shenandoah")) {
			kind = CollectorKind.SHENANDOAH;
		} else if (all.contains("g1")) {
			kind = CollectorKind.G1;
		} else if (all.contains("ps ") || all.contains("parallel")) {
			kind = CollectorKind.PARALLEL;
		} else if (all.contains("copy") || all.contains("marksweep") || all.contains("serial")) {
			kind = CollectorKind.SERIAL;
		} else {
			kind = CollectorKind.UNKNOWN;
		}

		return new Environment(kind, disableExplicitGc, explicitGcInvokesConcurrent,
				oldGenPoolName == null ? "" : oldGenPoolName);
	}

	/** Finds the Old Generation / Tenured heap pool (or unified heap pool for ZGC/Shenandoah). */
	public static MemoryPoolMXBean findOldGenPool(List<MemoryPoolMXBean> pools) {
		if (pools == null) {
			return null;
		}

		MemoryPoolMXBean fallback = null;

		for (MemoryPoolMXBean pool : pools) {
			if (pool == null || pool.getType() != MemoryType.HEAP) {
				continue;
			}

			String lower = pool.getName().toLowerCase(Locale.ROOT);

			if (lower.contains("old") || lower.contains("tenured")) {
				return pool;
			}

			// Non-generational ZGC / Shenandoah expose a single heap pool ("ZHeap", "Shenandoah").
			if (lower.contains("zheap") || lower.contains("shenandoah")) {
				fallback = pool;
			}
		}

		return fallback;
	}

	/** Reads a HotSpot VM boolean option, falling back to JVM input arguments. */
	public static boolean vmFlag(String name) {
		try {
			HotSpotDiagnosticMXBean hs = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);

			if (hs != null) {
				return Boolean.parseBoolean(hs.getVMOption(name).getValue());
			}
		} catch (Throwable ignored) {
			// Not HotSpot or flag absent; inspect command line arguments next.
		}

		try {
			for (String arg : ManagementFactory.getRuntimeMXBean().getInputArguments()) {
				if (arg.equals("-XX:+" + name)) {
					return true;
				}
			}
		} catch (Throwable ignored) {
			// Input arguments not readable in restricted environments.
		}

		return false;
	}
}
