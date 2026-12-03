package dev.hydrogen.mc.loader;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The few loader facts Hydrogen needs, answered by Fabric Loader. */
public final class LoaderBridge {
	private LoaderBridge() {
	}

	public static String name() {
		return "Fabric";
	}

	public static String loaderVersion() {
		try {
			return FabricLoader.getInstance().getModContainer("fabricloader")
					.map(c -> c.getMetadata().getVersion().getFriendlyString())
					.orElse("unknown");
		} catch (Throwable t) {
			return "unknown";
		}
	}

	public static String modVersion() {
		try {
			return FabricLoader.getInstance().getModContainer("hydrogen")
					.map(c -> c.getMetadata().getVersion().getFriendlyString())
					.orElse("1.3.0");
		} catch (Throwable t) {
			return "1.3.0";
		}
	}

	public static Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	/** Safe from a mixin config plugin, before any game class loads. */
	public static boolean isModLoaded(String id) {
		return FabricLoader.getInstance().isModLoaded(id);
	}

	/** Every loaded mod id -> version string. Safe during pre-launch and mixin plugin init. */
	public static Map<String, String> loadedMods() {
		try {
			Map<String, String> out = new LinkedHashMap<>();

			for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
				String id = mod.getMetadata().getId();
				String ver = mod.getMetadata().getVersion().getFriendlyString();
				out.put(id, ver);
			}

			return Collections.unmodifiableMap(out);
		} catch (Throwable t) {
			return Collections.emptyMap();
		}
	}

	public static boolean physicalClient() {
		return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
	}
}
