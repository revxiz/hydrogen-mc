package dev.hydrogen.core.compat;

/** Outcome of evaluating a loaded mod or runtime hook against Hydrogen. */
public enum CompatStatus {
	/** Runs cleanly alongside Hydrogen with no hook changes needed. */
	COMPATIBLE,
	/** Overlapping subsystem detected; Hydrogen stepped aside cleanly so both mods work together. */
	ADAPTED,
	/** Invasive or incompatible hook avoided proactively to prevent crashes or visual artifacts. */
	CONFLICT_RESOLVED,
	/** A hook failed at runtime and was tripped off cleanly for this session. */
	RUNTIME_FALLBACK
}
