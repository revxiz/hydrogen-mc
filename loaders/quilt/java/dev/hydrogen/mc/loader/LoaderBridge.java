package dev.hydrogen.mc.loader;

import net.fabricmc.api.EnvType;
import org.quiltmc.loader.api.ModContainer;
import org.quiltmc.loader.api.QuiltLoader;
import org.quiltmc.loader.api.minecraft.MinecraftQuiltLoader;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The few loader facts Hydrogen needs, answered by Quilt Loader. Quilt also
 * reports Fabric mods here, so Sodium and friends are seen either way.
 */
public final class LoaderBridge {
	private LoaderBridge() {
	}

	public static String name() {
		return "Quilt";
	}

	public static String loaderVersion() {
		try {
			return QuiltLoader.getModContainer("quilt_loader")
					.map(c -> c.metadata().version().raw())
					.orElse("unknown");
		} catch (Throwable t) {
			return "unknown";
		}
	}

	public static String modVersion() {
		try {
			return QuiltLoader.getModContainer("hydrogen")
					.map(c -> c.metadata().version().raw())
					.orElse("1.3.0");
		} catch (Throwable t) {
			return "1.3.0";
		}
	}

	public static Path configDir() {
		return QuiltLoader.getConfigDir();
	}

	/** Safe from a mixin config plugin, before any game class loads. */
	public static boolean isModLoaded(String id) {
		return QuiltLoader.isModLoaded(id);
	}

	/** Every loaded mod id -> version string. Safe during pre-launch and mixin plugin init. */
	public static Map<String, String> loadedMods() {
		try {
			Map<String, String> out = new LinkedHashMap<>();

			for (ModContainer mod : QuiltLoader.getAllMods()) {
				String id = mod.metadata().id();
				String ver = mod.metadata().version().raw();
				out.put(id, ver);
			}

			return Collections.unmodifiableMap(out);
		} catch (Throwable t) {
			return Collections.emptyMap();
		}
	}

	public static boolean physicalClient() {
		return MinecraftQuiltLoader.getEnvironmentType() == EnvType.CLIENT;
	}
}
