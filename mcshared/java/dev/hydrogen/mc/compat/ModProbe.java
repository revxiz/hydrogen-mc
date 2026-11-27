package dev.hydrogen.mc.compat;

import dev.hydrogen.core.compat.CompatState;
import dev.hydrogen.mc.loader.LoaderBridge;

import java.util.Collections;
import java.util.Map;

/**
 * Reads what else is installed. Hydrogen only observes these mods: it never
 * replaces their shaders or pipelines, so detection exists to decide which of
 * its own hooks are safe to apply and how to resolve any overlap cleanly.
 */
public final class ModProbe {
	private ModProbe() {
	}

	public static boolean loaded(String id) {
		try {
			return LoaderBridge.isModLoaded(id);
		} catch (Throwable t) {
			return false;
		}
	}

	public static Map<String, String> loadedMods() {
		try {
			Map<String, String> mods = LoaderBridge.loadedMods();
			return mods == null ? Collections.emptyMap() : mods;
		} catch (Throwable t) {
			return Collections.emptyMap();
		}
	}

	/** Sodium on Fabric and NeoForge, and its Forge ports. */
	public static boolean sodium() {
		return loaded("sodium") || loaded("embeddium") || loaded("rubidium") || loaded("xenon") || loaded("magnesium");
	}

	public static boolean vulkanMod() {
		return loaded("vulkanmod");
	}

	/** Iris, or its Forge port Oculus. */
	public static boolean iris() {
		return loaded("iris") || loaded("oculus");
	}

	public static boolean ixeris() {
		return loaded("ixeris");
	}

	public static void apply(CompatState state) {
		state.applyDiscovery(loadedMods(), sodium(), vulkanMod(), iris(), ixeris());
	}
}
