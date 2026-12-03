package dev.hydrogen.core.diag;

import dev.hydrogen.core.cpu.CpuTopology;
import dev.hydrogen.core.gc.GcPolicy;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Inspects the live JVM runtime and generates tailored, version-accurate JVM
 * flags for Minecraft — with accurate Java 25+ support.
 *
 * Key version rules:
 * <ul>
 *   <li>Java 25+: {@code -XX:+UseCompactObjectHeaders} is a standard product
 *       flag (JEP 519) — no {@code -XX:+UnlockExperimentalVMOptions} needed.</li>
 *   <li>Java 24: {@code -XX:+UseCompactObjectHeaders} is experimental (JEP 450)
 *       and requires {@code -XX:+UnlockExperimentalVMOptions}; never emitted
 *       blindly as a product flag.</li>
 *   <li>Java <= 23: {@code -XX:+UseCompactObjectHeaders} does not exist and is
 *       never recommended.</li>
 *   <li>Java 24+ ZGC: Generational ZGC is the only mode; never recommends the
 *       deprecated/removed {@code -XX:+ZGenerational} flag.</li>
 * </ul>
 */
public final class JvmAdvisor {
	public record JvmSnapshot(
			int javaMajor,
			String javaVersion,
			GcPolicy.CollectorKind collector,
			long xmsMb,
			long xmxMb,
			int physicalCores,
			int logicalThreads,
			List<String> inputArgs,
			boolean compactObjectHeaders,
			boolean unlockExperimental,
			boolean explicitGcInvokesConcurrent,
			boolean disableExplicitGc) {
	}

	public record Advice(
			String summaryLine,
			List<String> diagnostics,
			String recommendedFlags,
			int issueCount) {
	}

	private JvmAdvisor() {
	}

	/** Captures live JVM metadata from standard management APIs. Never throws. */
	public static JvmSnapshot captureLive(GcPolicy.Environment gcEnv, CpuTopology cpu) {
		int major = detectJavaMajor();
		String versionStr = System.getProperty("java.version", String.valueOf(major));
		List<String> args = safeInputArguments();

		long parsedXms = parseMemoryFlagMb(args, "-Xms");
		long parsedXmx = parseMemoryFlagMb(args, "-Xmx");

		if (parsedXmx <= 0L) {
			long maxBytes = Runtime.getRuntime().maxMemory();
			parsedXmx = maxBytes > 0L && maxBytes < Long.MAX_VALUE ? Math.max(256L, maxBytes / 1048576L) : 4096L;
		}

		int logical = cpu != null ? Math.max(1, cpu.logicalCount()) : Math.max(1, Runtime.getRuntime().availableProcessors());
		int physical = cpu != null ? Math.max(1, cpu.physicalCount()) : Math.max(1, logical / 2);

		boolean compactHeaders = GcPolicy.vmFlag("UseCompactObjectHeaders")
				|| hasFlag(args, "-XX:+UseCompactObjectHeaders");
		boolean unlockExp = GcPolicy.vmFlag("UnlockExperimentalVMOptions")
				|| hasFlag(args, "-XX:+UnlockExperimentalVMOptions");

		GcPolicy.CollectorKind kind = gcEnv != null ? gcEnv.collector() : GcPolicy.CollectorKind.UNKNOWN;
		boolean explicitConc = gcEnv != null ? gcEnv.explicitGcInvokesConcurrent()
				: hasFlag(args, "-XX:+ExplicitGCInvokesConcurrent");
		boolean disableExplicit = gcEnv != null ? gcEnv.disableExplicitGc()
				: hasFlag(args, "-XX:+DisableExplicitGC");

		return new JvmSnapshot(
				major,
				versionStr,
				kind,
				parsedXms,
				parsedXmx,
				physical,
				logical,
				args,
				compactHeaders,
				unlockExp,
				explicitConc,
				disableExplicit);
	}

