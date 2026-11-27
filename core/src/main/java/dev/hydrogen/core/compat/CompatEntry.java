package dev.hydrogen.core.compat;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** One finding in the compatibility report, either from startup mod discovery or a runtime guard. */
public final class CompatEntry {
	private final String modId;
	private final String displayName;
	private final String version;
	private final CompatStatus status;
	private final Set<Feature> disabledFeatures;
	private final String resolution;

	public CompatEntry(String modId, String displayName, String version, CompatStatus status,
			Set<Feature> disabledFeatures, String resolution) {
		this.modId = modId == null ? "unknown" : modId;
		this.displayName = displayName == null ? this.modId : displayName;
		this.version = version == null ? "" : version;
		this.status = status == null ? CompatStatus.COMPATIBLE : status;
		this.disabledFeatures = disabledFeatures == null || disabledFeatures.isEmpty()
				? Collections.emptySet()
				: Collections.unmodifiableSet(EnumSet.copyOf(disabledFeatures));
		this.resolution = resolution == null ? "" : resolution;
	}

	public String modId() {
		return modId;
	}

	public String displayName() {
		return displayName;
	}

	public String version() {
		return version;
	}

	public CompatStatus status() {
		return status;
	}

	public Set<Feature> disabledFeatures() {
		return disabledFeatures;
	}

	public String resolution() {
		return resolution;
	}

	public String formatLine() {
		String ver = version.isEmpty() ? "" : " " + version;
		return displayName + ver + " [" + status.name().toLowerCase() + "] - " + resolution;
	}
}
