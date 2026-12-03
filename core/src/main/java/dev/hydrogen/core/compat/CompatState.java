package dev.hydrogen.core.compat;

import dev.hydrogen.core.HLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Full startup + runtime compatibility state for Hydrogen.
 *
 * Combines proactive startup mod discovery ({@link CompatRegistry}), mixin
 * pre-apply conflict resolutions, and runtime self-healing circuit breakers so
 * no mod clash or unexpected runtime failure can ever crash the game.
 */
public final class CompatState {
	private volatile RenderBackend backend = RenderBackend.UNKNOWN;
	private volatile boolean sodium;
	private volatile boolean vulkanMod;
	private volatile boolean iris;
	private volatile boolean ixeris;
	private volatile String gpuVendor = "unknown";
	private volatile String gpuRenderer = "unknown";

	private volatile CompatRegistry.Plan plan = CompatRegistry.Plan.empty();
	private volatile boolean ignoreConflictGuard;
	private final Set<Feature> runtimeDisabled = Collections.synchronizedSet(EnumSet.noneOf(Feature.class));
	private final Map<Feature, String> runtimeReasons = Collections.synchronizedMap(new EnumMap<>(Feature.class));
	private final List<CompatEntry> runtimeEntries = new CopyOnWriteArrayList<>();

	public RenderBackend backend() {
		return backend;
	}

	public void setBackend(RenderBackend backend) {
		this.backend = backend;
	}

	public boolean sodium() {
		return sodium;
	}

	public boolean vulkanMod() {
		return vulkanMod;
	}

	public boolean iris() {
		return iris;
	}

	public boolean ixeris() {
		return ixeris;
	}

	public void setMods(boolean sodium, boolean vulkanMod, boolean iris) {
		this.sodium = sodium;
		this.vulkanMod = vulkanMod;
		this.iris = iris;
	}

	public void applyDiscovery(Map<String, String> loadedMods, boolean sodium, boolean vulkanMod, boolean iris, boolean ixeris) {
		this.sodium = sodium;
		this.vulkanMod = vulkanMod;
		this.iris = iris;
		this.ixeris = ixeris;
		this.plan = CompatRegistry.evaluate(loadedMods);
	}

	public CompatRegistry.Plan plan() {
		return plan;
	}

	public String gpuVendor() {
		return gpuVendor;
	}

	public String gpuRenderer() {
		return gpuRenderer;
	}

	public void setGpu(String vendor, String renderer) {
		this.gpuVendor = vendor == null ? "unknown" : vendor;
		this.gpuRenderer = renderer == null ? "unknown" : renderer;
	}

	public void setIgnoreConflictGuard(boolean ignore) {
		this.ignoreConflictGuard = ignore;
	}

	public boolean ignoreConflictGuard() {
		return ignoreConflictGuard;
	}

	/** True when Mod-Conflict Auto-Guard (startup mod rules) would disable this feature. */
	public boolean guardedByMod(Feature feature) {
		return plan.isDisabled(feature);
	}

	/**
	 * True when neither active startup mod-conflict guard rules nor a runtime
	 * safety circuit breaker has disabled this feature.
	 */
	public boolean allowed(Feature feature) {
		if (runtimeDisabled.contains(feature)) {
			return false;
		}

		return ignoreConflictGuard || !plan.isDisabled(feature);
	}

	/** Concise startup summary of every overlapping module turned off by Mod-Conflict Auto-Guard, or empty if none. */
	public String startupGuardSummary() {
		Set<Feature> guarded = plan.disabledFeatures();

		if (guarded.isEmpty()) {
			return "";
		}

		if (ignoreConflictGuard) {
			return "Mod-Conflict Auto-Guard OVERRIDDEN (compat.ignoreConflictGuard=true): keeping "
					+ guarded.size() + " overlapping module(s) active at user's request.";
		}

		StringBuilder sb = new StringBuilder("Mod-Conflict Auto-Guard disabled ");
		sb.append(guarded.size()).append(" overlapping module(s): ");
		boolean first = true;

		for (Feature f : guarded) {
			if (!first) {
				sb.append("; ");
			}

			first = false;
			sb.append(f.label()).append(" [").append(plan.reasonFor(f)).append(']');
		}

		sb.append(". All other Hydrogen features remain active (set compat.ignoreConflictGuard=true to override).");
		return sb.toString();
	}

	/** Records a proactive mixin skip (for example when a bytecode target was altered by another mod). */
	public void recordMixinSkip(Feature feature, String mixinName, String reason) {
		if (runtimeDisabled.add(feature)) {
			runtimeReasons.put(feature, reason);
			runtimeEntries.add(new CompatEntry(
					mixinName, feature.label(), "", CompatStatus.CONFLICT_RESOLVED,
					EnumSet.of(feature), reason));
			HLog.once("compat-skip-" + feature.name(),
					"Hydrogen compat: skipped " + mixinName + " (" + reason + ")");
		}
	}

	/**
	 * Runtime self-healing circuit breaker. Disables only the failing feature for
	 * the current session, records the incident in the compatibility report, and
	 * logs once without crashing the game.
	 */
	public void tripBreaker(Feature feature, String hookName, Throwable cause) {
		if (runtimeDisabled.add(feature)) {
			String msg = cause == null ? "unexpected error"
					: cause.getClass().getSimpleName() + ": " + cause.getMessage();
			String resolution = "Hook " + hookName + " failed (" + msg + "); disabled cleanly for this session.";
			runtimeReasons.put(feature, resolution);
			runtimeEntries.add(new CompatEntry(
					hookName, feature.label(), "", CompatStatus.RUNTIME_FALLBACK,
					EnumSet.of(feature), resolution));
			HLog.warnOnce("breaker-" + feature.name(),
					"Hydrogen compat: " + feature.label() + " tripped safety breaker and stepped aside", cause);
		}
	}

	public List<CompatEntry> allEntries() {
		List<CompatEntry> out = new ArrayList<>(plan.entries());
		out.addAll(runtimeEntries);
		return out;
	}

	public Set<Feature> disabledFeatures() {
		EnumSet<Feature> all = EnumSet.noneOf(Feature.class);

		if (!ignoreConflictGuard) {
			all.addAll(plan.disabledFeatures());
		}

		synchronized (runtimeDisabled) {
			all.addAll(runtimeDisabled);
		}

		return all;
	}

	public String disableReason(Feature feature) {
		String r = runtimeReasons.get(feature);

		if (r != null) {
			return r;
		}

		return ignoreConflictGuard ? "" : plan.reasonFor(feature);
	}

	/** Reason reported by startup mod detection even when ignored, for UI tooltips. */
	public String rawGuardReason(Feature feature) {
		return plan.reasonFor(feature);
	}

	public int adaptedCount() {
		return (int) plan.adaptedCount() + runtimeEntries.size();
	}

	/** Framebuffer tricks only work on the OpenGL path when DRS is allowed by compat rules. */
	public boolean allowFramebufferScaling() {
		return backend.isGl() && !vulkanMod && allowed(Feature.DRS);
	}

	public String describe() {
		StringBuilder sb = new StringBuilder(backend.name().toLowerCase());

		if (sodium) {
			sb.append(" +sodium");
		}

		if (vulkanMod) {
			sb.append(" +vulkanmod");
		}

		if (iris) {
			sb.append(" +iris");
		}

		int adapted = adaptedCount();

		if (adapted > 0) {
			sb.append(" (").append(adapted).append(" compat rule").append(adapted == 1 ? "" : "s").append(")");
		}

		return sb.toString();
	}
}