	/** Pure-logic analyzer, fully unit-testable for any Java version, heap, CPU, or GC setup. */
	public static Advice analyze(JvmSnapshot snap) {
		List<String> notes = new ArrayList<>();
		int issues = 0;

		long effectiveXmx = snap.xmxMb() > 0L ? snap.xmxMb() : 4096L;
		String xmsText = snap.xmsMb() > 0L ? snap.xmsMb() + "M" : "unset";
		String summary = String.format(Locale.ROOT,
				"JVM: Java %d (%s) | GC: %s | Heap: -Xms=%s -Xmx=%dM | CPU: %dC/%dT",
				snap.javaMajor(), snap.javaVersion(), snap.collector().label(),
				xmsText, effectiveXmx, snap.physicalCores(), snap.logicalThreads());

		// 1. Heap sizing checks (-Xms vs -Xmx).
		if (snap.xmsMb() <= 0L) {
			issues++;
			notes.add("[WARN] -Xms is not set (JVM starts small and resizes heap mid-game, causing frame hitches). "
					+ "Set -Xms" + formatHeapArg(recommendedHeapMb(effectiveXmx))
					+ " to match -Xmx.");
		} else if (Math.abs(snap.xmsMb() - effectiveXmx) > 64L) {
			issues++;
			notes.add(String.format(Locale.ROOT,
					"[WARN] -Xms (%dM) does not match -Xmx (%dM). Matching both prevents dynamic heap-resize stutters.",
					snap.xmsMb(), effectiveXmx));
		}

		if (effectiveXmx < 2048L) {
			issues++;
			notes.add("[WARN] Heap limit (" + effectiveXmx + "M) is tight for modern Minecraft; allocate at least 4G if RAM allows.");
		} else if (effectiveXmx > 12288L && snap.collector() == GcPolicy.CollectorKind.G1) {
			issues++;
			notes.add("[TIP] Very large G1 heap (" + effectiveXmx + "M) can lengthen mixed GC pauses. "
					+ "For >12G modpacks, consider Generational ZGC or trimming -Xmx to 6G-10G.");
		}

		// 2. Collector & explicit GC safety checks.
		if (snap.collector() == GcPolicy.CollectorKind.G1 && !snap.explicitGcInvokesConcurrent()) {
			issues++;
			notes.add("[WARN] G1 GC without -XX:+ExplicitGCInvokesConcurrent: explicit System.gc() would cause ~200ms STW freezes "
					+ "(Hydrogen keeps GC coordination in reporting-only mode). Add -XX:+ExplicitGCInvokesConcurrent.");
		}

		if (snap.disableExplicitGc()) {
			notes.add("[INFO] -XX:+DisableExplicitGC is set; Hydrogen GC coordination stays reporting-only.");
		}

		if (snap.collector() == GcPolicy.CollectorKind.PARALLEL || snap.collector() == GcPolicy.CollectorKind.SERIAL) {
			issues++;
			notes.add("[WARN] " + snap.collector().label() + " GC uses long stop-the-world pauses unsuitable for smooth frame pacing. "
					+ "Switch to G1 (with -XX:+ExplicitGCInvokesConcurrent) or Generational ZGC.");
		}

		// 3. Java 25 Compact Object Headers & version-specific flag validation.
		if (snap.javaMajor() >= 25) {
			if (!snap.compactObjectHeaders()) {
				issues++;
				notes.add("[TIP] Java " + snap.javaMajor() + " detected: add -XX:+UseCompactObjectHeaders "
						+ "(standard product flag in Java 25+, no -XX:+UnlockExperimentalVMOptions needed) to cut object memory overhead.");
			} else if (snap.unlockExperimental() && !usesOtherExperimentalFlag(snap.inputArgs())) {
				notes.add("[INFO] -XX:+UseCompactObjectHeaders is a standard product flag on Java " + snap.javaMajor()
						+ "; -XX:+UnlockExperimentalVMOptions is no longer required.");
			}
		} else if (snap.javaMajor() == 24) {
			if (snap.compactObjectHeaders() && !snap.unlockExperimental()) {
				issues++;
				notes.add("[WARN] On Java 24, -XX:+UseCompactObjectHeaders requires -XX:+UnlockExperimentalVMOptions "
						+ "(upgrade to Java 25+ to use it as a standard product flag).");
			} else if (!snap.compactObjectHeaders()) {
				notes.add("[INFO] Upgrade to Java 25+ to enable -XX:+UseCompactObjectHeaders cleanly without experimental flags.");
			}
		} else if (snap.compactObjectHeaders()) {
			issues++;
			notes.add("[WARN] -XX:+UseCompactObjectHeaders is unsupported on Java " + snap.javaMajor() + " and should be removed.");
		}

		// 4. Flag removed / deprecated flags for the detected Java major version.
		if (snap.javaMajor() >= 24 && hasFlag(snap.inputArgs(), "-XX:+ZGenerational")) {
			issues++;
			notes.add("[WARN] -XX:+ZGenerational is obsolete/removed on Java " + snap.javaMajor()
					+ " (Generational ZGC is the only ZGC mode). Remove it from your JVM arguments.");
		}

		if (snap.javaMajor() >= 21 && snap.javaMajor() <= 23
				&& snap.collector() == GcPolicy.CollectorKind.ZGC
				&& !hasFlag(snap.inputArgs(), "-XX:+ZGenerational")) {
			issues++;
			notes.add("[TIP] ZGC on Java " + snap.javaMajor() + " benefits strongly from -XX:+ZGenerational.");
		}

		if (hasFlag(snap.inputArgs(), "-XX:+UseConcMarkSweepGC") || hasFlag(snap.inputArgs(), "-XX:+UseBiasedLocking")
				|| hasFlag(snap.inputArgs(), "-XX:+AggressiveOpts")) {
			issues++;
			notes.add("[WARN] Detected removed legacy JVM flag(s) (CMS / BiasedLocking / AggressiveOpts); remove them for modern Java.");
		}

		String flags = buildRecommendedFlags(snap, recommendedHeapMb(effectiveXmx));
		return new Advice(summary, Collections.unmodifiableList(notes), flags, issues);
	}

