package dev.hydrogen.mc.loader;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The few loader facts Hydrogen needs, answered by Forge's FML. */
public final class LoaderBridge {
	private LoaderBridge() {
	}

	public static String name() {
		return "Forge";
	}

	public static String loaderVersion() {
		return loadedMods().getOrDefault("forge", "unknown");
	}

	public static String modVersion() {
		return loadedMods().getOrDefault("hydrogen", "1.3.0");
	}

	public static Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	/**
	 * Uses the loading mod list, which is filled before mixin configs are read,
	 * so this also works from the mixin plugin. Forge 1.20.1 to 1.21.11 expose it
	 * through {@code LoadingModList.get()}, 26.x made the lookup static, so the one
	 * method is found reflectively and works on both.
	 */
	public static boolean isModLoaded(String id) {
		try {
			Class<?> list = Class.forName("net.minecraftforge.fml.loading.LoadingModList");
			Method byId = list.getMethod("getModFileById", String.class);
			Object target = null;

			if (!Modifier.isStatic(byId.getModifiers())) {
				target = list.getMethod("get").invoke(null);

				if (target == null) {
					return false;
				}
			}

			return byId.invoke(target, id) != null;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Enumerates every mod present in Forge's LoadingModList reflectively across 1.20.1..26.x. */
	public static Map<String, String> loadedMods() {
		try {
			Class<?> listCls = Class.forName("net.minecraftforge.fml.loading.LoadingModList");
			Method getMods = listCls.getMethod("getMods");
			Object target = null;

			if (!Modifier.isStatic(getMods.getModifiers())) {
				target = listCls.getMethod("get").invoke(null);

				if (target == null) {
					return Collections.emptyMap();
				}
			}

			Object raw = getMods.invoke(target);

			if (!(raw instanceof List<?> mods)) {
				return Collections.emptyMap();
			}

			Map<String, String> out = new LinkedHashMap<>();

			for (Object info : mods) {
				if (info == null) {
					continue;
				}

				String id = String.valueOf(info.getClass().getMethod("getModId").invoke(info));
				Object verObj = info.getClass().getMethod("getVersion").invoke(info);
				out.put(id, verObj == null ? "" : String.valueOf(verObj));
			}

			return Collections.unmodifiableMap(out);
		} catch (Throwable t) {
			return Collections.emptyMap();
		}
	}

	public static boolean physicalClient() {
		return FMLEnvironment.dist == Dist.CLIENT;
	}
}
