package com.terraformersmc.modmenu.api;

import java.util.Collections;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Compile-only stub matching TerraformersMC Mod Menu's {@code ModMenuApi}.
 * Never packaged into any Hydrogen jar.
 */
public interface ModMenuApi {
	default ConfigScreenFactory<?> getModConfigScreenFactory() {
		return screen -> null;
	}

	default Map<String, ConfigScreenFactory<?>> getProvidedConfigScreenFactories() {
		return Collections.emptyMap();
	}

	default void attachModpackBadges(Consumer<String> consumer) {
	}
}
