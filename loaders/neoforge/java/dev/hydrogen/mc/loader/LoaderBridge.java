package dev.hydrogen.mc.loader;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModInfo;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The few loader facts Hydrogen needs, answered by NeoForge's FancyModLoader. */
public final class LoaderBridge {
	private LoaderBridge() {
	}

	public static String name() {
		return "NeoForge";
	}

	public static String loaderVersion() {
		return loadedMods().getOrDefault("neoforge", "unknown");
	}

	public static String modVersion() {
		return loadedMods().getOrDefault("hydrogen", "1.3.0");
	}

	public static Path configDir() {
		return FMLPaths.CONFIGDIR.get();
	}

	/** The loading mod list is filled before mixin configs are read. */
	public static boolean isModLoaded(String id) {
		try {
			LoadingModList list = loadingModList();
			return list != null && list.getModFileById(id) != null;
		} catch (Throwable t) {
			return false;
		}
	}

	/** Enumerates every mod present in NeoForge's LoadingModList safely at pre-launch. */
	public static Map<String, String> loadedMods() {
		try {
			LoadingModList list = loadingModList();

			if (list == null) {
				return Collections.emptyMap();
			}

			Map<String, String> out = new LinkedHashMap<>();

			for (ModInfo info : list.getMods()) {
				if (info != null) {
					out.put(info.getModId(), info.getVersion() == null ? "" : info.getVersion().toString());
				}
			}

			return Collections.unmodifiableMap(out);
		} catch (Throwable t) {
			return Collections.emptyMap();
		}
	}

	/**
	 * NeoForge 21.1 exposes {@code static FMLLoader.getLoadingModList()}, while
	 * NeoForge 21.11+ replaced it with {@code FMLLoader.getCurrentOrNull().getLoadingModList()}
	 * and deprecated {@code LoadingModList.get()} for removal.
	 */
	private static LoadingModList loadingModList() throws ReflectiveOperationException {
		Method m = FMLLoader.class.getMethod("getLoadingModList");

		if (Modifier.isStatic(m.getModifiers())) {
			return (LoadingModList) m.invoke(null);
		}

		Object current = FMLLoader.class.getMethod("getCurrentOrNull").invoke(null);
		return current == null ? null : (LoadingModList) m.invoke(current);
	}

	/**
	 * NeoForge 21.1 exposes the side as the static field {@code dist}; later
	 * releases replaced it with {@code getDist()}. One jar per branch still reads
	 * it reflectively so a loader update inside the branch cannot break it.
	 */
	public static boolean physicalClient() {
		try {
			Object dist;

			try {
				dist = FMLEnvironment.class.getMethod("getDist").invoke(null);
			} catch (NoSuchMethodException e) {
				dist = FMLEnvironment.class.getField("dist").get(null);
			}

			return dist == Dist.CLIENT;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return LoaderBridge.class.getClassLoader().getResource("net/minecraft/client/Minecraft.class") != null;
		}
	}
}