	/** Builds a clean, ready-to-paste JVM argument string tailored to the detected Java version, GC, CPU, and RAM. */
	public static String buildRecommendedFlags(JvmSnapshot snap, long targetHeapMb) {
		String heap = formatHeapArg(targetHeapMb);
		StringBuilder sb = new StringBuilder(220);
		sb.append("-Xms").append(heap).append(" -Xmx").append(heap);

		boolean useZgc = snap.collector() == GcPolicy.CollectorKind.ZGC;
		boolean useShenandoah = snap.collector() == GcPolicy.CollectorKind.SHENANDOAH;

		if (useZgc) {
			sb.append(" -XX:+UseZGC");

			if (snap.javaMajor() >= 21 && snap.javaMajor() <= 23) {
				sb.append(" -XX:+ZGenerational");
			}
		} else if (useShenandoah) {
			sb.append(" -XX:+UseShenandoahGC");
		} else {
			// Default & recommended general-purpose Minecraft profile: tuned G1 with concurrent explicit GC.
			int regionMb = targetHeapMb >= 8192L ? 16 : 8;
			int parallelThreads = Math.max(2, Math.min(8, snap.logicalThreads()));
			int concThreads = Math.max(1, Math.min(4, parallelThreads / 3));

			sb.append(" -XX:+UseG1GC")
					.append(" -XX:+ExplicitGCInvokesConcurrent")
					.append(" -XX:+ParallelRefProcEnabled")
					.append(" -XX:MaxGCPauseMillis=35")
					.append(" -XX:G1HeapRegionSize=").append(regionMb).append('M')
					.append(" -XX:G1ReservePercent=20")
					.append(" -XX:G1NewSizePercent=30")
					.append(" -XX:G1MaxNewSizePercent=40")
					.append(" -XX:ParallelGCThreads=").append(parallelThreads)
					.append(" -XX:ConcGCThreads=").append(concThreads);
		}

		if (snap.javaMajor() >= 25) {
			// Product flag on Java 25+ (JEP 519): never requires -XX:+UnlockExperimentalVMOptions.
			sb.append(" -XX:+UseCompactObjectHeaders");
		}

		sb.append(" -XX:+AlwaysPreTouch");
		return sb.toString();
	}

	private static long recommendedHeapMb(long currentXmxMb) {
		long clamped = Math.max(2048L, Math.min(16384L, currentXmxMb));
		// Round to nearest 512 MB step for clean arguments.
		return Math.max(2048L, ((clamped + 256L) / 512L) * 512L);
	}

	private static String formatHeapArg(long mb) {
		if (mb % 1024L == 0L) {
			return (mb / 1024L) + "G";
		}

		return mb + "M";
	}

	private static int detectJavaMajor() {
		try {
			return Runtime.version().feature();
		} catch (Throwable ignored) {
			String spec = System.getProperty("java.specification.version", "17");

			try {
				if (spec.startsWith("1.")) {
					spec = spec.substring(2);
				}

				int dot = spec.indexOf('.');
				return Integer.parseInt(dot > 0 ? spec.substring(0, dot) : spec);
			} catch (NumberFormatException e) {
				return 17;
			}
		}
	}

	private static List<String> safeInputArguments() {
		try {
			List<String> raw = ManagementFactory.getRuntimeMXBean().getInputArguments();
			return raw == null ? List.of() : List.copyOf(raw);
		} catch (Throwable ignored) {
			return List.of();
		}
	}

	/** Parses {@code -Xms4G} / {@code -Xmx6144m} style flags into megabytes, or -1 if absent. */
	static long parseMemoryFlagMb(List<String> args, String prefix) {
		if (args == null) {
			return -1L;
		}

		long found = -1L;

		for (String arg : args) {
			if (arg == null || !arg.startsWith(prefix) || arg.length() <= prefix.length()) {
				continue;
			}

			String body = arg.substring(prefix.length()).trim().toLowerCase(Locale.ROOT);

			if (body.isEmpty()) {
				continue;
			}

			try {
				char unit = body.charAt(body.length() - 1);
				long val;

				if (unit == 'g') {
					val = Long.parseLong(body.substring(0, body.length() - 1)) * 1024L;
				} else if (unit == 'm') {
					val = Long.parseLong(body.substring(0, body.length() - 1));
				} else if (unit == 'k') {
					val = Math.max(1L, Long.parseLong(body.substring(0, body.length() - 1)) / 1024L);
				} else {
					val = Math.max(1L, Long.parseLong(body) / 1048576L);
				}

				if (val > 0L) {
					found = val;
				}
			} catch (NumberFormatException ignored) {
			}
		}

		return found;
	}

	private static boolean hasFlag(List<String> args, String exact) {
		if (args == null) {
			return false;
		}

		for (String arg : args) {
			if (exact.equals(arg)) {
				return true;
			}
		}

		return false;
	}

	private static boolean usesOtherExperimentalFlag(List<String> args) {
		if (args == null) {
			return false;
		}

		for (String arg : args) {
			if (arg == null) {
				continue;
			}

			if (arg.startsWith("-XX:G1NewSizePercent") || arg.startsWith("-XX:G1MaxNewSizePercent")
					|| arg.contains("Shenandoah") || arg.contains("ZUncommit")) {
				return true;
			}
		}

		return false;
	}
}
